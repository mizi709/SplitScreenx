package com.splitscreenx.auto.bridge;

import android.content.ComponentName;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.os.Build;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Runs inside a process started by Shizuku with the shell uid (adb / wireless debugging mode)
 * or root. This is the replacement for the LSPosed/system_server bridge used by AACast and the
 * root shell used by CarView:
 *
 * <ul>
 *   <li>creates <b>trusted</b> virtual displays (TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED |
 *       OWN_FOCUS) that render into the app's TextureView surface — the shell uid holds
 *       ADD_TRUSTED_DISPLAY / ADD_ALWAYS_UNLOCKED_DISPLAY, so no system_server hook is needed;</li>
 *   <li>launches / moves app tasks onto those displays;</li>
 *   <li>injects real MotionEvents (full gestures, multi-touch) with INJECT_EVENTS;</li>
 *   <li>keeps the display group awake while the phone screen is off.</li>
 * </ul>
 *
 * Hidden APIs are reached by reflection; processes started via app_process are not subject to
 * the hidden-API enforcement that normal app processes get.
 */
public class SplitUserService extends ISplitService.Stub {

    private static final String TAG = "SplitXService";

    // android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_*
    private static final int VD_PUBLIC = 1;
    private static final int VD_PRESENTATION = 1 << 1;
    private static final int VD_OWN_CONTENT_ONLY = 1 << 3;
    private static final int VD_SUPPORTS_TOUCH = 1 << 6;
    private static final int VD_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int VD_TRUSTED = 1 << 10;
    private static final int VD_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int VD_ALWAYS_UNLOCKED = 1 << 12;
    private static final int VD_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    private static final int VD_OWN_FOCUS = 1 << 14;

    private static final Pattern COMPONENT = Pattern.compile(
            "[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*/[A-Za-z0-9_.$]+");

    private static final class Entry {
        final VirtualDisplay vd;
        final IBinder token;
        final IBinder.DeathRecipient death;

        Entry(VirtualDisplay vd, IBinder token, IBinder.DeathRecipient death) {
            this.vd = vd;
            this.token = token;
            this.death = death;
        }
    }

    private final Context baseContext;
    private final Map<Integer, Entry> displays = new HashMap<>();
    private Thread keepAwake;

    // reflection caches
    private Object inputManager;
    private Method injectInputEvent;
    private Method setDisplayId;

    public SplitUserService() {
        this(null);
    }

    /** Shizuku API 13+ passes a package Context (created with createPackageContextAsUser). */
    public SplitUserService(Context context) {
        baseContext = context;
        Log.i(TAG, "started uid=" + Process.myUid() + " sdk=" + Build.VERSION.SDK_INT + " ctx=" + (context != null));
    }

    @Override
    protected void onDestroyRequested() {
        Log.i(TAG, "destroy requested");
        releaseAll();
        System.exit(0);
    }

    @Override
    public int version() {
        return PROTOCOL_VERSION;
    }

    @Override
    public String info() {
        return "uid=" + Process.myUid() + " pid=" + Process.myPid() + " sdk=" + Build.VERSION.SDK_INT
                + " displays=" + displayIds();
    }

    // ---------------------------------------------------------------- displays

    @Override
    public String createDisplay(String name, Surface surface, int width, int height, int dpi, int options,
                                IBinder clientToken) {
        if (width < 1 || height < 1 || dpi < 1) return "ERR:invalid size " + width + "x" + height + "@" + dpi;
        String safeName = name == null ? "SplitScreenX" : name;

        int base = VD_PUBLIC | VD_OWN_CONTENT_ONLY | VD_SUPPORTS_TOUCH;
        if ((options & DISPLAY_OPT_DESTROY_ON_RELEASE) != 0) base |= VD_DESTROY_CONTENT_ON_REMOVAL;
        int full = base | VD_TRUSTED;
        if (Build.VERSION.SDK_INT >= 31) full |= VD_OWN_DISPLAY_GROUP;
        if (Build.VERSION.SDK_INT >= 33) full |= VD_ALWAYS_UNLOCKED | VD_TOUCH_FEEDBACK_DISABLED;
        int withFocus = Build.VERSION.SDK_INT >= 34 ? full | VD_OWN_FOCUS : full;

        int[] attempts = distinct(withFocus, full, base | VD_TRUSTED, base,
                VD_PRESENTATION | VD_OWN_CONTENT_ONLY);

        Throwable last = null;
        VirtualDisplay vd = null;
        int usedFlags = 0;
        for (int flags : attempts) {
            for (String pkg : callerPackages()) {
                try {
                    vd = displayManager(pkg).createVirtualDisplay(safeName, width, height, dpi, surface, flags);
                    if (vd != null) {
                        usedFlags = flags;
                        break;
                    }
                } catch (Throwable t) {
                    last = unwrap(t);
                    Log.w(TAG, "createVirtualDisplay flags=0x" + Integer.toHexString(flags) + " pkg=" + pkg
                            + " failed: " + last);
                }
            }
            if (vd != null) break;
        }
        if (vd == null) return "ERR:" + (last != null ? last.toString() : "createVirtualDisplay returned null");

        final int id = vd.getDisplay().getDisplayId();
        IBinder.DeathRecipient dr = null;
        if (clientToken != null) {
            dr = () -> {
                Log.i(TAG, "client died, releasing display " + id);
                releaseDisplay(id);
            };
            try {
                clientToken.linkToDeath(dr, 0);
            } catch (RemoteException e) {
                vd.release();
                return "ERR:client already dead";
            }
        }
        synchronized (displays) {
            displays.put(id, new Entry(vd, clientToken, dr));
        }
        if ((options & DISPLAY_OPT_IME_LOCAL) != 0 && (usedFlags & VD_TRUSTED) != 0) setImeLocal(id);
        startKeepAwake();
        Log.i(TAG, "display " + id + " " + width + "x" + height + "@" + dpi + " flags=0x" + Integer.toHexString(usedFlags));
        return "OK:" + id + ":" + usedFlags;
    }

