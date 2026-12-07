package com.splitscreenx.auto.bridge;

import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;

import com.splitscreenx.auto.BuildConfig;
import com.splitscreenx.auto.L;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

/**
 * App-side connection to {@link SplitUserService} through Shizuku.
 * All state changes are delivered on the main thread.
 */
public final class ShellBridge {

    public enum State {NO_SHIZUKU, OLD_SHIZUKU, NEED_PERMISSION, IDLE, CONNECTING, READY}

    public interface Listener {
        void onBridgeStateChanged(State state);
    }

    public static final int PERMISSION_REQUEST_CODE = 7301;

    private static ShellBridge instance;

    /** Single worker for blocking binder calls (create/launch/resize); keeps their order. */
    public static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "splitx-io");
        t.setDaemon(true);
        return t;
    });

    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    /** Identifies this app process to the service; the service releases our displays if we die. */
    private final IBinder clientToken = new Binder();
    private final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(
            new ComponentName(BuildConfig.APPLICATION_ID, SplitUserService.class.getName()))
            .daemon(false)
            .processNameSuffix("bridge")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE * 100 + ISplitService.PROTOCOL_VERSION);

    private volatile ISplitService service;
    private volatile State state = State.NO_SHIZUKU;
    private boolean binding;
    private boolean started;
    private String serviceInfo = "";
    private int bindAttempts;
    /** Screens currently needing the bridge (car session, preview, settings screen). */
    private int users;
    /** Shizuku calls that threw in a row ("Not an attached client"): retry with backoff. */
    private int shizukuErrors;
    private static final long IDLE_STOP_MS = 120_000;
    private static final long BIND_TIMEOUT_MS = 8_000;
    /** After an unbind, Shizuku needs a moment to tear the old process down before a new bind. */
    private static final long REBIND_COOLDOWN_MS = 1_500;
    private long noBindBefore;
    /** No screen needs the bridge any more: stop its process so nothing keeps running in the background. */
    private final Runnable idleStop = this::stopIfIdle;
    private final Runnable retry = this::evaluate;

    /** If Shizuku never answers a bind (seen after Shizuku restarts), unbind and try again. */
    private final Runnable bindWatchdog = this::onBindTimeout;

    /**
     * A fresh connection object per bind. Callbacks from an older connection (a bridge process
     * that is being torn down) are ignored; mixing them up left the bridge stuck in v1.3/1.4.0.
     */
    private Connection current;

    private void onBindTimeout() {
        if (binding && service == null) {
            L.w("Shizuku user service did not connect in time, retrying (attempt " + bindAttempts + ")");
            dropConnection(bindAttempts >= 2);
            evaluate();
        }
    }

    private void dropConnection(boolean removeService) {
        Connection c = current;
        current = null;
        binding = false;
        service = null;
        main.removeCallbacks(bindWatchdog);
        if (c != null) {
            try {
                if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, c, removeService);
            } catch (Throwable t) {
                L.w("unbindUserService: " + t);
            }
        }
        noBindBefore = android.os.SystemClock.uptimeMillis() + REBIND_COOLDOWN_MS;
    }

    private final class Connection implements ServiceConnection {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (this != current) return; // stale
            binding = false;
            main.removeCallbacks(bindWatchdog);
            if (binder == null || !binder.pingBinder()) {
                L.w("Shizuku user service returned a dead binder");
                dropConnection(false);
                main.postDelayed(retry, REBIND_COOLDOWN_MS);
                return;
            }
            ISplitService s = ISplitService.Stub.asInterface(binder);
            final Connection self = this;
            try {
                binder.linkToDeath(() -> main.post(() -> {
                    if (self != current) return;
                    L.w("Bridge process died");
                    dropConnection(false);
                    evaluate();
                }), 0);
                serviceInfo = s.info();
            } catch (RemoteException e) {
                L.e("Bridge link failed", e);
            }
            service = s;
            bindAttempts = 0;
            L.i("Bridge connected: " + serviceInfo);
            setState(State.READY);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            if (this != current) return; // stale
            L.w("Bridge disconnected");
            dropConnection(false);
            evaluate();
        }
    }

    public static synchronized ShellBridge get() {
        if (instance == null) instance = new ShellBridge();
        return instance;
    }

    private ShellBridge() {
    }

    /** Idempotent. Must be called on the main thread. */
    public void start() {
        if (started) {
            evaluate();
            return;
        }
        started = true;
        Shizuku.addBinderReceivedListenerSticky(this::evaluate, main);
        Shizuku.addBinderDeadListener(() -> {
            L.w("Shizuku binder died");
            current = null;
            service = null;
            binding = false;
            evaluate();
        }, main);
        Shizuku.addRequestPermissionResultListener((requestCode, grantResult) -> {
            L.i("Shizuku permission result: " + (grantResult == PackageManager.PERMISSION_GRANTED));
            evaluate();
        }, main);
        evaluate();
    }

    /** A screen starts needing the bridge (binds it if necessary). Main thread. */
    public void acquire() {
        users++;
        main.removeCallbacks(idleStop);
        evaluate();
    }

    /** Counterpart of {@link #acquire()}; the bridge process stops 30 s after the last user leaves. */
    public void release() {
        if (users > 0) users--;
        if (users == 0) {
            main.removeCallbacks(idleStop);
            main.postDelayed(idleStop, IDLE_STOP_MS);
        }
    }

    private void stopIfIdle() {
        if (users > 0) return;
        if (service == null && !binding) return;
        L.i("Bridge idle: stopping Shizuku user service");
        dropConnection(true);
        evaluate();
    }

    public void evaluate() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::evaluate);
            return;
        }
        int ver, perm;
        boolean pre11;
        try {
            if (!Shizuku.pingBinder()) {
                service = null;
                binding = false;
                setState(State.NO_SHIZUKU);
                return;
            }
            // getVersion() can briefly report <= 0 right after the binder arrives: not "old Shizuku"
            ver = Shizuku.getVersion();
            pre11 = Shizuku.isPreV11();
            perm = Shizuku.checkSelfPermission();
        } catch (Throwable t) {
            // e.g. IllegalStateException "Not an attached client" right after the Shizuku server
            // (re)started: field logs showed it crashing App.onCreate here. Retry with backoff instead.
            long wait = Math.min(30_000L, 1500L << Math.min(shizukuErrors, 5));
            if (shizukuErrors++ < 3) L.w("Shizuku not ready yet, retry in " + wait + " ms: " + t);
            setState(State.NO_SHIZUKU);
            main.removeCallbacks(retry);
            main.postDelayed(retry, wait);
            return;
        }
        shizukuErrors = 0;
        if (pre11 || (ver > 0 && ver < 11)) {
            setState(State.OLD_SHIZUKU);
            return;
        }
        if (perm != PackageManager.PERMISSION_GRANTED) {
            setState(State.NEED_PERMISSION);
            return;
        }
        if (service != null && service.asBinder().pingBinder()) {
            setState(State.READY);
            return;
        }
        service = null;
        if (users == 0) {
            setState(State.IDLE);
            return;
        }
        setState(State.CONNECTING);
        if (!binding) {
            long wait = noBindBefore - android.os.SystemClock.uptimeMillis();
            if (wait > 0) {
                // old bridge process still shutting down
                main.removeCallbacks(retry);
                main.postDelayed(retry, wait);
                return;
            }
            binding = true;
            bindAttempts++;
            Connection c = new Connection();
            current = c;
            main.removeCallbacks(bindWatchdog);
            main.postDelayed(bindWatchdog, BIND_TIMEOUT_MS);
            try {
                L.i("Binding Shizuku user service (Shizuku v" + Shizuku.getVersion() + ", uid " + Shizuku.getUid() + ")");
                Shizuku.bindUserService(args, c);
            } catch (Throwable t) {
                current = null;
                binding = false;
                main.removeCallbacks(bindWatchdog);
                L.e("bindUserService failed", t);
                main.removeCallbacks(retry);
                main.postDelayed(retry, 3000);
            }
        }
    }

    /**
     * Runs {@code cb} on {@link #IO} with the service once the bridge is ready, binding it if it
     * is sleeping; {@code cb} gets null if Shizuku is unavailable or binding takes longer than
     * {@code timeoutMs}. Main thread.
     */
    public void withService(long timeoutMs, java.util.function.Consumer<ISplitService> cb) {
        start();
        acquire();
        new Waiter(timeoutMs, cb).begin();
    }

    private final class Waiter implements Listener, Runnable {
        private final long timeoutMs;
        private final java.util.function.Consumer<ISplitService> cb;
        private boolean done;

        Waiter(long timeoutMs, java.util.function.Consumer<ISplitService> cb) {
            this.timeoutMs = timeoutMs;
            this.cb = cb;
        }

        void begin() {
            if (isFinal(state)) {
                finish();
                return;
            }
            addListener(this);
            main.postDelayed(this, timeoutMs);
        }

        private boolean isFinal(State s) {
            return s == State.READY || s == State.NO_SHIZUKU || s == State.OLD_SHIZUKU || s == State.NEED_PERMISSION;
        }

        @Override
        public void onBridgeStateChanged(State s) {
            if (isFinal(s)) finish();
        }

        @Override
        public void run() {
            finish(); // timeout
        }

        private void finish() {
            if (done) return;
            done = true;
            removeListener(this);
            main.removeCallbacks(this);
            final ISplitService s = state == State.READY ? service : null;
            IO.execute(() -> {
                try {
                    cb.accept(s);
                } catch (Throwable t) {
                    L.e("withService callback", t);
                } finally {
                    main.post(ShellBridge.this::release);
                }
            });
        }
    }

    public void requestPermission() {
        try {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
        } catch (Throwable t) {
            L.e("requestPermission failed", t);
        }
    }

    /** Kills the bridge process (and therefore all virtual displays). */
    public void shutdown() {
        dropConnection(true);
        evaluate();
    }

    public State state() {
        return state;
    }

    public ISplitService service() {
        return service;
    }

    public IBinder clientToken() {
        return clientToken;
    }

    public String serviceInfo() {
        return serviceInfo;
    }

    public void addListener(Listener l) {
        listeners.addIfAbsent(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    private void setState(State s) {
        if (s == state) return; // listeners only care about transitions
        state = s;
        L.i("Bridge state: " + s);
        for (Listener l : listeners) l.onBridgeStateChanged(s);
    }

    public static String describe(android.content.Context c, State s) {
        switch (s) {
            case NO_SHIZUKU:
                return com.splitscreenx.auto.Tr.s(c, com.splitscreenx.auto.R.string.bridge_no_shizuku);
            case OLD_SHIZUKU:
                return com.splitscreenx.auto.Tr.s(c, com.splitscreenx.auto.R.string.bridge_old_shizuku);
            case NEED_PERMISSION:
                return com.splitscreenx.auto.Tr.s(c, com.splitscreenx.auto.R.string.bridge_need_permission);
            case IDLE:
                return com.splitscreenx.auto.Tr.s(c, com.splitscreenx.auto.R.string.bridge_idle);
            case CONNECTING:
                return com.splitscreenx.auto.Tr.s(c, com.splitscreenx.auto.R.string.bridge_connecting);
            case READY:
            default:
                return com.splitscreenx.auto.Tr.s(c, com.splitscreenx.auto.R.string.bridge_ready);
        }
    }
}
