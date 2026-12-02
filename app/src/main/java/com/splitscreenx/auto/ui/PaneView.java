package com.splitscreenx.auto.ui;

import android.content.Context;
import android.graphics.Color;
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
import com.splitscreenx.auto.bridge.ISplitService;
import com.splitscreenx.auto.bridge.ShellBridge;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One split pane: a TextureView whose Surface is handed to a trusted virtual display owned by
 * the Shizuku bridge. The target app runs on that display; touches on the TextureView are mapped
 * to display coordinates and injected as real MotionEvents.
 *
 * Resize strategy (taken from AACast's ResizeCoordinator idea): while the divider is dragged the
 * last frame is only scaled with a fit transform; the virtual display is resized once on release,
 * so the hosted app relayouts once instead of every frame.
 */
public class PaneView extends FrameLayout implements TextureView.SurfaceTextureListener, ShellBridge.Listener {

    public interface Host {
        void onPaneTouched(PaneView pane);

        void onPaneRequestPicker(PaneView pane);
    }

    private static final long POLL_MS = 5000;
    private static final long CLOSED_GRACE_MS = 5000;

    public final int slot;
    private final Prefs prefs;
    private final ShellBridge bridge = ShellBridge.get();
    private final Handler main = new Handler(Looper.getMainLooper());
    /**
     * Per-pane worker: a slow launch (cold start, force-stop retry) in one pane must not delay
     * surface/resize/release calls of the other pane. Order within a pane is preserved.
     */
    private final ExecutorService io;
    private final TextureView texture;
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

    private final Runnable commitResize = this::commitResize;
    private final Runnable resetTransform = this::doResetTransform;
    private final Runnable poll = this::poll;

    public PaneView(Context context, int slot, Prefs prefs) {
        super(context);
        this.slot = slot;
        this.prefs = prefs;
        io = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "splitx-pane-" + slot);
            t.setDaemon(true);
            return t;
        });
        setBackgroundColor(Color.BLACK);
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
        addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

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
        component = prefs.component(slot);
        targetUser = prefs.user(slot);
        showOverlay("Memulakan…", null, null, null, null);
    }

    public void setHost(Host host) {
        this.host = host;
    }

    public String component() {
        return component;
    }

    public String label() {
        String l = AppList.label(getContext(), component);
        if (targetUser >= 0) l = l.replace(" (tidak dipasang)", "") + " [" + AppList.profileName(null, targetUser) + "]";
        return l;
    }

    public int targetUser() {
        return targetUser;
    }

    public boolean hasDisplay() {
        return displayId > 0;
    }

    // ------------------------------------------------------------------ lifecycle

    public void onHostResume() {
        if (released) return;
        active = true;
        bridge.addListener(this);
        bridge.evaluate();
        ensureSession();
        main.removeCallbacks(poll);
        main.postDelayed(poll, POLL_MS);
    }

    public void onHostPause() {
        active = false;
        main.removeCallbacks(poll);
    }

    /** Releases the virtual display. Apps move back to the phone (or close, per settings). */
    public void release() {
        if (released) return;
        released = true;
        active = false;
        generation++;
        bridge.removeListener(this);
        main.removeCallbacksAndMessages(null);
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
        if (released) return;
        if (state != ShellBridge.State.READY) {
            if (displayId > 0) L.w("Pane " + slot + ": bridge lost, display " + displayId + " gone");
            displayId = -1;
            creating = false;
            launching = false;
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

    public void setTarget(String comp, int user) {
        component = comp;
        targetUser = user;
        closedOverlay = false;
        if (displayId > 0) launchCurrent(false);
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
        if (displayId > 0) launchCurrent(forceStop);
        else ensureSession();
    }

    public void sendBack() {
        ISplitService svc = bridge.service();
        if (svc == null || displayId <= 0) return;
        try {
            svc.injectKey(displayId, KeyEvent.KEYCODE_BACK);
        } catch (Exception e) {
            L.w("injectKey: " + e);
        }
    }

    // ------------------------------------------------------------------ session

    private void ensureSession() {
        if (released) return;
        ShellBridge.State st = bridge.state();
        if (st != ShellBridge.State.READY) {
            showBridgeState(st);
            return;
        }
        if (component == null || (targetUser < 0 && !AppList.isInstalled(getContext(), component))) {
            showOverlay(component == null ? "Belum ada app untuk panel ini." : label() + "\ntidak dipasang.",
                    null, "Pilih app", () -> {
                        if (host != null) host.onPaneRequestPicker(this);
                    }, null);
            return;
        }
        if (surface == null || displayId > 0 || creating) return;
        int w = texture.getWidth(), h = texture.getHeight();
        if (w < 2 || h < 2) return;

        computeSize(w, h, true);
        creating = true;
        final int gen = generation;
        final Surface s = surface;
        final ISplitService svc = bridge.service();
        final int w0 = vdW, h0 = vdH, dpi0 = dpi;
        int opts = (prefs.imeOnCar() ? ISplitService.DISPLAY_OPT_IME_LOCAL : 0)
                | (prefs.closeOnExit() ? ISplitService.DISPLAY_OPT_DESTROY_ON_RELEASE : 0)
                | (prefs.perfMode() != Prefs.PERF_MAX ? ISplitService.DISPLAY_OPT_FPS_30 : 0);
        final boolean hideCarMode = prefs.hideCarMode();
        showOverlay("Membuka " + label() + "…", AppList.icon(getContext(), component), null, null, null);
        run(() -> {
            String r;
            try {
                // Before the app starts: with car mode on, Waze / YT Auto & co. show an Android
                // Auto "companion" UI (no map, no video) instead of their normal phone UI.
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
            showOverlay("Gagal cipta paparan maya:\n" + shorten(result), null, "Cuba lagi", this::ensureSession, null);
            return;
        }
        displayId = id;
        L.i("Pane " + slot + ": display " + id + " " + vdW + "x" + vdH + "@" + dpi + " (" + result + ")");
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
        launching = true;
        closedOverlay = false;
        final int gen = generation;
        final int id = displayId;
        final String comp = component;
        final ISplitService svc = bridge.service();
        final int user = targetUser >= 0 ? targetUser : Process.myUid() / 100000;
        boolean own = comp.startsWith(getContext().getPackageName() + "/");
        int opts = own ? 0 : (prefs.moveExisting() ? ISplitService.LAUNCH_OPT_MOVE_EXISTING : 0)
                | (forceStop ? ISplitService.LAUNCH_OPT_FORCE_STOP : 0)
                | (prefs.autoForce() ? ISplitService.LAUNCH_OPT_AUTO_FORCE : 0);
        showOverlay("Membuka " + label() + "…", AppList.icon(getContext(), comp), null, null, null);
        run(() -> {
            String r;
            try {
                r = svc == null ? "ERR:bridge not ready" : svc.launch(id, comp, user, opts);
            } catch (Exception e) {
                r = "ERR:" + e;
            }
            final String result = r;
            main.post(() -> {
                if (gen != generation || released) return;
                launching = false;
                launchedAt = SystemClock.uptimeMillis();
                L.i("Pane " + slot + ": launch " + comp + " -> " + result);
                if (pendingLaunch) {
                    boolean f = pendingForce;
                    pendingLaunch = false;
                    pendingForce = false;
                    launchCurrent(f);
                    return;
                }
                if (result.startsWith("OK")) {
                    hideOverlay();
                } else if (result.startsWith("WARN")) {
                    showOverlay(label() + " tidak muncul di panel ini.\n" + shorten(result),
                            AppList.icon(getContext(), comp), "Paksa buka semula", () -> launchCurrent(true),
                            "Tukar app");
                } else {
                    showOverlay("Gagal buka " + label() + ":\n" + shorten(result), AppList.icon(getContext(), comp),
                            "Cuba lagi", () -> launchCurrent(false), "Tukar app");
                }
            });
        });
    }

    private void poll() {
        if (!active || released) return;
        main.postDelayed(poll, POLL_MS);
        if (displayId <= 0 || launching || creating) return;
        final int gen = generation;
        final int id = displayId;
        final ISplitService svc = bridge.service();
        if (svc == null) return;
        run(() -> {
            String top;
            try {
                top = svc.topPackage(id);
            } catch (Exception e) {
                return;
            }
            final String t = top;
            main.post(() -> {
                if (gen != generation || released || launching || displayId != id) return;
                if (t == null || "?".equals(t)) return;
                if (t.isEmpty()) {
                    if (!closedOverlay && SystemClock.uptimeMillis() - launchedAt > CLOSED_GRACE_MS) {
                        closedOverlay = true;
                        showOverlay(label() + " telah ditutup.", AppList.icon(getContext(), component),
                                "Buka semula", () -> launchCurrent(false), "Tukar app");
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
        float res = prefs.effectiveResolution();
        int newW = Math.max(16, Math.round(viewW * res));
        int newH = Math.max(16, Math.round(viewH * res));
        // Density follows the pane height, which does not change when the divider moves, so the
        // hosted app never gets a density change (= activity recreation) while resizing.
        if (fresh || dpi <= 0 || Math.abs(newH - vdH) > vdH * 0.15f) {
            dpi = Math.max(72, Math.min(640, Math.round(newH / 3f * prefs.density(slot))));
        }
        vdW = newW;
        vdH = newH;
    }

    public void beginResize() {
        resizing = true;
        main.removeCallbacks(commitResize);
    }

    public void endResize() {
        resizing = false;
        main.removeCallbacks(commitResize);
        main.postDelayed(commitResize, 60);
    }

    private void commitResize() {
        if (released || resizing) return;
        int w = texture.getWidth(), h = texture.getHeight();
        if (w < 2 || h < 2) return;
        if (displayId <= 0) {
            ensureSession();
            return;
        }
        int oldW = vdW, oldH = vdH, oldDpi = dpi;
        computeSize(w, h, false);
        if (vdW == oldW && vdH == oldH && dpi == oldDpi) {
            texture.setTransform(null);
            return;
        }
        if (surfaceTexture != null) surfaceTexture.setDefaultBufferSize(vdW, vdH);
        final int id = displayId, nw = vdW, nh = vdH, nd = dpi;
        final ISplitService svc = bridge.service();
        run(() -> {
            try {
                if (svc != null) svc.resizeDisplay(id, nw, nh, nd);
            } catch (Exception e) {
                L.w("resizeDisplay: " + e);
            }
        });
        pendingTransformReset = true;
        framesSinceResize = 0;
        main.removeCallbacks(resetTransform);
        main.postDelayed(resetTransform, 400);
    }

    private void doResetTransform() {
        pendingTransformReset = false;
        texture.setTransform(null);
    }

    /** Scales the current frame into the view without distortion while the real resize is pending. */
    private void applyFitTransform(int w, int h) {
        if (vdW <= 0 || vdH <= 0 || w <= 0 || h <= 0) return;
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
        surface = new Surface(st);
        if (displayId > 0) {
            computeSize(w, h, false);
            st.setDefaultBufferSize(vdW, vdH);
            if (!hidden) setRemoteSurface(surface);
        } else {
            ensureSession();
        }
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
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
        final Surface old = surface;
        surface = null;
        surfaceTexture = null;
        final int id = displayId;
        final ISplitService svc = bridge.service();
        run(() -> {
            try {
                // Keep the display (and the app state) alive without a surface.
                if (id > 0 && svc != null) svc.setSurface(id, null);
            } catch (Exception ignored) {
            }
            if (old != null) old.release();
        });
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (pendingTransformReset && ++framesSinceResize >= 2) {
            main.removeCallbacks(resetTransform);
            resetTransform.run();
        }
    }

    // ------------------------------------------------------------------ touch

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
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
        ISplitService svc = bridge.service();
        if (svc == null || displayId <= 0 || resizing || pendingTransformReset) return;
        int w = texture.getWidth(), h = texture.getHeight();
        if (w <= 0 || h <= 0 || vdW <= 0 || vdH <= 0) return;
        float sx = (float) vdW / w, sy = (float) vdH / h;
        int n = ev.getPointerCount();
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[n];
        for (int i = 0; i < n; i++) {
            props[i] = new MotionEvent.PointerProperties();
            ev.getPointerProperties(i, props[i]);
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
        }
        // Keep the batched (historical) samples of MOVE events: smoother map panning / scrolling.
        int hist = ev.getHistorySize();
        MotionEvent m = null;
        for (int hi = 0; hi <= hist; hi++) {
            MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[n];
            for (int i = 0; i < n; i++) {
                coords[i] = new MotionEvent.PointerCoords();
                if (hi < hist) ev.getHistoricalPointerCoords(i, hi, coords[i]);
                else ev.getPointerCoords(i, coords[i]);
                coords[i].x = clamp(coords[i].x * sx, vdW - 1);
                coords[i].y = clamp(coords[i].y * sy, vdH - 1);
                if (coords[i].pressure <= 0f) coords[i].pressure = 1f;
                if (coords[i].size <= 0f) coords[i].size = 1f;
            }
            long t = hi < hist ? ev.getHistoricalEventTime(hi) : ev.getEventTime();
            if (m == null) {
                m = MotionEvent.obtain(ev.getDownTime(), t, ev.getAction(), n, props, coords,
                        ev.getMetaState(), 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            } else {
                m.addBatch(t, coords, ev.getMetaState());
            }
        }
        try {
            svc.injectMotion(displayId, m);
        } catch (Exception e) {
            L.w("injectMotion: " + e);
        } finally {
            m.recycle();
        }
    }

    private void run(Runnable r) {
        try {
            io.execute(r);
        } catch (java.util.concurrent.RejectedExecutionException e) {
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
        if (displayId <= 0) return;
        if (hide) {
            setRemoteSurface(null);
        } else if (surface != null && surfaceTexture != null) {
            surfaceTexture.setDefaultBufferSize(vdW, vdH);
            setRemoteSurface(surface);
        }
    }

    private static float clamp(float v, int max) {
        return v < 0 ? 0 : (v > max ? max : v);
    }

    // ------------------------------------------------------------------ overlay

    private void showBridgeState(ShellBridge.State st) {
        if (st == ShellBridge.State.NEED_PERMISSION) {
            showOverlay(ShellBridge.describe(st), null, "Minta kebenaran (lihat telefon)", bridge::requestPermission, null);
        } else if (st == ShellBridge.State.CONNECTING) {
            showOverlay(ShellBridge.describe(st), null, null, null, null);
        } else {
            showOverlay(ShellBridge.describe(st), null, "Semak semula", bridge::evaluate, null);
        }
    }

    private void showOverlay(String text, Drawable icon, String button, Runnable action, String pickerButton) {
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
        if (pickerButton != null) {
            overlayButton2.setText(pickerButton);
            overlayButton2.setOnClickListener(v -> {
                if (host != null) host.onPaneRequestPicker(this);
            });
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