    @Override
    public void resizeDisplay(int displayId, int width, int height, int dpi) {
        Entry e = entry(displayId);
        if (e == null || width < 1 || height < 1) return;
        try {
            e.vd.resize(width, height, dpi);
        } catch (Throwable t) {
            Log.w(TAG, "resize " + displayId + " failed", t);
        }
    }

    @Override
    public void setSurface(int displayId, Surface surface) {
        Entry e = entry(displayId);
        if (e == null) return;
        try {
            e.vd.setSurface(surface);
        } catch (Throwable t) {
            Log.w(TAG, "setSurface " + displayId + " failed", t);
        }
    }

    @Override
    public void releaseDisplay(int displayId) {
        Entry e;
        synchronized (displays) {
            e = displays.remove(displayId);
        }
        if (e == null) return;
        if (e.token != null && e.death != null) {
            try {
                e.token.unlinkToDeath(e.death, 0);
            } catch (Throwable ignored) {
            }
        }
        try {
            e.vd.release();
        } catch (Throwable t) {
            Log.w(TAG, "release " + displayId + " failed", t);
        }
        Log.i(TAG, "released display " + displayId);
    }

    private void releaseAll() {
        for (int id : displayIds()) releaseDisplay(id);
    }

    private Entry entry(int id) {
        synchronized (displays) {
            return displays.get(id);
        }
    }

    private List<Integer> displayIds() {
        synchronized (displays) {
            return new ArrayList<>(displays.keySet());
        }
    }

    private List<String> callerPackages() {
        // DisplayManagerService checks that the package belongs to the calling uid.
        if (Process.myUid() == 0) return Arrays.asList("com.android.shell", "root", "android");
        return Arrays.asList("com.android.shell");
    }

    private DisplayManager displayManager(String pkg) throws Exception {
        Context base = baseContext != null ? baseContext : systemContext();
        Constructor<DisplayManager> ctor = DisplayManager.class.getDeclaredConstructor(Context.class);
        ctor.setAccessible(true);
        return ctor.newInstance(new ShellContext(base, pkg));
    }

    private static Context systemContext() throws Exception {
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("currentActivityThread").invoke(null);
        if (thread == null) thread = at.getMethod("systemMain").invoke(null);
        return (Context) at.getMethod("getSystemContext").invoke(thread);
    }

    private void setImeLocal(int displayId) {
        try {
            Class<?> wmg = Class.forName("android.view.WindowManagerGlobal");
            Object wm = wmg.getMethod("getWindowManagerService").invoke(null);
            if (Build.VERSION.SDK_INT >= 31) {
                // WindowManager.DISPLAY_IME_POLICY_LOCAL = 0
                wm.getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(wm, displayId, 0);
            } else {
                wm.getClass().getMethod("setShouldShowIme", int.class, boolean.class).invoke(wm, displayId, true);
            }
        } catch (Throwable t) {
            Log.w(TAG, "IME policy not applied: " + unwrap(t));
        }
    }

