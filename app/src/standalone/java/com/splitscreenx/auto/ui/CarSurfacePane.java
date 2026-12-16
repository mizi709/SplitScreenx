package com.splitscreenx.auto.ui;

import android.content.*;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.os.*;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.car.app.navigation.model.Trip;
import androidx.car.app.model.Distance;
import androidx.car.app.*;
import androidx.car.app.navigation.INavigationHost;
import androidx.car.app.versioning.CarAppApiLevels;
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
    private ComponentName service;
    private IAppManager manager;
    private boolean templatePending, templateDirty;
    private final Runnable refresh = this::requestTemplate;
    private ISurfaceCallback renderer;
    private Surface output;
    private Bundleable attached;
    private boolean closed, bound, started, resumed, shown = true, connected, firstFrame;
    private String phase = "bind";
    private boolean navigating;
    private TextView turn, arrival;
    private TextView badge(Context c,int gravity,int color) {
        TextView label=Ui.text(c,"",14,0xffffffff);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        int pad=Ui.dp(c,7);
        label.setPadding(pad,pad,pad,pad);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(pad*2);
        bg.setColor(color);
        label.setBackground(bg);
        label.setVisibility(GONE);
        LayoutParams lp=new LayoutParams(-2,-2,gravity);
        lp.setMargins(pad,pad,pad,pad);
        addView(label,lp);
        return label;
    }
    private static String distance(Distance d) {
        if(d==null) return "";
        String unit;
        switch(d.getDisplayUnit()){
            case Distance.UNIT_METERS: unit="m"; break;
            case Distance.UNIT_KILOMETERS:
            case Distance.UNIT_KILOMETERS_P1: unit="km"; break;
            case Distance.UNIT_MILES:
            case Distance.UNIT_MILES_P1: unit="mi"; break;
            case Distance.UNIT_FEET: unit="ft"; break;
            case Distance.UNIT_YARDS: unit="yd"; break;
            default: return "";
        }
        double v=d.getDisplayDistance();
        return (v==(long)v?Long.toString((long)v):Double.toString(v))+" "+unit;
    }
    private void showTrip(Bundleable bundle) {
        if(closed || turn==null) return;
        turn.setVisibility(GONE);
        arrival.setVisibility(GONE);
        if(bundle==null) return;
        try {
            Trip trip=(Trip)bundle.get();
            if(!trip.getSteps().isEmpty() && !trip.getStepTravelEstimates().isEmpty()){
                Object cue=trip.getSteps().get(0).getCue();
                String d=distance(trip.getStepTravelEstimates().get(0).getRemainingDistance());
                String text=(d+"  "+(cue==null?"":cue.toString())).trim();
                turn.setText(text);
                if(!text.isEmpty()) turn.setVisibility(VISIBLE);
            }
            int last=trip.getDestinationTravelEstimates().size()-1;
            if(last>=0){
                androidx.car.app.navigation.model.TravelEstimate eta=trip.getDestinationTravelEstimates().get(last);
                long seconds=eta.getRemainingTimeSeconds();
                String text=((seconds<0?"":((seconds+59)/60)+" min   ")+distance(eta.getRemainingDistance())).trim();
                arrival.setText(text);
                if(!text.isEmpty()) arrival.setVisibility(VISIBLE);
            }
        } catch(Exception e){ L.w("Vela trip data unavailable"); }
    }
    String status() {
        if (closed) return "offline";
        if (!shown) return "paused";
        if (navigating && firstFrame) return "navigating";
        return firstFrame ? "connected" : phase;
    }
    private void navState(boolean value) {
        main.post(() -> {
            if (closed) return;
            navigating = value;
            if(!value) showTrip(null);
            L.i("CarSurface " + pkg + (value ? ": navigation started" : ": navigation ended"));
            SplitLayout.changed();
        });
    }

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
        if(SplitLayout.VELA.equals(pkg)){
            turn=badge(c,Gravity.TOP|Gravity.START,0xf009704b);
            arrival=badge(c,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0xef132432);
        }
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
                main.post(() -> {
                    if (!closed) fail(stage + " " + failureKind(error));
                });
            }
            public void onSuccess(Bundleable response) {
                if (next != null) main.post(() -> attempt(next));
            }
        };
    }

    // Do not record remote exception text, trip data, searches, or coordinates.
    private static String failureKind(Bundleable error) {
        try {
            Object value = error == null ? null : error.get();
            if (value instanceof FailureResponse) {
                FailureResponse failure = (FailureResponse) value;
                if (failure.getErrorType() == FailureResponse.SECURITY_EXCEPTION) return "security rejected";
                return "error " + failure.getErrorType();
            }
        } catch (Exception ignored) {}
        return "rejected (unknown)";
    }

    private final INavigationHost navigation = new INavigationHost.Stub() {
        public int getInterfaceVersion() { return 1; }
        public void navigationStarted() { navState(true); }
        public void navigationEnded() { navState(false); }
        public void updateTrip(Bundleable trip) { if(SplitLayout.VELA.equals(pkg)) main.post(()->showTrip(trip)); }
        public void setVoiceAssistantCapabilities(Bundleable capabilities) {}
    };

    private void loadManager() throws Exception {
        client.getManager(CarContext.APP_SERVICE, new IOnDoneCallback.Stub() {
            public int getInterfaceVersion() { return 1; }
            public void onFailure(Bundleable error) { L.w("CarSurface " + pkg + ": app manager unavailable"); }
            public void onSuccess(Bundleable response) {
                main.post(() -> {
                    if (closed) return;
                    try {
                        manager = (IAppManager) response.get();
                        requestTemplate();
                    } catch (Exception e) { L.w("CarSurface " + pkg + ": unsupported app manager"); }
                });
            }
        });
    }

    // Request the template to allow clients to initialise their map. Only the Surface is rendered.
    private void requestTemplate() {
        if (closed || manager == null || !resumed) return;
        if (templatePending) { templateDirty = true; return; }
        templatePending = true;
        templateDirty = false;
        try {
            manager.getTemplate(new IOnDoneCallback.Stub() {
                public int getInterfaceVersion() { return 1; }
                public void onSuccess(Bundleable ignored) { main.post(() -> completeTemplate()); }
                public void onFailure(Bundleable ignored) {
                    L.w("CarSurface " + pkg + ": template unavailable");
                    main.post(() -> completeTemplate());
                }
            });
        } catch (Exception e) { templatePending = false; }
    }

    private void completeTemplate() {
        templatePending = false;
        if (templateDirty && !closed) main.postDelayed(refresh, 100);
    }

    void back() {
        if (!closed && resumed && manager != null) {
            try { manager.onBackPressed(optional("back")); }
            catch (Exception e) { L.w("CarSurface back unavailable"); }
        }
    }

    private IOnDoneCallback optional(String operation) {
        return new IOnDoneCallback.Stub() {
            public int getInterfaceVersion() { return 1; }
            public void onSuccess(Bundleable response) {
                L.i("CarSurface " + pkg + ": " + operation + " delivered");
            }
            public void onFailure(Bundleable error) {
                main.post(() -> {
                    if (closed) return;
                    L.w("CarSurface " + pkg + ": " + operation + " " + failureKind(error));
                    android.widget.Toast.makeText(app, com.splitscreenx.auto.R.string.nav_unavailable,
                            android.widget.Toast.LENGTH_LONG).show();
                });
            }
        };
    }

    boolean navigate(String geo) {
        if (closed || !shown || attached == null || !resumed || !firstFrame || !"com.waze".equals(pkg)) return false;
        try {
            Intent destination = new Intent(CarContext.ACTION_NAVIGATE, android.net.Uri.parse(geo))
                    .setComponent(service);
            client.onNewIntent(destination, optional("destination"));
            return true;
        } catch (Exception e) { return false; }
    }

    private final IAppHost appHost = new IAppHost.Stub() {
        public int getInterfaceVersion() { return 1; }
        public void invalidate() {
            if (!main.hasCallbacks(refresh)) main.postDelayed(refresh, 80);
        }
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
            if (CarContext.NAVIGATION_SERVICE.equals(type) && (SplitLayout.MAP.equals(pkg) || SplitLayout.VELA.equals(pkg))) return navigation.asBinder();
            return CarContext.APP_SERVICE.equals(type) ? appHost.asBinder() : null;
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
        service = name;
        phase = "app info";
        attempt(() -> client.getAppInfo(new IOnDoneCallback.Stub() {
            public int getInterfaceVersion() { return 1; }
            public void onFailure(Bundleable error) {
                main.post(() -> { if (!closed) fail("app info " + failureKind(error)); });
            }
            public void onSuccess(Bundleable response) {
                main.post(() -> attempt(() -> {
                    AppInfo info = (AppInfo) response.get();
                    int min = info.getMinCarAppApiLevel(), max = info.getLatestCarAppApiLevel();
                    int local = CarAppApiLevels.getLatest();
                    int api = SessionApi.choose(min, max, local);
                    L.i("CarSurface " + pkg + ": client API " + min + "-" + max + ", host max " + local + ", chosen " + api);
                    if (api < 1) { fail("incompatible Car API"); return; }
                    phase = "handshake";
                    client.onHandshakeCompleted(Bundleable.create(new HandshakeInfo(app.getPackageName(), api)),
                            done(phase, () -> {
                                L.i("CarSurface " + pkg + ": handshake accepted");
                                createSession();
                            }));
                }));
            }
        }));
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
        client.onAppCreate(host, new Intent(Intent.ACTION_MAIN).setComponent(service), cfg, done(phase, () -> {
            phase = "start";
            client.onAppStart(done(phase, () -> {
                started = true;
                phase = "surface";
                sync();
                if (!closed) {
                    try { loadManager(); } catch (Exception e) { L.w(pkg + " app manager unavailable"); }
                }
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
        firstFrame = false;
        main.removeCallbacks(timeout);
        if (shown && !closed) main.postDelayed(timeout, 20000);
        main.postDelayed(resize, 200);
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
            SplitLayout.changed();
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
        manager = null;
    }
}
