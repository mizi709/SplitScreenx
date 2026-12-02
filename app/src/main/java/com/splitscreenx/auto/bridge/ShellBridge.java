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
    private static final long IDLE_STOP_MS = 30_000;
    /** No screen needs the bridge any more: stop its process so nothing keeps running in the background. */
    private final Runnable idleStop = this::stopIfIdle;

    /** If Shizuku never answers a bind (seen after Shizuku restarts), unbind and try again. */
    private final Runnable bindWatchdog = this::onBindTimeout;

    private void onBindTimeout() {
        if (binding && service == null) {
            L.w("Shizuku user service did not connect in time, retrying (attempt " + bindAttempts + ")");
            try {
                Shizuku.unbindUserService(args, connection, bindAttempts >= 2);
            } catch (Throwable ignored) {
            }
            binding = false;
            evaluate();
        }
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            binding = false;
            main.removeCallbacks(bindWatchdog);
            if (binder == null || !binder.pingBinder()) {
                L.w("Shizuku user service returned a dead binder");
                evaluate();
                return;
            }
            ISplitService s = ISplitService.Stub.asInterface(binder);
            try {
                binder.linkToDeath(() -> main.post(() -> {
                    L.w("Bridge process died");
                    service = null;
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
            L.w("Bridge disconnected");
            service = null;
            binding = false;
            evaluate();
        }
    };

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
        main.removeCallbacks(bindWatchdog);
        try {
            if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, true);
        } catch (Throwable t) {
            L.w("unbindUserService: " + t);
        }
        service = null;
        binding = false;
        evaluate();
    }

    public void evaluate() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::evaluate);
            return;
        }
        if (!Shizuku.pingBinder()) {
            service = null;
            binding = false;
            setState(State.NO_SHIZUKU);
            return;
        }
        if (Shizuku.isPreV11() || Shizuku.getVersion() < 11) {
            setState(State.OLD_SHIZUKU);
            return;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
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
            binding = true;
            bindAttempts++;
            main.removeCallbacks(bindWatchdog);
            main.postDelayed(bindWatchdog, 12_000);
            try {
                L.i("Binding Shizuku user service (Shizuku v" + Shizuku.getVersion() + ", uid " + Shizuku.getUid() + ")");
                Shizuku.bindUserService(args, connection);
            } catch (Throwable t) {
                binding = false;
                main.removeCallbacks(bindWatchdog);
                L.e("bindUserService failed", t);
                main.postDelayed(this::evaluate, 3000);
            }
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
        try {
            if (Shizuku.pingBinder()) Shizuku.unbindUserService(args, connection, true);
        } catch (Throwable t) {
            L.w("unbindUserService: " + t);
        }
        service = null;
        binding = false;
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
        boolean changed = s != state;
        state = s;
        if (changed) L.i("Bridge state: " + s);
        for (Listener l : listeners) l.onBridgeStateChanged(s);
    }

    public static String describe(State s) {
        switch (s) {
            case NO_SHIZUKU:
                return "Shizuku tidak berjalan. Buka app Shizuku di telefon dan tekan Start.";
            case OLD_SHIZUKU:
                return "Versi Shizuku terlalu lama. Kemas kini Shizuku (v13+).";
            case NEED_PERMISSION:
                return "Perlu kebenaran Shizuku. Buka SplitScreenX di telefon dan tekan \"Beri kebenaran\".";
            case IDLE:
                return "Sedia (bridge tidur, dihidupkan automatik bila digunakan).";
            case CONNECTING:
                return "Menyambung ke Shizuku…";
            case READY:
            default:
                return "Sedia";
        }
    }
}