    /** Pokes user activity on each display group so it does not time out while the phone screen is off. */
    private synchronized void startKeepAwake() {
        if (keepAwake != null) return;
        keepAwake = new Thread(() -> {
            Object pm = null;
            Method ua = null;
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "power");
                pm = Class.forName("android.os.IPowerManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
                for (Method m : pm.getClass().getMethods()) {
                    if (!m.getName().equals("userActivity")) continue;
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length == 4 && p[0] == int.class && p[1] == long.class) ua = m;
                    else if (ua == null && p.length == 3 && p[0] == long.class) ua = m;
                }
            } catch (Throwable t) {
                Log.w(TAG, "keep-awake unavailable: " + unwrap(t));
            }
            boolean warned = false;
            while (true) {
                List<Integer> ids = displayIds();
                if (ua != null && !ids.isEmpty()) {
                    long now = SystemClock.uptimeMillis();
                    for (int id : ids) {
                        try {
                            if (ua.getParameterTypes().length == 4) ua.invoke(pm, id, now, 0, 0);
                            else ua.invoke(pm, now, 0, 0);
                        } catch (Throwable t) {
                            if (!warned) Log.w(TAG, "userActivity failed: " + unwrap(t));
                            warned = true;
                        }
                    }
                }
                SystemClock.sleep(15_000);
            }
        }, "splitx-keepawake");
        keepAwake.setDaemon(true);
        keepAwake.start();
    }

    // ---------------------------------------------------------------- tasks / launching

    @Override
    public String launch(int displayId, String component, int userId, int options) {
        if (entry(displayId) == null) return "ERR:display " + displayId + " not managed";
        if (component == null || !COMPONENT.matcher(component).matches()) return "ERR:invalid component";
        ComponentName cn = ComponentName.unflattenFromString(component);
        if (cn == null) return "ERR:invalid component";
        String pkg = cn.getPackageName();
        String user = String.valueOf(Math.max(0, userId));

        if ((options & LAUNCH_OPT_FORCE_STOP) != 0) {
            exec("/system/bin/am", "force-stop", "--user", user, pkg);
        } else if ((options & LAUNCH_OPT_MOVE_EXISTING) != 0) {
            if (moveExistingTask(pkg, displayId) && waitForTop(displayId, pkg, 1500)) {
                return "OK:moved";
            }
        }

        String out = amStart(displayId, component, user);
        if (out.contains("Error") || out.contains("Exception")) return "ERR:" + out.trim();
        if (waitForTop(displayId, pkg, 2500)) return "OK:started";

        // The app may have an existing task elsewhere that was "brought to the front" instead.
        if ((options & LAUNCH_OPT_MOVE_EXISTING) != 0 && moveExistingTask(pkg, displayId)
                && waitForTop(displayId, pkg, 1500)) {
            return "OK:moved";
        }
        if ((options & (LAUNCH_OPT_AUTO_FORCE | LAUNCH_OPT_FORCE_STOP)) == LAUNCH_OPT_AUTO_FORCE) {
            exec("/system/bin/am", "force-stop", "--user", user, pkg);
            out = amStart(displayId, component, user);
            if (waitForTop(displayId, pkg, 3000)) return "OK:restarted";
        }
        String top = topPackage(displayId);
        if ("?".equals(top)) return "OK:unverified";
        return "WARN:" + pkg + " did not appear on the display (" + out.trim() + ")";
    }

    private String amStart(int displayId, String component, String user) {
        List<String> cmd = new ArrayList<>(Arrays.asList("/system/bin/am", "start", "--user", user,
                "--display", String.valueOf(displayId)));
        cmd.addAll(Arrays.asList("--windowingMode", "1"));
        cmd.addAll(Arrays.asList("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                "-f", "0x10200000", "-n", component));
        return exec(cmd.toArray(new String[0]));
    }

    private boolean waitForTop(int displayId, String pkg, long timeoutMs) {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        while (SystemClock.uptimeMillis() < end) {
            String top = topPackage(displayId);
            if (pkg.equals(top)) return true;
            if ("?".equals(top)) return false;
            SystemClock.sleep(150);
        }
        return false;
    }

    @Override
    public String topPackage(int displayId) {
        try {
            String best = "";
            for (Object info : rootTasks()) {
                if (intField(info, "displayId", -1) != displayId) continue;
                ComponentName top = (ComponentName) field(info, "topActivity");
                if (top == null) continue;
                boolean visible = boolField(info, "visible", true);
                if (visible) return top.getPackageName();
                if (best.isEmpty()) best = top.getPackageName();
            }
            return best;
        } catch (Throwable t) {
            return "?";
        }
    }

    private boolean moveExistingTask(String pkg, int targetDisplay) {
        try {
            List<Integer> managed = displayIds();
            for (Object info : rootTasks()) {
                int d = intField(info, "displayId", -1);
                if (d == targetDisplay || (d != 0 && managed.contains(d))) continue;
                if (!taskBelongsTo(info, pkg)) continue;
                int id = intField(info, "taskId", -1);
                if (id < 0) id = intField(info, "stackId", -1);
                if (id < 0) continue;
                Object atm = atm();
                Method m;
                try {
                    m = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
                } catch (NoSuchMethodException e) {
                    m = atm.getClass().getMethod("moveStackToDisplay", int.class, int.class);
                }
                m.invoke(atm, id, targetDisplay);
                Log.i(TAG, "moved task " + id + " (" + pkg + ") from display " + d + " to " + targetDisplay);
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "moveExistingTask failed: " + unwrap(t));
        }
        return false;
    }

    private static boolean taskBelongsTo(Object info, String pkg) {
        try {
            for (String f : new String[]{"topActivity", "baseActivity", "realActivity", "origActivity"}) {
                Object v = field(info, f);
                if (v instanceof ComponentName && pkg.equals(((ComponentName) v).getPackageName())) return true;
            }
            Object names = field(info, "childTaskNames");
            if (names == null) names = field(info, "taskNames");
            if (names instanceof String[]) {
                for (String n : (String[]) names) if (n != null && n.startsWith(pkg + "/")) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Object atm() throws Exception {
        return Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
    }

    private static List<?> rootTasks() throws Exception {
        Object atm = atm();
        Method m;
        try {
            m = atm.getClass().getMethod("getAllRootTaskInfos");
        } catch (NoSuchMethodException e) {
            m = atm.getClass().getMethod("getAllStackInfos");
        }
        Object r = m.invoke(atm);
        return r instanceof List ? (List<?>) r : new ArrayList<>();
    }

    // ---------------------------------------------------------------- input

    @Override
    public void injectMotion(int displayId, MotionEvent event) {
        try {
            if (entry(displayId) == null) return;
            if (event.getSource() == InputDevice.SOURCE_UNKNOWN) event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject(event, displayId);
        } catch (Throwable t) {
            Log.w(TAG, "injectMotion failed: " + unwrap(t));
        } finally {
            event.recycle();
        }
    }

    @Override
    public void injectKey(int displayId, int keyCode) {
        if (entry(displayId) == null) return;
        long now = SystemClock.uptimeMillis();
        try {
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
                KeyEvent ev = new KeyEvent(now, now, action, keyCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                        KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY, InputDevice.SOURCE_KEYBOARD);
                inject(ev, displayId);
            }
        } catch (Throwable t) {
            Log.w(TAG, "injectKey failed: " + unwrap(t));
        }
    }

    private void inject(InputEvent event, int displayId) throws Exception {
        if (injectInputEvent == null) {
            Class<?> cls;
            try {
                cls = Class.forName("android.hardware.input.InputManagerGlobal"); // Android 14+
            } catch (ClassNotFoundException e) {
                cls = Class.forName("android.hardware.input.InputManager");
            }
            inputManager = cls.getDeclaredMethod("getInstance").invoke(null);
            injectInputEvent = inputManager.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
        }
        setDisplayId.invoke(event, displayId);
        // InputManager.INJECT_INPUT_EVENT_MODE_ASYNC = 0
        injectInputEvent.invoke(inputManager, event, 0);
    }

    // ---------------------------------------------------------------- helpers

    private static String exec(String... cmd) {
        try {
            java.lang.Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        synchronized (sb) {
                            if (sb.length() < 4000) sb.append(line).append('\n');
                        }
                    }
                } catch (Exception ignored) {
                }
            });
            reader.start();
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "Error: timeout running " + cmd[1];
            }
            reader.join(1000);
            synchronized (sb) {
                return sb.toString();
            }
        } catch (Throwable t) {
            return "Error: " + t;
        }
    }

    private static int[] distinct(int... values) {
        List<Integer> out = new ArrayList<>();
        for (int v : values) if (!out.contains(v)) out.add(v);
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    private static Object field(Object o, String name) throws IllegalAccessException {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }

    private static int intField(Object o, String name, int def) {
        try {
            Object v = field(o, name);
            return v instanceof Integer ? (Integer) v : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static boolean boolField(Object o, String name, boolean def) {
        try {
            Object v = field(o, name);
            return v instanceof Boolean ? (Boolean) v : def;
        } catch (Throwable t) {
            return def;
        }
    }

    private static Throwable unwrap(Throwable t) {
        while ((t instanceof java.lang.reflect.InvocationTargetException || t instanceof RuntimeException)
                && t.getCause() != null && t.getCause() != t) {
            if (!(t instanceof java.lang.reflect.InvocationTargetException)
                    && !(t.getCause() instanceof java.lang.reflect.InvocationTargetException)
                    && !(t.getCause() instanceof SecurityException)) break;
            t = t.getCause();
        }
        return t;
    }
}
