package com.splitscreenx.auto.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.splitscreenx.auto.AppList;
import com.splitscreenx.auto.L;
import com.splitscreenx.auto.Prefs;
import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;
import com.splitscreenx.auto.bridge.ISplitService;
import com.splitscreenx.auto.bridge.ShellBridge;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * One split pane: a TextureView whose Surface is handed to a trusted virtual display owned by
 * the Shizuku bridge. The target app runs on that display; touches on the TextureView are mapped
 * to display coordinates and injected as real MotionEvents.
 *
 * Resize strategy: while the divider is dragged the last frame is only scaled with a fit
 * transform; the virtual display is resized once on release, so the hosted app relayouts once.
 * Its density follows a stable reference length (the pane's cross-axis), so moving the divider
 * never changes the density (= no activity recreation in the hosted app).
 */
public class PaneView extends FrameLayout implements TextureView.SurfaceTextureListener, ShellBridge.Listener {

    public interface Host {
        void onPaneTouched(PaneView pane);

        void onPaneRequestPicker(PaneView pane);
    }

    private static final long POLL_MS = 5000;
    private static final long CLOSED_GRACE_MS = 5000;
    private static final int MAX_POINTERS = 10;
    /**
     * Android's compatibility definition requires handheld screens to be at least 320dp wide
     * (smallest width). Narrower panes made apps such as Waze switch to odd layouts: field log
     * had the map pane at 377 px @ 235 dpi = 257 dp.
     */
    private static final int MIN_SW_DP = 320;

    public final int slot;
    private final Prefs prefs;
    private final ShellBridge bridge = ShellBridge.get();
    private final Handler main = new Handler(Looper.getMainLooper());
    /**
     * Per-pane worker: a slow launch (cold start, force-stop retry) in one pane must not delay
     * surface/resize/release calls of the other pane. Order within a pane is preserved.
     */
    private final ExecutorService io;
    /**
     * Output: TextureView (standard: rounded corners, undistorted preview while resizing) or
     * SurfaceView (fast: composited directly by the system, no texture copy through our window).
     * Exactly one is non-null.
     */
    private final TextureView texture;
    private final SurfaceView surfaceView;
    private final boolean fast;
    private final boolean car;
    /** Frame rate of the screen we are shown on (Android Auto stream or phone display). */
    private int hostFps;
    private final LinearLayout overlay;
    private final ImageView overlayIcon;
    private final TextView overlayText;
    private final Button overlayButton;
    private final Button overlayButton2;
    private Host host;

    private Surface surface;
    private SurfaceTexture surfaceTexture;
    private int displayId = -1;
    private int vdW, vdH, dpi;
    private int densityRefPx;
    private boolean reducedForHeat;
    private int displayFps;
    private int sessionPerf = Prefs.PERF_BALANCED;
    private String component;
    /** Android user of the target app (-1 = ours). Clones in Dual apps / work profile use theirs. */
    private int targetUser = -1;
    private boolean creating;
    private boolean launching;
    private long launchedAt;
    private boolean resizing;
    private boolean active;
    private boolean released;
    private boolean closedOverlay;
    private int generation;
    private boolean pendingTransformReset;
    private boolean pendingLaunch;
    private boolean pendingForce;
    private boolean hidden;
    private int framesSinceResize;
    private volatile String lastTopActivity;
    /** Next launch moves the app's existing task here (Send to car), whatever the setting says. */
    private boolean forceMoveOnce;
    /** Native mode ({@link AppList#NATIVE_WEB}): our own WebView, no virtual display. */
    private WebPane web;
    private CarSurfacePane direct;
    private LiveMapPane mapView;

    private void enterMap() {
        if (mapView == null) {
            if (displayId > 0 || creating || launching) dropDisplay();
            (texture != null ? texture : surfaceView).setVisibility(GONE);
            fpsLabel.setVisibility(GONE);
            mapView = new LiveMapPane(getContext(), () -> relaunch(false));
            addView(mapView, indexOfChild(overlay), new LayoutParams(-1, -1));
            hideOverlay();
        }
        mapView.visible(active && !hidden);
    }


    private void closeDirect() {
        if (mapView != null) {
            mapView.close();
            removeView(mapView);
            mapView = null;
            if (!released && !isNative()) (texture != null ? texture : surfaceView).setVisibility(VISIBLE);
        }
        if (direct == null) return;
        CarSurfacePane old = direct;
        direct = null;
        old.close();
        removeView(old);
        if (!released && !isNative()) {
            View out = texture != null ? texture : surfaceView;
            out.setVisibility(VISIBLE);
        }
    }

    private void enterDirect() {
        if (direct != null) {
            direct.setShown(active && !hidden);
            return;
        }
        if (displayId > 0 || creating || launching) dropDisplay();
        View out = texture != null ? texture : surfaceView;
        out.setVisibility(GONE);
        fpsLabel.setVisibility(GONE);
        hideOverlay();
        String pkg = component.substring(0, component.indexOf('/'));
        direct = new CarSurfacePane(getContext(), pkg, reason -> {
            if (released) return;
            boolean map = AppList.WAZE_SURFACE.equals(component);
            showOverlay(t(R.string.surface_error, label(), reason), null,
                    t(map ? R.string.live_map_open : R.string.surface_web), () -> {
                        String next = map ? AppList.WAZE_LIVE : AppList.NATIVE_WEB;
                        prefs.setTarget(slot, next, -1);
                        setTarget(next, -1);
                    }, true);
        });
        direct.setShown(active && !hidden);
        addView(direct, indexOfChild(overlay), new LayoutParams(-1, -1));
    }


    // touch forwarding state (reused objects: no allocation per touch event)
    private final MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[MAX_POINTERS];
    private final MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[MAX_POINTERS];
    private boolean gestureActive;
    private long gestureDownTime;
    private float lastX, lastY;

    // measured frame rate (TextureView output): frames received from the virtual display
    private final TextView fpsLabel;
    private int framesThisSecond;
    private int fpsLogTicks;
    private int fpsLogSum;
    private final Runnable fpsTick = this::fpsTick;

    private final Runnable commitResize = this::commitResize;
    private final Runnable resetTransform = this::doResetTransform;
    private final Runnable poll = this::poll;

    public PaneView(Context context, int slot, Prefs prefs, boolean car, boolean allowFast) {
        super(context);
        this.slot = slot;
        this.prefs = prefs;
        this.car = car;
        this.fast = allowFast && prefs.fastRender(car);
        io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "splitx-pane-" + slot);
            t.setDaemon(true);
            return t;
        });
        for (int i = 0; i < MAX_POINTERS; i++) {
            props[i] = new MotionEvent.PointerProperties();
            coords[i] = new MotionEvent.PointerCoords();
        }
        // No background: the opaque output covers the pane (avoids a full-pane overdraw per frame).
        if (!fast) {
            final float radius = Ui.dp(context, 14);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            setClipToOutline(true);
            texture = new TextureView(context);
            texture.setSurfaceTextureListener(this);
            texture.setOpaque(true);
            surfaceView = null;
            addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        } else {
            texture = null;
            surfaceView = new SurfaceView(context);
            surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override
                public void surfaceCreated(SurfaceHolder holder) {
                    onOutputAvailable(holder.getSurface());
                }

                @Override
                public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                    // w/h are the fixed buffer size here; view size changes come via onSizeChanged
                }

                @Override
                public void surfaceDestroyed(SurfaceHolder holder) {
                    onOutputDestroyed(true);
                }
            });
            addView(surfaceView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }

        overlay = new LinearLayout(context);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.CENTER);
        overlay.setBackgroundColor(Ui.OVERLAY_BG);
        overlay.setClickable(true);
        int pad = Ui.dp(context, 16);
        overlay.setPadding(pad, pad, pad, pad);

        overlayIcon = new ImageView(context);
        overlay.addView(overlayIcon, new LinearLayout.LayoutParams(Ui.dp(context, 56), Ui.dp(context, 56)));

        overlayText = Ui.text(context, "", 16, Ui.TEXT);
        overlayText.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(context, 12);
        overlay.addView(overlayText, tlp);

        overlayButton = Ui.button(context, "", null);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                Ui.dp(context, 52));
        blp.topMargin = Ui.dp(context, 16);
        overlay.addView(overlayButton, blp);

        overlayButton2 = Ui.button(context, "", null);
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                Ui.dp(context, 52));
        blp2.topMargin = Ui.dp(context, 10);
        overlay.addView(overlayButton2, blp2);

        addView(overlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        fpsLabel = Ui.text(context, "", 12, 0xFF7CFC9A);
        fpsLabel.setBackgroundColor(0xA0000000);
        int fp = Ui.dp(context, 4);
        fpsLabel.setPadding(fp, fp / 2, fp, fp / 2);
        fpsLabel.setVisibility(GONE);
        LayoutParams flp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        flp.setMargins(Ui.dp(context, 6), 0, 0, Ui.dp(context, 6));
        addView(fpsLabel, flp);
        component = prefs.component(slot);
        targetUser = prefs.user(slot);
        showOverlay(t(R.string.pane_starting), null, null, null, false);
    }

    private String t(int id) {
        return Tr.s(getContext(), id);
    }

    private String t(int id, Object... args) {
        return Tr.s(getContext(), id, args);
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public String component() {
        return component;
    }

    public String label() {
        return AppList.targetLabel(getContext(), component, targetUser);
    }

    public int targetUser() {
        return targetUser;
    }

    public boolean hasDisplay() {
        return displayId > 0;
    }

    /** Pane shows our own browser (runs directly in the Android Auto window). */
    public boolean isNative() {
        return AppList.NATIVE_WEB.equals(component) || AppList.WAZE_LIVE.equals(component) || AppList.direct(component);
    }

    /** BACK makes sense here (hosted app or own browser). */
    public boolean handlesBack() {
        return displayId > 0 || (web != null && isNative());
    }

    public boolean isTestPattern() {
        return component != null && component.endsWith(com.splitscreenx.auto.TestPatternActivity.class.getName());
    }

    /**
     * Stable length the density is derived from (pane height in a side-by-side split, pane width
     * in a stacked split). Set by the layout before the pane is measured.
     */
    public void setDensityReference(int px) {
        densityRefPx = px;
    }

    /** Frame rate reported by Android Auto for the car screen (CarActivity.onFrameRateChange). */
    public void setHostFrameRate(int fps) {
        hostFps = fps;
    }

    /**
     * Refresh rate requested for the virtual display. Rendering faster than the screen that
     * finally shows the pane only burns power; rendering slower (the old fixed 30 Hz in the phone
     * preview on a 120 Hz screen) looks laggy.
     */
    private int requestedFps(int perf) {
        // Cool: 30. Otherwise 60, also in the car where Android Auto encodes ~30 fps: a 30 Hz
        // source sampled by an unsynchronised 30 Hz encoder repeats and skips frames (visible
        // stutter, as reproduced in the car simulation) and apps handle touch only every 33 ms.
        // At 60 Hz every sample gets a fresh frame (<= 16 ms old).
        return perf == Prefs.PERF_ECO ? 30 : 60;
    }

    // ------------------------------------------------------------------ lifecycle

    public void onHostResume() {
        if (released) return;
        active = true;
        bridge.addListener(this);
        bridge.evaluate();
        ensureSession();
        schedulePoll();
        main.removeCallbacks(fpsTick);
        if (prefs.showFps() && !isNative()) {
            fpsLabel.setVisibility(VISIBLE);
            main.postDelayed(fpsTick, 1000);
        } else {
            fpsLabel.setVisibility(GONE);
        }
    }

    private void fpsTick() {
        if (!active || released) return;
        int n = framesThisSecond;
        framesThisSecond = 0;
        int req = displayFps;
        if (texture != null) {
            fpsLabel.setText(n + " / " + req + " fps");
            if (displayId > 0 && !hidden) {
                fpsLogSum += n;
                if (++fpsLogTicks >= 30) {
                    L.i("Pane " + slot + ": measured " + (fpsLogSum / fpsLogTicks) + " fps (requested " + req + ")");
                    fpsLogTicks = 0;
                    fpsLogSum = 0;
                }
            }
        } else {
            // SurfaceView frames go straight to the system compositor: not countable here
            fpsLabel.setText(req + " fps (fast)");
        }
        main.postDelayed(fpsTick, 1000);
    }

    public void onHostPause() {
        active = false;
        if (direct != null) direct.setShown(false);
        if (mapView != null) mapView.visible(false);
        main.removeCallbacks(fpsTick);
        cancelGesture();
        main.removeCallbacks(poll);
    }

    /** Releases the virtual display. Apps move back to the phone (or close, per settings). */
    public void release() {
        if (released) return;
        released = true;
        closeDirect();
        active = false;
        generation++;
        bridge.removeListener(this);
        // Only our own timers: a pending onDisplayCreated must still run so it can release an
        // orphan display created while we were shutting down.
        main.removeCallbacks(poll);
        main.removeCallbacks(commitResize);
        main.removeCallbacks(resetTransform);
        main.removeCallbacks(fpsTick);
        cancelGesture();
        if (web != null) {
            web.destroy();
            web = null;
        }
        final int id = displayId;
        displayId = -1;
        if (id > 0) {
            final ISplitService svc = bridge.service();
            run(() -> {
                try {
                    if (svc != null) svc.releaseDisplay(id);
                } catch (Exception e) {
                    L.w("releaseDisplay: " + e);
                }
            });
        }
        io.shutdown(); // already queued work (release) still runs
    }

    @Override
    public void onBridgeStateChanged(ShellBridge.State state) {
        if (released || isNative()) return; // the browser pane does not use the bridge
        if (state != ShellBridge.State.READY) {
            if (displayId > 0) L.w("Pane " + slot + ": bridge lost, display " + displayId + " gone");
            displayId = -1;
            creating = false;
            launching = false;
            gestureActive = false;
            generation++;
            showBridgeState(state);
        } else {
            ensureSession();
        }
    }

    // ------------------------------------------------------------------ app selection

    public void setComponent(String comp) {
        setTarget(comp, -1);
    }

    /** @param moveExisting take over the app's running task (e.g. from the phone screen) */
    public void setTarget(String comp, int user, boolean moveExisting) {
        forceMoveOnce = moveExisting && comp != null && !comp.startsWith("native:");
        setTarget(comp, user);
    }

    public void setTarget(String comp, int user) {
        component = comp;
        closeDirect();
        targetUser = user;
        closedOverlay = false;
        if (isNative() || web != null) ensureSession(); // enter / leave the browser mode
        else if (displayId > 0) launchCurrent(false);
        else ensureSession();
    }

    /** Shows the SurfaceView test pattern in this pane (not saved). */
    public void runVideoTest() {
        setComponent(getContext().getPackageName() + "/" + com.splitscreenx.auto.TestPatternActivity.class.getName());
    }

    /** Back to the app saved for this pane (after a test). */
    public void restoreSavedApp() {
        String saved = prefs.component(slot);
        if (saved != null) setTarget(saved, prefs.user(slot));
    }

    public void relaunch(boolean forceStop) {
        if (isNative()) {
            closeDirect();
            if (web != null) web.reload();
            else ensureSession();
        } else if (displayId > 0) launchCurrent(forceStop);
        else ensureSession();
    }

    public void sendBack() {
        if (web != null && isNative()) {
            web.back();
            return;
        }
        ISplitService svc = bridge.service();
        if (svc == null || displayId <= 0) return;
        try {
            svc.injectKey(displayId, KeyEvent.KEYCODE_BACK);
        } catch (Exception e) {
            L.w("injectKey: " + e);
        }
    }

    // ------------------------------------------------------------------ session

    /** The saved activity may have been renamed by an app update: fall back to its launcher entry. */
    private String resolveComponent() {
        if (component == null || targetUser >= 0 || AppList.isInstalled(getContext(), component)) return component;
        ComponentName cn = ComponentName.unflattenFromString(component);
        if (cn == null) return null;
        Intent li = getContext().getPackageManager().getLaunchIntentForPackage(cn.getPackageName());
        if (li == null || li.getComponent() == null) return null;
        String fixed = li.getComponent().flattenToShortString();
        L.i("Pane " + slot + ": " + component + " no longer exists, using " + fixed);
        component = fixed;
        if (!isTestPattern()) prefs.setTarget(slot, fixed, targetUser);
        return fixed;
    }

    private void ensureSession() {
        if (released) return;
        if (AppList.WAZE_LIVE.equals(component)) {
            exitNative();
            enterMap();
            return;
        }
        if (AppList.direct(component)) {
            exitNative();
            enterDirect();
            return;
        }
        if (isNative()) {
            enterNative();
            return;
        }
        exitNative();
        ShellBridge.State st = bridge.state();
        if (st != ShellBridge.State.READY) {
            showBridgeState(st);
            return;
        }
        if (component == null || resolveComponent() == null) {
            showOverlay(component == null ? t(R.string.pane_no_app) : t(R.string.pane_not_installed, label()),
                    null, t(R.string.action_pick_app), this::requestPicker, false);
            return;
        }
        if (surface == null || displayId > 0 || creating) return;
        int w = getWidth(), h = getHeight();
        if (w < 2 || h < 2) return;

        reducedForHeat = false;
        sessionPerf = prefs.effectivePerfMode(getContext());
        if (slot == Prefs.SLOT_EXTRA) sessionPerf = Prefs.PERF_ECO;
        displayFps = requestedFps(sessionPerf);
        if (slot != Prefs.SLOT_EXTRA && sessionPerf != prefs.perfMode()) L.i("Pane " + slot + ": phone is hot, using the cool preset");
        computeSize(w, h, true);
        applyBufferSize();
        creating = true;
        final int gen = generation;
        final Surface s = surface;
        final ISplitService svc = bridge.service();
        final int w0 = vdW, h0 = vdH, dpi0 = dpi;
        int opts = (prefs.imeOnCar() ? ISplitService.DISPLAY_OPT_IME_LOCAL : 0)
                | (prefs.closeOnExit() ? ISplitService.DISPLAY_OPT_DESTROY_ON_RELEASE : 0)
                | (prefs.privateDisplays() ? ISplitService.DISPLAY_OPT_PRIVATE : 0)
                | (requestedFps(sessionPerf) << ISplitService.DISPLAY_OPT_FPS_SHIFT);
        final boolean hideCarMode = prefs.hideCarMode();
        showOverlay(t(R.string.pane_opening, label()), AppList.icon(getContext(), component), null, null, false);
        run(() -> {
            String r;
            try {
                if (hideCarMode && svc != null) hideCarMode(svc);
                r = svc == null ? "ERR:bridge not ready"
                        : svc.createDisplay("SplitScreenX-" + slot, s, w0, h0, dpi0, opts, bridge.clientToken());
            } catch (Exception e) {
                r = "ERR:" + e;
            }
            final String result = r;
            main.post(() -> onDisplayCreated(gen, svc, result));
        });
    }

    /** Shows our own browser in this pane; a virtual display that was in use is released. */
    private void enterNative() {
        if (displayId > 0 || creating || launching) dropDisplay();
        View out = texture != null ? texture : surfaceView;
        if (out.getVisibility() != GONE) out.setVisibility(GONE); // frees its surface: nothing to composite
        fpsLabel.setVisibility(GONE);
        if (web == null) {
            web = new WebPane(getContext(), prefs, slot);
            addView(web, indexOfChild(overlay), new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            L.i("Pane " + slot + ": YouTube/Web pane, drawn directly in the " + (car ? "Android Auto" : "preview")
                    + " window (no virtual display, no Shizuku)");
        }
        hideOverlay();
        web.start();
    }

    private void exitNative() {
        if (web == null) return;
        web.destroy();
        removeView(web);
        web = null;
        View out = texture != null ? texture : surfaceView;
        out.setVisibility(VISIBLE); // surface comes back -> onOutputAvailable -> ensureSession
        showOverlay(t(R.string.pane_starting), null, null, null, false);
    }

    /** Releases the virtual display but keeps the pane usable (switch to the browser pane). */
    private void dropDisplay() {
        cancelGesture();
        generation++; // pending create / launch results are dropped (an orphan display is released)
        creating = false;
        launching = false;
        pendingLaunch = false;
        pendingForce = false;
        main.removeCallbacks(poll);
        final int id = displayId;
        displayId = -1;
        if (id > 0) {
            final ISplitService svc = bridge.service();
            run(() -> {
                try {
                    if (svc != null) svc.releaseDisplay(id);
                } catch (Exception e) {
                    L.w("releaseDisplay: " + e);
                }
            });
        }
    }

    private static final Object CAR_MODE_LOCK = new Object();

    /** Idempotent; both panes may call it. Runs on a pane worker thread. */
    private void hideCarMode(ISplitService svc) {
        synchronized (CAR_MODE_LOCK) {
            try {
                String q = svc.carMode(ISplitService.CAR_MODE_QUERY);
                if (q.startsWith("carMode=true")) {
                    prefs.markCarModeDisabled();
                    L.i("Hiding car mode from pane apps: " + svc.carMode(ISplitService.CAR_MODE_DISABLE));
                }
            } catch (Exception e) {
                L.w("carMode: " + e);
            }
        }
    }

    private void onDisplayCreated(int gen, ISplitService svc, String result) {
        creating = false;
        int id = -1;
        if (result != null && result.startsWith("OK:")) {
            try {
                id = Integer.parseInt(result.split(":")[1]);
            } catch (Exception ignored) {
            }
        }
        if (gen != generation || released) {
            // pane was released / bridge restarted while creating: drop the orphan display
            if (id > 0 && svc != null) {
                final int orphan = id;
                run(() -> {
                    try {
                        svc.releaseDisplay(orphan);
                    } catch (Exception ignored) {
                    }
                });
            }
            return;
        }
        if (id <= 0) {
            L.w("Pane " + slot + ": createDisplay failed: " + result);
            showOverlay(t(R.string.pane_display_failed, shorten(result)), null, t(R.string.action_retry),
                    this::ensureSession, false);
            return;
        }
        displayId = id;
        schedulePoll();
        L.i("Pane " + slot + ": display " + id + " " + vdW + "x" + vdH + "@" + dpi
                + " (" + (vdW * 160 / dpi) + "x" + (vdH * 160 / dpi) + "dp) perf=" + sessionPerf
                + " fps=" + requestedFps(sessionPerf) + (fast ? " fast" : " std")
                + (hostFps > 0 ? " aa=" + hostFps : "")
                + " (" + result + ")");
        if (surface == null || hidden) {
            // surface vanished meanwhile / pane hidden; keep the display running headless
            setRemoteSurface(null);
        }
        launchCurrent(false);
    }

    private void launchCurrent(boolean forceStop) {
        if (displayId <= 0 || component == null) return;
        if (launching) {
            // e.g. the user picked another app while the previous one was still opening
            pendingLaunch = true;
            pendingForce |= forceStop;
            return;
        }
        cancelGesture();
        launching = true;
        closedOverlay = false;
        final int gen = generation;
        final int id = displayId;
        final String comp = component;
        final ISplitService svc = bridge.service();
        final int user = targetUser >= 0 ? targetUser : Process.myUid() / 100000;
        boolean own = comp.startsWith(getContext().getPackageName() + "/");
        boolean move = prefs.moveExisting() || forceMoveOnce;
        forceMoveOnce = false;
        int opts = own ? 0 : (move ? ISplitService.LAUNCH_OPT_MOVE_EXISTING : 0)
                | (forceStop ? ISplitService.LAUNCH_OPT_FORCE_STOP : 0)
                | (prefs.autoForce() ? ISplitService.LAUNCH_OPT_AUTO_FORCE : 0);
        showOverlay(t(R.string.pane_opening, label()), AppList.icon(getContext(), comp), null, null, false);
        run(() -> {
            String r;
            try {
                r = svc == null ? "ERR:bridge not ready" : svc.launch(id, comp, user, opts);
            } catch (Exception e) {
                r = "ERR:" + e;
            }
            final String result = r;
            main.post(() -> onLaunched(gen, comp, user, result));
        });
    }

    private void onLaunched(int gen, String comp, int user, String result) {
        if (gen != generation || released) return;
        launching = false;
        launchedAt = SystemClock.uptimeMillis();
        L.i("Pane " + slot + ": launch " + comp + " user=" + user + " -> " + result);
        logCarConnection(user);
        if (user != 0) logCarConnection(0); // main user, for comparison
        if (pendingLaunch) {
            boolean f = pendingForce;
            pendingLaunch = false;
            pendingForce = false;
            launchCurrent(f);
            return;
        }
        Drawable icon = AppList.icon(getContext(), comp);
        if (result.startsWith("OK")) {
            hideOverlay();
        } else if (result.startsWith("WARN")) {
            String why = result.contains("ELSEWHERE") ? t(R.string.pane_warn_elsewhere) : t(R.string.pane_warn_not_shown);
            showOverlay(t(R.string.pane_not_shown, label()) + "\n" + why, icon, t(R.string.action_force_reopen),
                    () -> launchCurrent(true), true);
        } else {
            showOverlay(t(R.string.pane_launch_failed, label(), shorten(result)), icon, t(R.string.action_retry),
                    () -> launchCurrent(false), true);
        }
    }

    private final java.util.Set<Integer> carConnLogged = new java.util.HashSet<>();

    /**
     * Logs once per user and app session what that user's apps see of the Android Auto
     * connection (Waze shows its turn list instead of the map while it sees one).
     */
    private void logCarConnection(int user) {
        if (!car || !carConnLogged.add(user)) return; // once per user and car session
        final ISplitService svc = bridge.service();
        if (svc == null) return;
        run(() -> {
            try {
                L.i("Android Auto connection seen by apps of user " + user + ": " + svc.carConnection(user));
            } catch (Exception e) {
                L.w("carConnection: " + e);
            }
        });
    }

    private void schedulePoll() {
        main.removeCallbacks(poll);
        if (active && !released) main.postDelayed(poll, POLL_MS);
    }

    private void poll() {
        if (!active || released) return;
        schedulePoll();
        // Nothing to watch while hidden / busy; avoids needless binder + system_server work.
        if (hidden || displayId <= 0 || launching || creating) return;
        // Reduce pixels in-place. Keep the task, display ID and refresh request intact.
        // Latch until the next display session so temperature fluctuations cannot cause churn.
        if (!resizing && !gestureActive && !reducedForHeat && sessionPerf != Prefs.PERF_ECO
                && prefs.autoEco() && com.splitscreenx.auto.Thermal.isHot(getContext())) {
            reducedForHeat = true;
            L.i("Pane " + slot + ": thermal load, lowering resolution in place");
            commitResize();
        }
        final int gen = generation;
        final int id = displayId;
        final ISplitService svc = bridge.service();
        if (svc == null) return;
        run(() -> {
            String top;
            try {
                String act = svc.topActivity(id);
                if (act != null && !act.isEmpty() && !"?".equals(act) && !act.equals(lastTopActivity)) {
                    // e.g. Waze switching to another screen when navigation starts
                    L.i("Pane " + slot + ": top activity " + act.replace('|', ' ') + " (u)");
                    lastTopActivity = act;
                }
                if (act == null || "?".equals(act)) top = act;
                else if (act.isEmpty()) top = "";
                else {
                    String comp = act.substring(0, act.indexOf('|') >= 0 ? act.indexOf('|') : act.length());
                    int slash = comp.indexOf('/');
                    top = slash > 0 ? comp.substring(0, slash) : comp;
                }
            } catch (Exception e) {
                return;
            }
            final String tp = top;
            main.post(() -> {
                if (gen != generation || released || launching || displayId != id) return;
                if (tp == null || "?".equals(tp)) return;
                if (tp.isEmpty()) {
                    if (!closedOverlay && SystemClock.uptimeMillis() - launchedAt > CLOSED_GRACE_MS) {
                        closedOverlay = true;
                        showOverlay(t(R.string.pane_closed, label()), AppList.icon(getContext(), component),
                                t(R.string.action_reopen), () -> launchCurrent(false), true);
                    }
                } else if (closedOverlay) {
                    closedOverlay = false;
                    hideOverlay();
                }
            });
        });
    }

    // ------------------------------------------------------------------ sizing

    private void computeSize(int viewW, int viewH, boolean fresh) {
        float res = prefs.effectiveResolution(reducedForHeat ? Prefs.PERF_ECO : sessionPerf);
        int newW = Math.max(16, Math.round(viewW * res));
        int newH = Math.max(16, Math.round(viewH * res));
        int ref = Math.max(16, Math.round((densityRefPx > 0 ? densityRefPx : viewH) * res));
        int wantDpi = Math.max(72, Math.min(640, Math.round(ref / 3f * prefs.density(slot))));
        int swCap = Math.max(72, Math.min(newW, newH) * 160 / MIN_SW_DP);
        if (fresh || dpi <= 0 || Math.abs(wantDpi - dpi) > dpi * 0.15f) {
            // new session / rotation / other car screen
            dpi = Math.min(wantDpi, swCap);
        } else if (dpi > swCap * 1.05f) {
            // pane made narrower than 320dp: lower the density once (only on drag end, never while
            // dragging); widening never raises it again, so the app is not recreated back and forth
            dpi = swCap;
        }
        vdW = newW;
        vdH = newH;
    }

    public void beginResize() {
        resizing = true;
        cancelGesture();
        main.removeCallbacks(commitResize);
    }

    public void endResize() {
        resizing = false;
        main.removeCallbacks(commitResize);
        main.postDelayed(commitResize, 60);
    }

    private void commitResize() {
        if (released || resizing) return;
        int w = getWidth(), h = getHeight();
        if (w < 2 || h < 2) return;
        if (displayId <= 0) {
            ensureSession();
            return;
        }
        int oldW = vdW, oldH = vdH, oldDpi = dpi;
        computeSize(w, h, false);
        if (vdW == oldW && vdH == oldH && dpi == oldDpi) {
            if (texture != null) texture.setTransform(null);
            return;
        }
        applyBufferSize();
        final int id = displayId, nw = vdW, nh = vdH, nd = dpi;
        final ISplitService svc = bridge.service();
        run(() -> {
            try {
                if (svc != null) svc.resizeDisplay(id, nw, nh, nd);
            } catch (Exception e) {
                L.w("resizeDisplay: " + e);
            }
        });
        if (texture != null) {
            pendingTransformReset = true;
            framesSinceResize = 0;
            main.removeCallbacks(resetTransform);
            main.postDelayed(resetTransform, 400);
        }
    }

    private void doResetTransform() {
        pendingTransformReset = false;
        if (texture != null) texture.setTransform(null);
    }

    /** Output buffer = virtual display size (TextureView: consumer size; SurfaceView: scaled by the system). */
    private void applyBufferSize() {
        if (vdW <= 0 || vdH <= 0) return;
        if (surfaceTexture != null) surfaceTexture.setDefaultBufferSize(vdW, vdH);
        if (surfaceView != null) surfaceView.getHolder().setFixedSize(vdW, vdH);
    }

    /** Scales the current frame into the view without distortion while the real resize is pending. */
    private void applyFitTransform(int w, int h) {
        if (texture == null || vdW <= 0 || vdH <= 0 || w <= 0 || h <= 0) return;
        float s = Math.min((float) w / vdW, (float) h / vdH);
        float cw = vdW * s, ch = vdH * s;
        Matrix m = new Matrix();
        m.setScale(cw / w, ch / h);
        m.postTranslate((w - cw) / 2f, (h - ch) / 2f);
        texture.setTransform(m);
    }

    private void setRemoteSurface(final Surface s) {
        final int id = displayId;
        final ISplitService svc = bridge.service();
        if (id <= 0 || svc == null) return;
        final int nw = vdW, nh = vdH, nd = dpi;
        run(() -> {
            try {
                svc.setSurface(id, s);
                if (s != null) svc.resizeDisplay(id, nw, nh, nd);
            } catch (Exception e) {
                L.w("setSurface: " + e);
            }
        });
    }

    // ------------------------------------------------------------------ SurfaceTextureListener

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        surfaceTexture = st;
        onOutputAvailable(new Surface(st));
    }

    private void onOutputAvailable(Surface s) {
        surface = s;
        if (displayId > 0) {
            computeSize(getWidth(), getHeight(), false);
            applyBufferSize();
            if (!hidden) setRemoteSurface(surface);
        } else {
            ensureSession();
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        onOutputSizeChanged(w, h);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (surfaceView != null && surface != null) onOutputSizeChanged(w, h); // TextureView reports its own
    }

    private void onOutputSizeChanged(int w, int h) {
        if (displayId <= 0) {
            ensureSession();
            return;
        }
        applyFitTransform(w, h);
        if (!resizing) {
            main.removeCallbacks(commitResize);
            main.postDelayed(commitResize, 120);
        }
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        onOutputDestroyed(false);
        return true;
    }

    /**
     * @param synchronous SurfaceView: the system destroys the surface as soon as this returns, so
     *                    detach it from the virtual display right now (a quick binder call).
     */
    private void onOutputDestroyed(boolean synchronous) {
        cancelGesture();
        final Surface old = surface;
        final boolean ownSurface = surfaceView == null; // a SurfaceView's surface belongs to its holder
        surface = null;
        surfaceTexture = null;
        final int id = displayId;
        final ISplitService svc = bridge.service();
        Runnable detach = () -> {
            try {
                // Keep the display (and the app state) alive without a surface.
                if (id > 0 && svc != null) svc.setSurface(id, null);
            } catch (Exception ignored) {
            }
            if (ownSurface && old != null) old.release();
        };
        if (synchronous) detach.run();
        else run(detach);
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        framesThisSecond++;
        if (pendingTransformReset && ++framesSinceResize >= 2) {
            main.removeCallbacks(resetTransform);
            resetTransform.run();
        }
    }

    // ------------------------------------------------------------------ touch

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if ((web != null || direct != null || mapView != null) && isNative() && overlay.getVisibility() != View.VISIBLE) {
            // our own browser handles its touches directly (no injection)
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && host != null) host.onPaneTouched(this);
            return false;
        }
        return overlay.getVisibility() != View.VISIBLE;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN && host != null) host.onPaneTouched(this);
        if (overlay.getVisibility() == View.VISIBLE) return true;
        forward(ev);
        return true;
    }

    private void forward(MotionEvent ev) {
        int action = ev.getActionMasked();
        ISplitService svc = bridge.service();
        if (svc == null || displayId <= 0 || resizing || pendingTransformReset) return;
        // a gesture that started while input was blocked must not arrive half-way through
        if (!gestureActive && action != MotionEvent.ACTION_DOWN) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0 || vdW <= 0 || vdH <= 0) return;
        float sx = (float) vdW / w, sy = (float) vdH / h;
        int n = Math.min(ev.getPointerCount(), MAX_POINTERS);
        for (int i = 0; i < n; i++) {
            ev.getPointerProperties(i, props[i]);
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
        }
        // Keep the batched (historical) samples of MOVE events: smoother map panning / scrolling.
        int hist = ev.getHistorySize();
        MotionEvent m = null;
        for (int hi = 0; hi <= hist; hi++) {
            for (int i = 0; i < n; i++) {
                if (hi < hist) ev.getHistoricalPointerCoords(i, hi, coords[i]);
                else ev.getPointerCoords(i, coords[i]);
                coords[i].x = clamp(coords[i].x * sx, vdW - 1);
                coords[i].y = clamp(coords[i].y * sy, vdH - 1);
                if (coords[i].pressure <= 0f) coords[i].pressure = 1f;
                if (coords[i].size <= 0f) coords[i].size = 1f;
            }
            long tm = hi < hist ? ev.getHistoricalEventTime(hi) : ev.getEventTime();
            if (m == null) {
                m = MotionEvent.obtain(ev.getDownTime(), tm, ev.getAction(), n, props, coords,
                        ev.getMetaState(), 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            } else {
                m.addBatch(tm, coords, ev.getMetaState());
            }
        }
        lastX = coords[0].x;
        lastY = coords[0].y;
        if (action == MotionEvent.ACTION_DOWN) {
            gestureActive = true;
            gestureDownTime = ev.getDownTime();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            gestureActive = false;
        }
        try {
            svc.injectMotion(displayId, m);
        } catch (Exception e) {
            L.w("injectMotion: " + e);
        } finally {
            m.recycle();
        }
    }

    /**
     * Ends a gesture that is still "down" in the hosted app (overlay shown, resize started, pane
     * hidden...). Without it the app keeps a stuck virtual finger and ignores further taps.
     */
    private void cancelGesture() {
        if (!gestureActive) return;
        gestureActive = false;
        ISplitService svc = bridge.service();
        if (svc == null || displayId <= 0) return;
        props[0].clear();
        props[0].id = 0;
        props[0].toolType = MotionEvent.TOOL_TYPE_FINGER;
        coords[0].clear();
        coords[0].x = lastX;
        coords[0].y = lastY;
        coords[0].pressure = 1f;
        coords[0].size = 1f;
        MotionEvent c = MotionEvent.obtain(gestureDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL,
                1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            svc.injectMotion(displayId, c);
        } catch (Exception ignored) {
        } finally {
            c.recycle();
        }
    }

    private void run(Runnable r) {
        try {
            io.execute(r);
        } catch (RejectedExecutionException e) {
            // pane already released: still run cleanup work (e.g. Surface release) off the UI thread
            ShellBridge.IO.execute(r);
        }
    }

    /**
     * Hidden panes (other pane maximized) must not keep a surface attached: an undrawn
     * TextureView never returns its buffers, which can stall the virtual display's producer.
     */
    public void setHidden(boolean hide) {
        if (hidden == hide) return;
        hidden = hide;
        if (direct != null) direct.setShown(active && !hide);
        if (mapView != null) mapView.visible(active && !hide);
        if (hide) cancelGesture();
        // SurfaceView: becoming INVISIBLE / VISIBLE destroys / recreates its surface, and the
        // holder callbacks detach / attach it.
        if (displayId <= 0 || surfaceView != null) return;
        if (hide) {
            setRemoteSurface(null);
        } else if (surface != null && surfaceTexture != null) {
            applyBufferSize();
            setRemoteSurface(surface);
        }
    }

    private static float clamp(float v, int max) {
        return v < 0 ? 0 : (v > max ? max : v);
    }

    // ------------------------------------------------------------------ overlay

    private void requestPicker() {
        if (host != null) host.onPaneRequestPicker(this);
    }

    private void showBridgeState(ShellBridge.State st) {
        String text = ShellBridge.describe(getContext(), st);
        if (st == ShellBridge.State.NEED_PERMISSION) {
            showOverlay(text, null, t(R.string.action_request_permission), bridge::requestPermission, false);
        } else if (st == ShellBridge.State.CONNECTING) {
            showOverlay(text, null, null, null, false);
        } else {
            showOverlay(text, null, t(R.string.action_recheck), bridge::evaluate, false);
        }
    }

    private void showOverlay(String text, Drawable icon, String button, Runnable action, boolean pickerButton) {
        cancelGesture();
        overlayText.setText(text);
        overlayIcon.setImageDrawable(icon);
        overlayIcon.setVisibility(icon != null ? View.VISIBLE : View.GONE);
        if (button != null && action != null) {
            overlayButton.setText(button);
            overlayButton.setOnClickListener(v -> action.run());
            overlayButton.setVisibility(View.VISIBLE);
        } else {
            overlayButton.setVisibility(View.GONE);
        }
        if (pickerButton) {
            overlayButton2.setText(t(R.string.action_change_app));
            overlayButton2.setOnClickListener(v -> requestPicker());
            overlayButton2.setVisibility(View.VISIBLE);
        } else {
            overlayButton2.setVisibility(View.GONE);
        }
        overlay.setVisibility(View.VISIBLE);
    }

    private void hideOverlay() {
        overlay.setVisibility(View.GONE);
    }

    private static String shorten(String s) {
        if (s == null) return "";
        if (s.startsWith("ERR:") || s.startsWith("WARN:")) s = s.substring(s.indexOf(':') + 1);
        return s.length() > 160 ? s.substring(0, 160) + "…" : s;
    }
}
