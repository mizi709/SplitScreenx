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

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Runs inside a process started by Shizuku with the shell uid (adb / wireless debugging mode)
 * or root. Replacement for the LSPosed/system_server bridge of AACast and the root shell of CarView:
 *
 * <ul>
 *   <li>creates <b>trusted</b> virtual displays (TRUSTED | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED |
 *       OWN_FOCUS) rendering into the app's TextureView surface — the shell uid holds
 *       ADD_TRUSTED_DISPLAY / ADD_ALWAYS_UNLOCKED_DISPLAY, so no system_server hook is needed;</li>
 *   <li>launches / moves app tasks onto those displays;</li>
 *   <li>injects real MotionEvents (full gestures, multi-touch) with INJECT_EVENTS;</li>
 *   <li>keeps the display group awake while the phone screen is off.</li>
 * </ul>
 */
public class SplitUserService extends ISplitService.Stub {

    private static final String TAG = "SplitXService";

    // android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_*
    private static final int VD_PUBLIC = 1;
    private static final int VD_PRESENTATION = 1 << 1;
    private static final int VD_OWN_CONTENT_ONLY = 1 << 3;
    private static final int VD_CAN_SHOW_WITH_INSECURE_KEYGUARD = 1 << 5;
    private static final int VD_SUPPORTS_TOUCH = 1 << 6;
    private static final int VD_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int VD_TRUSTED = 1 << 10;
    private static final int VD_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int VD_ALWAYS_UNLOCKED = 1 << 12;
    private static final int VD_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    private static final int VD_OWN_FOCUS = 1 << 14;
    private static final int VD_INDEPENDENT = VD_OWN_DISPLAY_GROUP | VD_ALWAYS_UNLOCKED
            | VD_TOUCH_FEEDBACK_DISABLED | VD_OWN_FOCUS;

    private static final Pattern COMPONENT = Pattern.compile("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)*/[A-Za-z0-9_.$]+");
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+");

    private static final ArrayDeque<String> LOG = new ArrayDeque<>();
    private static final String CRASH_FILE = "/data/local/tmp/splitx-bridge-crash.txt";
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private static final class Entry {
        final VirtualDisplay vd;
        final IBinder token;
        final IBinder.DeathRecipient death;
        final int flags;

        Entry(VirtualDisplay vd, IBinder token, IBinder.DeathRecipient death, int flags) {
            this.vd = vd;
            this.token = token;
            this.death = death;
            this.flags = flags;
        }
    }

    private final Context baseContext;
    private final Map<Integer, Entry> displays = new HashMap<>();
    private Thread keepAwake;

    // reflection caches (guarded by "this")
    private Object inputManager;
    private Method injectInputEvent;
    private Method setDisplayId;

    public SplitUserService() {
        this(null);
    }

