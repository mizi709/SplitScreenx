package com.splitscreenx.auto;

import android.app.Application;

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
        L.i("SplitScreenX " + BuildConfig.VERSION_NAME + " started");
        ShellBridge.get().start();
    }
}
