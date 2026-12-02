package com.splitscreenx.auto;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;

import java.util.Locale;

/**
 * Bilingual strings (English default in res/values, Bahasa Melayu in res/values-ms).
 * "Auto" follows the phone / per-app language (Android 13+ app language setting). A forced
 * language is applied through a configuration context, so it also works inside the Android
 * Auto car context without recreating anything.
 */
public final class Tr {
    private static volatile Resources cached;
    private static volatile String cachedLang;

    private Tr() {
    }

    public static Resources res(Context c) {
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        String lang = new Prefs(app).language();
        if (Prefs.LANG_AUTO.equals(lang)) return app.getResources();
        Resources r = cached;
        if (r != null && lang.equals(cachedLang)) return r;
        Configuration conf = new Configuration(app.getResources().getConfiguration());
        conf.setLocale(new Locale(lang));
        r = app.createConfigurationContext(conf).getResources();
        cached = r;
        cachedLang = lang;
        return r;
    }

    public static String s(Context c, int id) {
        return res(c).getString(id);
    }

    public static String s(Context c, int id, Object... args) {
        return res(c).getString(id, args);
    }

    /** For Activity.attachBaseContext: makes framework UI (dialog buttons etc.) follow the language too. */
    public static Context wrap(Context base) {
        String lang = new Prefs(base).language();
        if (Prefs.LANG_AUTO.equals(lang)) return base;
        Configuration conf = new Configuration(base.getResources().getConfiguration());
        conf.setLocale(new Locale(lang));
        return base.createConfigurationContext(conf);
    }

    static void invalidate() {
        cached = null;
        cachedLang = null;
    }
}
