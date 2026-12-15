package com.splitscreenx.auto;

import android.app.Application;
import android.content.Context;

public final class App extends Application {
    private static App instance;
    public static App get() { return instance; }

    public static String lang(Context c, String en, String ms) {
        return "ms".equals(c.getResources().getConfiguration().getLocales().get(0).getLanguage()) ? ms : en;
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        L.init(this);
        L.i("SplitScreenX Standalone " + BuildConfig.VERSION_NAME + " / API " + android.os.Build.VERSION.SDK_INT);
    }
}