    /** Shizuku API 13+ passes a package Context (created with createPackageContextAsUser). */
    public SplitUserService(Context context) {
        baseContext = context;
        // app_process normally runs without hidden-API enforcement; this is insurance for ROMs
        // that enforce it anyway.
        try {
            if (Build.VERSION.SDK_INT >= 28) HiddenApiBypass.addHiddenApiExemptions("");
        } catch (Throwable t) {
            log("W", "HiddenApiBypass: " + t);
        }
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, ex) -> {
            try (java.io.FileWriter w = new java.io.FileWriter(CRASH_FILE, false)) {
                w.write(TIME.format(new Date()) + " thread=" + th.getName() + "\n" + Log.getStackTraceString(ex));
            } catch (Throwable ignored) {
            }
            if (prev != null) prev.uncaughtException(th, ex);
        });
        try {
            java.io.File f = new java.io.File(CRASH_FILE);
            if (f.exists()) {
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                log("W", "previous bridge crash: " + new String(b, StandardCharsets.UTF_8));
                f.delete();
            }
        } catch (Throwable ignored) {
        }
        log("I", "started uid=" + Process.myUid() + " sdk=" + Build.VERSION.SDK_INT + " ctx=" + (context != null)
                + " " + Build.MANUFACTURER + " " + Build.MODEL);
    }

    private static void log(String level, String msg) {
        if ("W".equals(level)) Log.w(TAG, msg);
        else Log.i(TAG, msg);
        synchronized (LOG) {
            if (LOG.size() >= 150) LOG.removeFirst();
            LOG.addLast(TIME.format(new Date()) + " " + level + " " + msg);
        }
    }

    @Override
    protected void onDestroyRequested() {
        log("I", "destroy requested");
        releaseAll();
        System.exit(0);
    }

    @Override
    public int version() {
        return PROTOCOL_VERSION;
    }

    @Override
    public String info() {
        return "uid=" + Process.myUid() + " sdk=" + Build.VERSION.SDK_INT + " displays=" + displayIds();
    }

    @Override
    public String log() {
        StringBuilder sb = new StringBuilder();
        synchronized (LOG) {
            for (String s : LOG) sb.append(s).append('\n');
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- displays

    private static int[] flagAttempts(int options) {
        int base = VD_OWN_CONTENT_ONLY | VD_SUPPORTS_TOUCH;
        if ((options & DISPLAY_OPT_DESTROY_ON_RELEASE) != 0) base |= VD_DESTROY_CONTENT_ON_REMOVAL;
        // Before Android 13 there is no ALWAYS_UNLOCKED: a PUBLIC display would get SystemUI's
        // keyguard presentation (big clock) over the pane whenever the phone locks. Keep it private.
        int pub = Build.VERSION.SDK_INT >= 33 && (options & DISPLAY_OPT_PRIVATE) == 0 ? VD_PUBLIC : 0;
        int full = base | pub | VD_TRUSTED;
        if (Build.VERSION.SDK_INT >= 31) full |= VD_OWN_DISPLAY_GROUP;
        if (Build.VERSION.SDK_INT >= 33) full |= VD_ALWAYS_UNLOCKED | VD_TOUCH_FEEDBACK_DISABLED;
        if (Build.VERSION.SDK_INT >= 34) full |= VD_OWN_FOCUS;
        List<Integer> a = new ArrayList<>();
        if (Build.VERSION.SDK_INT < 33) a.add(full | VD_CAN_SHOW_WITH_INSECURE_KEYGUARD);
        a.add(full);
        a.add(full & ~VD_OWN_FOCUS);
        a.add(full & ~VD_INDEPENDENT);
        if (pub != 0) {
            a.add(base | VD_PUBLIC | VD_TRUSTED);
            a.add(base | VD_PUBLIC);
        } else {
            a.add(base | VD_TRUSTED);
        }
        a.add(base);
        a.add(VD_PRESENTATION | VD_OWN_CONTENT_ONLY);
        List<Integer> out = new ArrayList<>();
        for (int f : a) if (!out.contains(f)) out.add(f);
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    @Override
    public String createDisplay(String name, Surface surface, int width, int height, int dpi, int options,
                                IBinder clientToken) {
        if (width < 1 || height < 1 || dpi < 1) return "ERR:invalid size " + width + "x" + height + "@" + dpi;
        String safeName = name == null ? "SplitScreenX" : name;

        Throwable last = null;
        VirtualDisplay vd = null;
        int usedFlags = 0;
        outer:
        for (int flags : flagAttempts(options)) {
            for (String pkg : callerPackages()) {
                try {
                    int fps = (options >> DISPLAY_OPT_FPS_SHIFT) & 0xFF;
                    if (fps == 0 && (options & DISPLAY_OPT_FPS_30) != 0) fps = 30;
                    vd = create(displayManager(pkg), safeName, width, height, dpi, surface, flags, fps);
                    if (vd != null) {
                        usedFlags = flags;
                        break outer;
                    }
                } catch (Throwable t) {
                    last = unwrap(t);
                    log("W", "createVirtualDisplay flags=0x" + Integer.toHexString(flags) + " pkg=" + pkg + ": " + last);
                }
            }
        }
        if (vd == null) return "ERR:" + (last != null ? last.toString() : "createVirtualDisplay returned null");

        final int id = vd.getDisplay().getDisplayId();
        IBinder.DeathRecipient dr = null;
        if (clientToken != null) {
            dr = () -> {
                log("I", "client died, releasing display " + id);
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
            displays.put(id, new Entry(vd, clientToken, dr, usedFlags));
        }
        if ((options & DISPLAY_OPT_IME_LOCAL) != 0 && (usedFlags & VD_TRUSTED) != 0) setImeLocal(id);
        startKeepAwake();
        log("I", "display " + id + " " + width + "x" + height + "@" + dpi + " flags=0x" + Integer.toHexString(usedFlags)
                + " fps=" + ((options >> DISPLAY_OPT_FPS_SHIFT) & 0xFF));
        return "OK:" + id + ":" + usedFlags;
    }

    @Override
    public void resizeDisplay(int displayId, int width, int height, int dpi) {
        Entry e = entry(displayId);
        if (e == null || width < 1 || height < 1) return;
        try {
            e.vd.resize(width, height, dpi);
        } catch (Throwable t) {
            log("W", "resize " + displayId + ": " + t);
        }
    }

    @Override
    public void setSurface(int displayId, Surface surface) {
        Entry e = entry(displayId);
        if (e == null) return;
        try {
            e.vd.setSurface(surface);
        } catch (Throwable t) {
            log("W", "setSurface " + displayId + ": " + t);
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
            log("W", "release " + displayId + ": " + t);
        }
        log("I", "released display " + displayId);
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

    private static VirtualDisplay create(DisplayManager dm, String name, int w, int h, int dpi, Surface surface,
                                         int flags, int fps) {
        if (fps > 0 && Build.VERSION.SDK_INT >= 34) {
            try {
                android.hardware.display.VirtualDisplayConfig.Builder b =
                        new android.hardware.display.VirtualDisplayConfig.Builder(name, w, h, dpi).setFlags(flags);
                if (surface != null) b.setSurface(surface);
                b.setRequestedRefreshRate(fps);
                return dm.createVirtualDisplay(b.build());
            } catch (SecurityException e) {
                throw e; // flags not allowed: let the caller try the next flag set
            } catch (Throwable t) {
                log("W", fps + " Hz config not supported, using default rate: " + t);
            }
        }
        return dm.createVirtualDisplay(name, w, h, dpi, surface, flags);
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
            log("W", "IME policy not applied: " + unwrap(t));
        }
    }

    /**
     * Pokes user activity on the virtual displays' OWN display groups so they do not time out
     * while the phone screen is off. Displays in the default group are never poked: that would
     * keep the phone's own screen on for the whole drive (heat + battery). Needs Android 12+.
     */
    private synchronized void startKeepAwake() {
        if (keepAwake != null || Build.VERSION.SDK_INT < 31) return;
        keepAwake = new Thread(() -> {
            Object pm = null;
            Method ua = null;
            try {
                Class<?> sm = Class.forName("android.os.ServiceManager");
                IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "power");
                pm = Class.forName("android.os.IPowerManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
                for (Method m : pm.getClass().getMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (m.getName().equals("userActivity") && p.length == 4 && p[0] == int.class && p[1] == long.class) {
                        ua = m;
                    }
                }
            } catch (Throwable t) {
                log("W", "keep-awake unavailable: " + unwrap(t));
            }
            if (ua == null) {
                log("W", "keep-awake: no per-display userActivity on this ROM");
                return;
            }
            boolean warned = false;
            while (true) {
                long now = SystemClock.uptimeMillis();
                List<Integer> ids = new ArrayList<>();
                synchronized (displays) {
                    for (Map.Entry<Integer, Entry> e : displays.entrySet()) {
                        if ((e.getValue().flags & VD_OWN_DISPLAY_GROUP) != 0) ids.add(e.getKey());
                    }
                }
                for (int id : ids) {
                    try {
                        ua.invoke(pm, id, now, 0, 0);
                    } catch (Throwable t) {
                        if (!warned) log("W", "userActivity failed: " + unwrap(t));
                        warned = true;
                    }
                }
                SystemClock.sleep(20_000);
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
        boolean own = pkg.equals(com.splitscreenx.auto.BuildConfig.APPLICATION_ID);
        // Never force-stop or move our own app: that would kill the car UI / pull the phone UI in.
        boolean move = (options & LAUNCH_OPT_MOVE_EXISTING) != 0 && !own;
        boolean force = (options & LAUNCH_OPT_FORCE_STOP) != 0 && !own;
        boolean autoForce = (options & LAUNCH_OPT_AUTO_FORCE) != 0 && !force && !own;

        final int uid = Math.max(0, userId);
        if (force) {
            exec("/system/bin/am", "force-stop", "--user", user, pkg);
        } else if (move && moveExistingTask(pkg, displayId, uid) && waitForTop(displayId, pkg, 2500)) {
            return "OK:moved" + topUser(displayId);
        }

        String out = amStart(displayId, component, user);
        log("I", "am start --user " + user + " " + component + " -> " + out.trim().replace('\n', ' '));
        if (out.startsWith("Error") || out.contains("Error:") || out.contains("Exception")) {
            return "ERR:" + out.trim();
        }
        // Cold starts of heavy apps (YouTube, Maps) can take several seconds on slow phones.
        if (waitForTop(displayId, pkg, 7000)) return "OK:started" + topUser(displayId);

        // Not on our display. Only treat it as "stuck elsewhere" if a task of the app really
        // lives on another display — a merely slow start must never be force-stopped.
        boolean elsewhere = taskElsewhere(pkg, displayId, uid) >= 0 || out.contains("brought to the front");
        if (elsewhere && move && moveExistingTask(pkg, displayId, uid) && waitForTop(displayId, pkg, 2500)) {
            return "OK:moved" + topUser(displayId);
        }
        if (elsewhere && autoForce) {
            log("I", pkg + " stuck on another display, force restarting");
            exec("/system/bin/am", "force-stop", "--user", user, pkg);
            amStart(displayId, component, user);
            if (waitForTop(displayId, pkg, 9000)) return "OK:restarted" + topUser(displayId);
        }
        String top = topPackage(displayId);
        if ("?".equals(top)) return "OK:unverified";
        if (!top.isEmpty()) return "OK:started:" + top; // e.g. a trampoline / login activity of another package
        // Codes, translated by the app: WARN:ELSEWHERE = opened on the phone screen instead,
        // WARN:NOT_SHOWN = nothing appeared (slow start / app refused the display).
        if (taskElsewhere(pkg, displayId, uid) >= 0) return "WARN:ELSEWHERE";
        return "WARN:NOT_SHOWN";
    }

    private String amStart(int displayId, String component, String user) {
        List<String> cmd = new ArrayList<>(Arrays.asList("/system/bin/am", "start", "--user", user,
                "--display", String.valueOf(displayId), "--windowingMode", "1",
                "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
                "-f", "0x10200000", "-n", component));
        return execTimeout(15, cmd.toArray(new String[0]));
    }

    private boolean waitForTop(int displayId, String pkg, long timeoutMs) {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        while (SystemClock.uptimeMillis() < end) {
            String top = topPackage(displayId);
            if (pkg.equals(top)) return true;
            if ("?".equals(top)) return false;
            SystemClock.sleep(250);
        }
        return false;
    }

    private static final String GEARHEAD = "com.google.android.projection.gearhead";

    @Override
    public String carConnection(int userId) {
        String u = String.valueOf(userId);
        String q = execTimeout(8, "/system/bin/content", "query", "--user", u,
                "--uri", "content://androidx.car.app.connection", "--projection", "CarConnectionState");
        java.util.regex.Matcher m = Pattern.compile("CarConnectionState=(-?\\d+)").matcher(q);
        String state = m.find() ? m.group(1) : "?";
        String path = execTimeout(8, "/system/bin/pm", "path", "--user", u, GEARHEAD);
        boolean installed = path.contains("package:");
        String r = "state=" + state + " aa=" + (installed ? "installed" : "absent")
                + (state.equals("?") ? " (" + q.trim().replace('\n', ' ') + ")" : "");
        if (r.length() > 300) r = r.substring(0, 300);
        log("I", "carConnection user " + userId + ": " + r);
        return r;
    }

    @Override
    public String setAutoForUser(int userId, boolean present) {
        if (userId <= 0) return "ERR:refused for the main user";
        String u = String.valueOf(userId);
        String out = present
                ? exec("/system/bin/pm", "install-existing", "--user", u, GEARHEAD)
                : exec("/system/bin/pm", "uninstall", "-k", "--user", u, GEARHEAD);
        String r = out.trim().replace('\n', ' ');
        log("I", "setAutoForUser " + userId + " present=" + present + ": " + r);
        return (r.contains("Success") || r.contains("installed for user") ? "OK:" : "ERR:") + r;
    }

    @Override
    public String collapsePanels() {
        return execTimeout(5, "/system/bin/cmd", "statusbar", "collapse").trim();
    }

    @Override
    public String tasksOn(int displayId) {
        StringBuilder sb = new StringBuilder();
        try {
            for (Object info : rootTasksOn(displayId)) {
                if (intField(info, "displayId", -1) != displayId) continue;
                ComponentName top = (ComponentName) field(info, "topActivity");
                if (top == null) continue;
                sb.append(top.flattenToShortString()).append('|').append(intField(info, "userId", -1))
                        .append('|').append(boolField(info, "visible", true) ? 1 : 0)
                        .append('|').append(intField(info, "topActivityType", 0)).append('\n');
            }
        } catch (Throwable t) {
            return "?";
        }
        return sb.toString();
    }

    @Override
    public String topActivity(int displayId) {
        try {
            String best = "";
            for (Object info : rootTasksOn(displayId)) {
                if (intField(info, "displayId", -1) != displayId) continue;
                ComponentName top = (ComponentName) field(info, "topActivity");
                if (top == null) continue;
                String v = top.flattenToShortString() + "|" + intField(info, "userId", -1);
                if (boolField(info, "visible", true)) return v;
                if (best.isEmpty()) best = v;
            }
            return best;
        } catch (Throwable t) {
            return "?";
        }
    }

    @Override
    public String topPackage(int displayId) {
        try {
            String best = "";
            for (Object info : rootTasksOn(displayId)) {
                if (intField(info, "displayId", -1) != displayId) continue;
                ComponentName top = (ComponentName) field(info, "topActivity");
                if (top == null) continue;
                if (boolField(info, "visible", true)) return top.getPackageName();
                if (best.isEmpty()) best = top.getPackageName();
            }
            return best;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** ":u&lt;userId&gt;" of the visible task on the display, so logs prove which user's app (clone or not) runs. */
    private String topUser(int displayId) {
        try {
            for (Object info : rootTasksOn(displayId)) {
                if (intField(info, "displayId", -1) != displayId) continue;
                int u = intField(info, "userId", -1);
                if (u >= 0) return ":u" + u;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** @return root task id of {@code pkg} on a display that is neither ours nor another managed one, or -1. */
    private int taskElsewhere(String pkg, int targetDisplay, int userId) {
        try {
            List<Integer> managed = displayIds();
            for (Object info : rootTasks()) {
                int d = intField(info, "displayId", -1);
                // Only take tasks from the phone's main display: never from a foldable's cover
                // screen, Samsung DeX, another app's virtual display or our other pane.
                if (d != 0 || d == targetDisplay || managed.contains(d)) continue;
                if (!taskBelongsTo(info, pkg)) continue;
                // a clone in Dual apps / work profile has the same package name: match the user too
                int taskUser = intField(info, "userId", -1);
                if (taskUser >= 0 && taskUser != userId) continue;
                int id = intField(info, "taskId", -1);
                if (id < 0) id = intField(info, "stackId", -1);
                if (id >= 0) return id;
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    private boolean moveExistingTask(String pkg, int targetDisplay, int userId) {
        int id = taskElsewhere(pkg, targetDisplay, userId);
        if (id < 0) return false;
        try {
            Object atm = atm();
            Method m;
            try {
                m = atm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
            } catch (NoSuchMethodException e) {
                m = atm.getClass().getMethod("moveStackToDisplay", int.class, int.class);
            }
            m.invoke(atm, id, targetDisplay);
            log("I", "moved task " + id + " (" + pkg + ") to display " + targetDisplay);
            // Samsung pop-up view / Xiaomi floating windows keep their freeform size otherwise.
            try {
                atm.getClass().getMethod("setTaskWindowingMode", int.class, int.class, boolean.class)
                        .invoke(atm, id, 1 /* WINDOWING_MODE_FULLSCREEN */, true);
            } catch (Throwable ignored) {
            }
            return true;
        } catch (Throwable t) {
            log("W", "moveExistingTask " + pkg + ": " + unwrap(t));
            return false;
        }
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

    /** Only the tasks of one display (Android 12+): far less work for system_server when polled. */
    private static List<?> rootTasksOn(int displayId) throws Exception {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                Object atm = atm();
                Object r = atm.getClass().getMethod("getAllRootTaskInfosOnDisplay", int.class).invoke(atm, displayId);
                if (r instanceof List) return (List<?>) r;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return rootTasks();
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

    // ---------------------------------------------------------------- other users / profiles

    private static final Pattern USER_INFO = Pattern.compile("UserInfo\\{(\\d+):([^:}]*)");
    private static final Pattern COMPONENT_LINE = Pattern.compile("^\\s*([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+)\\s*$");

    @Override
    public String listOtherUserApps(int callerUserId) {
        StringBuilder sb = new StringBuilder();
        java.util.regex.Matcher um = USER_INFO.matcher(exec("/system/bin/pm", "list", "users"));
        while (um.find()) {
            int id = Integer.parseInt(um.group(1));
            if (id == callerUserId) continue;
            String name = um.group(2).trim().replace('\t', ' ');
            String out = exec("/system/bin/cmd", "package", "query-activities", "--brief", "--user", String.valueOf(id),
                    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER");
            if (out.toLowerCase(Locale.ROOT).contains("unknown option")) {
                out = exec("/system/bin/cmd", "package", "query-activities", "--user", String.valueOf(id),
                        "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER");
            }
            int count = 0;
            for (String line : out.split("\n")) {
                java.util.regex.Matcher cm = COMPONENT_LINE.matcher(line);
                if (cm.find()) {
                    sb.append(id).append('\t').append(name).append('\t').append(cm.group(1)).append('\n');
                    count++;
                }
            }
            log("I", "user " + id + " (" + name + "): " + count + " launcher apps");
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- car mode

    @Override
    public String carMode(int op) {
        String out = "";
        if (op == CAR_MODE_DISABLE) {
            out = exec("/system/bin/cmd", "uimode", "car", "no").trim();
            if (Boolean.TRUE.equals(carModeEnabled())) out += " | " + disableCarModeReflect();
        } else if (op == CAR_MODE_ENABLE) {
            out = exec("/system/bin/cmd", "uimode", "car", "yes").trim();
        }
        Boolean on = carModeEnabled();
        String r = "carMode=" + (on == null ? "?" : on) + (out.isEmpty() ? "" : " (" + out.replace('\n', ' ') + ")");
        log("I", "carMode op=" + op + " -> " + r);
        return r;
    }

    private static Boolean carModeEnabled() {
        String d = exec("/system/bin/dumpsys", "uimode");
        java.util.regex.Matcher m = Pattern.compile("mCarModeEnabled=(true|false)").matcher(d);
        if (m.find()) return Boolean.parseBoolean(m.group(1));
        return null;
    }

    /** Fallback when "cmd uimode car no" does not clear a prioritized car mode. */
    private static String disableCarModeReflect() {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            IBinder b = (IBinder) sm.getMethod("getService", String.class).invoke(null, "uimode");
            Object um = Class.forName("android.app.IUiModeManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            try {
                // UiModeManager.DISABLE_CAR_MODE_ALL_PRIORITIES = 2
                um.getClass().getMethod("disableCarModeByCallingPackage", int.class, String.class)
                        .invoke(um, 2, "com.android.shell");
                return "reflect:all-priorities";
            } catch (NoSuchMethodException e) {
                um.getClass().getMethod("disableCarMode", int.class).invoke(um, 0);
                return "reflect:legacy";
            }
        } catch (Throwable t) {
            return "reflect failed: " + unwrap(t);
        }
    }

    // ---------------------------------------------------------------- install as Play Store

    private static final String TMP_DIR = "/data/local/tmp";
    private static final String UPDATE_APK = TMP_DIR + "/splitx-update.apk";
    private static final String UPDATE_SCRIPT = TMP_DIR + "/splitx-update.sh";
    private static final String UPDATE_LOG = TMP_DIR + "/splitx-update.log";

    /**
     * Runs "pm install -i com.android.vending" in a detached shell (own session via setsid).
     *
     * Why detached: replacing the app kills the app process; Shizuku then kills this bridge
     * (daemon=false), and an install running inside the bridge could die with it — the app
     * "crashed" and the version did not change. The detached script survives both, writes its
     * result to a log and reopens the app when the update succeeded.
     */
    private static String startDetachedInstall(String apkPath, boolean deleteApk) {
        java.io.File log = new java.io.File(UPDATE_LOG);
        java.io.File script = new java.io.File(UPDATE_SCRIPT);
        if (script.exists() && System.currentTimeMillis() - script.lastModified() < 180_000) {
            return "ERR:busy (an update is already running)";
        }
        String sh = InstallScript.build(apkPath, deleteApk, UPDATE_LOG, UPDATE_SCRIPT, "/system/bin/pm",
                "/system/bin/am", com.splitscreenx.auto.BuildConfig.APPLICATION_ID + "/.MainActivity");
        try {
            //noinspection ResultOfMethodCallIgnored
            log.delete();
            try (java.io.FileWriter w = new java.io.FileWriter(script, false)) {
                w.write(sh);
            }
            java.io.File devNull = new java.io.File("/dev/null");
            java.io.File setsid = new java.io.File("/system/bin/setsid");
            ProcessBuilder pb = setsid.exists()
                    // own session straight away: killing the bridge (and its process group) cannot reach it
                    ? new ProcessBuilder(setsid.getPath(), "/system/bin/sh", UPDATE_SCRIPT)
                    : new ProcessBuilder("/system/bin/sh", "-c",
                    "trap '' HUP; /system/bin/sh " + UPDATE_SCRIPT + " &");
            pb.redirectInput(devNull).redirectOutput(devNull).redirectError(devNull).start();
            // Only report "started" once the script is really running (it writes the log first).
            long end = SystemClock.uptimeMillis() + 5000;
            while (!log.exists() && SystemClock.uptimeMillis() < end) SystemClock.sleep(50);
            if (!log.exists()) return "ERR:installer did not start";
            log("I", "detached install started for " + apkPath + (setsid.exists() ? " (setsid)" : " (nohup)"));
            return "OK:started";
        } catch (Throwable t) {
            log("W", "detached install failed to start: " + t);
            return "ERR:" + t;
        }
    }

    @Override
    public String installApk(android.os.ParcelFileDescriptor apk, long size) {
        if (apk == null || size <= 0 || size > 512L * 1024 * 1024) return "ERR:invalid apk";
        try (java.io.InputStream in = new android.os.ParcelFileDescriptor.AutoCloseInputStream(apk);
             java.io.FileOutputStream out = new java.io.FileOutputStream(UPDATE_APK)) {
            byte[] buf = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            if (total != size) return "ERR:short read " + total + "/" + size;
        } catch (Throwable t) {
            return "ERR:copy failed: " + t;
        }
        return startDetachedInstall(UPDATE_APK, true);
    }

    @Override
    public String reinstallAsStore(String packageName, String apkPath) {
        if (packageName == null || !PACKAGE.matcher(packageName).matches()) return "ERR:invalid package";
        if (apkPath == null || !apkPath.startsWith("/data/app/") || !apkPath.endsWith(".apk") || apkPath.contains("..")
                || apkPath.contains("'")) {
            return "ERR:invalid apk path";
        }
        String where = exec("/system/bin/pm", "path", packageName);
        if (!where.contains(apkPath)) return "ERR:apk does not belong to " + packageName;
        // the original APK disappears while the package is replaced: install from a copy
        String cp = exec("/system/bin/cp", apkPath, UPDATE_APK);
        if (cp.trim().isEmpty()) return startDetachedInstall(UPDATE_APK, true);
        return startDetachedInstall(apkPath, false);
    }

    @Override
    public String installResult() {
        java.io.File log = new java.io.File(UPDATE_LOG);
        if (!log.exists()) return "";
        try {
            String text = new String(java.nio.file.Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8);
            if (!text.contains("result=")) return "RUNNING\n" + text;
            //noinspection ResultOfMethodCallIgnored
            log.delete();
            return text;
        } catch (Throwable t) {
            return "ERR:" + t;
        }
    }

    // ---------------------------------------------------------------- input

    @Override
    public void injectMotion(int displayId, MotionEvent event) {
        try {
            if (entry(displayId) == null) return;
            if (event.getSource() == InputDevice.SOURCE_UNKNOWN) event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            inject(event, displayId);
        } catch (Throwable t) {
            log("W", "injectMotion: " + unwrap(t));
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
            log("W", "injectKey: " + unwrap(t));
        }
    }

    private synchronized void inject(InputEvent event, int displayId) throws Exception {
        if (injectInputEvent == null) {
            Class<?> cls;
            try {
                cls = Class.forName("android.hardware.input.InputManagerGlobal"); // Android 14+
            } catch (ClassNotFoundException e) {
                cls = Class.forName("android.hardware.input.InputManager");
            }
            Object im = cls.getDeclaredMethod("getInstance").invoke(null);
            setDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            inputManager = im;
            injectInputEvent = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
        }
        setDisplayId.invoke(event, displayId);
        // InputManager.INJECT_INPUT_EVENT_MODE_ASYNC = 0
        injectInputEvent.invoke(inputManager, event, 0);
    }

    // ---------------------------------------------------------------- helpers

    private static String exec(String... cmd) {
        return execTimeout(20, cmd);
    }

    private static String execTimeout(int seconds, String... cmd) {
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
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return "Error: timeout running " + cmd[0] + " " + (cmd.length > 1 ? cmd[1] : "");
            }
            reader.join(1000);
            synchronized (sb) {
                return sb.toString();
            }
        } catch (Throwable t) {
            return "Error: " + t;
        }
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, Object> FIELDS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final Object NO_FIELD = new Object();

    /** Field lookup with a cache: task info objects are inspected on every poll. */
    private static Object field(Object o, String name) throws IllegalAccessException {
        String key = o.getClass().getName() + '#' + name;
        Object f = FIELDS.get(key);
        if (f == null) {
            f = NO_FIELD;
            for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Field fd = c.getDeclaredField(name);
                    fd.setAccessible(true);
                    f = fd;
                    break;
                } catch (NoSuchFieldException ignored) {
                }
            }
            FIELDS.put(key, f);
        }
        return f == NO_FIELD ? null : ((Field) f).get(o);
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
        while (t instanceof java.lang.reflect.InvocationTargetException && t.getCause() != null) t = t.getCause();
        return t;
    }
}
