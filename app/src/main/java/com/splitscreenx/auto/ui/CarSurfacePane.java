package com.splitscreenx.auto.ui;

import android.content.*;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import androidx.car.app.*;
import androidx.car.app.serialization.Bundleable;
import com.splitscreenx.auto.L;

/**
 * Experimental surface-only AndroidX host. No template UI, identity overrides,
 * cross-profile binding, or privileged operations. Each app authenticates us.
 */
final class CarSurfacePane extends FrameLayout implements ServiceConnection, TextureView.SurfaceTextureListener {
    interface Failure { void show(String stage); }
    interface Call { void run() throws Exception; }
    private final Context app;
    private final String pkg;
    private final Failure failure;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final TextureView texture;
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private ICarApp client;
    private ISurfaceCallback renderer;
    private Surface output;
    private Bundleable attached;
    private boolean closed, bound, started, resumed, shown = true, connected, firstFrame;
    private String phase = "bind";
    private final Runnable timeout = () -> fail(phase + " timeout");
    private final Runnable resize = this::attachSurface;

    CarSurfacePane(Context c, String pkg, Failure failure) {
        super(c);
        this.pkg = pkg;
        this.failure = failure;
        app = com.splitscreenx.auto.App.get();
        texture = new TextureView(c);
        texture.setSurfaceTextureListener(this);
        addView(texture, new LayoutParams(-1, -1));
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            public boolean onScale(ScaleGestureDetector d) {
                send(() -> renderer.onScale(d.getFocusX(), d.getFocusY(), d.getScaleFactor()));
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            public boolean onDown(MotionEvent e) { return true; }
            public boolean onSingleTapUp(MotionEvent e) {
                send(() -> renderer.onClick(e.getX(), e.getY()));
                return true;
            }
            public boolean onScroll(MotionEvent a, MotionEvent b, float x, float y) {
                if (!pinch.isInProgress()) send(() -> renderer.onScroll(x, y));
                return true;
            }
            public boolean onFling(MotionEvent a, MotionEvent b, float x, float y) {
                send(() -> renderer.onFling(x, y));
                return true;
            }
        });
        gestures.setIsLongpressEnabled(false);
    }

    public boolean onTouchEvent(MotionEvent e) {
        pinch.onTouchEvent(e);
        gestures.onTouchEvent(e);
        return true;
    }

    private void send(Call call) {
        if (attached != null && renderer != null && !closed) attempt(call);
    }

    private void attempt(Call call) {
        if (closed) return;
        try { call.run(); }
        catch (Exception e) { fail(phase + " " + e.getClass().getSimpleName()); }
    }

    private void fail(String reason) {
        if (closed) return;
        L.w("CarSurface " + pkg + ": " + reason);
        close();
        failure.show(reason);
    }

    private IOnDoneCallback done(String stage, Call next) {
        return new IOnDoneCallback.Stub() {
            public int getInterfaceVersion() { return 1; }
            public void onFailure(Bundleable error) {
                main.post(() -> fail(stage + " rejected"));
            }
            public void onSuccess(Bundleable response) {
                if (next != null) main.post(() -> attempt(next));
            }
        };
    }

    private final IAppHost appHost = new IAppHost.Stub() {
        public int getInterfaceVersion() { return 1; }
        public void invalidate() {}
        public void showToast(CharSequence s, int duration) {}
        public void sendLocation(android.location.Location l) {}
        public void showAlert(Bundleable b) {}
        public void dismissAlert(int id) {}
        public Bundleable openMicrophone(Bundleable b) { return null; }
        public void setSurfaceCallback(ISurfaceCallback cb) {
            main.post(() -> {
                if (closed) return;
                detachSurface();
                renderer = cb;
                attachSurface();
            });
        }
    };

    private final ICarHost host = new ICarHost.Stub() {
        public int getInterfaceVersion() { return 1; }
        public void startCarApp(Intent i) {}
        public IBinder getHost(String type) {
            return "app".equals(type) ? appHost.asBinder() : null;
        }
        public void finish() { main.post(() -> fail("session ended")); }
    };

    private void connect() {
        if (closed || bound || !shown) return;
        attempt(() -> {
            Intent intent = new Intent(CarAppService.SERVICE_INTERFACE).setPackage(pkg);
            android.content.pm.ResolveInfo r = app.getPackageManager().resolveService(intent, 0);
            if (r == null || r.serviceInfo == null || !r.serviceInfo.exported ||
                    !pkg.equals(r.serviceInfo.packageName)) {
                fail("service unavailable");
                return;
            }
            intent.setClassName(pkg, r.serviceInfo.name);
            SessionInfoIntentEncoder.encode(new SessionInfo(SessionInfo.DISPLAY_TYPE_MAIN,
                    "splitx-" + java.util.UUID.randomUUID()), intent);
            bound = app.bindService(intent, this, Context.BIND_AUTO_CREATE);
            if (!bound) fail("bind refused");
            else main.postDelayed(timeout, 20000);
        });
    }

    public void onServiceConnected(ComponentName name, IBinder binder) {
        if (closed || connected) return;
        connected = true;
        client = ICarApp.Stub.asInterface(binder);
        phase = "handshake";
        attempt(() -> client.onHandshakeCompleted(Bundleable.create(new HandshakeInfo(app.getPackageName(), 5)),
                done(phase, this::createSession)));
    }
    public void onServiceDisconnected(ComponentName n) { fail("disconnected"); }
    public void onNullBinding(ComponentName n) { fail("null binding"); }
    public void onBindingDied(ComponentName n) { fail("binding died"); }

    private int dpi() {
        return Math.max(96, Math.min(getResources().getDisplayMetrics().densityDpi,
                Math.min(getWidth(), getHeight()) * 160 / 320));
    }

    private void createSession() throws Exception {
        phase = "create";
        Configuration cfg = new Configuration(getResources().getConfiguration());
        cfg.densityDpi = dpi();
        cfg.screenWidthDp = Math.max(1, getWidth() * 160 / cfg.densityDpi);
        cfg.screenHeightDp = Math.max(1, getHeight() * 160 / cfg.densityDpi);
        cfg.smallestScreenWidthDp = Math.min(cfg.screenWidthDp, cfg.screenHeightDp);
        cfg.orientation = getWidth() > getHeight() ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
        cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_TYPE_MASK) | Configuration.UI_MODE_TYPE_CAR;
        client.onAppCreate(host, new Intent(Intent.ACTION_MAIN), cfg, done(phase, () -> {
            phase = "start";
            client.onAppStart(done(phase, () -> {
                started = true;
                phase = "surface";
                sync();
            }));
        }));
    }

    void setShown(boolean value) {
        if (closed || shown == value) return;
        shown = value;
        sync();
    }

    private void sync() {
        if (closed) return;
        if (!shown) {
            main.removeCallbacks(timeout);
            detachSurface();
            firstFrame = false;
            if (resumed) attempt(() -> client.onAppPause(done("pause", null)));
            resumed = false;
            return;
        }
        if (output != null && !bound) connect();
        if (!firstFrame && bound) {
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, 20000);
        }
        if (started && !resumed) {
            resumed = true;
            attempt(() -> client.onAppResume(done("resume", this::attachSurface)));
        } else attachSurface();
    }

    private void attachSurface() {
        if (closed || !shown || !resumed || renderer == null || output == null ||
                !output.isValid() || getWidth() < 2 || getHeight() < 2 || attached != null) return;
        attempt(() -> {
            int w = getWidth(), h = getHeight();
            attached = Bundleable.create(new SurfaceContainer(output, w, h, dpi()));
            renderer.onSurfaceAvailable(attached, done("available", null));
            renderer.onVisibleAreaChanged(new Rect(0, 0, w, h), done("visible", null));
            renderer.onStableAreaChanged(new Rect(0, 0, w, h), done("stable", null));
            L.i("CarSurface " + pkg + ": supplied " + w + "x" + h);
        });
    }

    private void detachSurface() {
        if (attached != null && renderer != null) {
            try { renderer.onSurfaceDestroyed(attached, done("detach", null)); }
            catch (Exception ignored) {}
        }
        attached = null;
    }

    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        if (closed) return;
        firstFrame = false;
        output = new Surface(st);
        sync();
    }
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        main.removeCallbacks(resize);
        detachSurface();
        main.postDelayed(resize, 300);
    }
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        main.removeCallbacks(resize);
        detachSurface();
        if (output != null) output.release();
        output = null;
        return true;
    }
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (!closed && !firstFrame && attached != null) {
            firstFrame = true;
            main.removeCallbacks(timeout);
            L.i("CarSurface " + pkg + ": first frame");
        }
    }
    void close() {
        if (closed) return;
        closed = true;
        main.removeCallbacksAndMessages(null);
        detachSurface();
        try {
            if (resumed) client.onAppPause(done("pause", null));
            if (started) client.onAppStop(done("stop", null));
        } catch (Exception ignored) {}
        if (bound) try { app.unbindService(this); } catch (Exception ignored) {}
        if (output != null) output.release();
        output = null;
        renderer = null;
        client = null;
    }
}
