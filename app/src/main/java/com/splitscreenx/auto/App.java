package com.splitscreenx.auto;

import android.app.Application;
import android.os.Build;

import com.splitscreenx.auto.bridge.ShellBridge;

public class App extends Application {
    private static App instance;

    public static App get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        L.init(this);
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            L.crash(ex);
            if (previous != null) previous.uncaughtException(thread, ex);
        });
        L.i("SplitScreenX " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") on "
                + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ")");
        Thermal.startLogging(this);
        ShellBridge.get().start();
    }
}
