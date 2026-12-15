package com.splitscreenx.auto;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persisted settings. Slot 0 = small pane (navigation), slot 1 = large pane (media).
 * Keys are kept stable across versions so updates never reset the user's setup.
 */
public final class Prefs {
    public static final int SLOT_NAV = 0;
    public static final int SLOT_MEDIA = 1;
    public static final int SLOT_EXTRA = 2;

    public String mapCenter() {
        String value = MapCenter.parse(sp.getString("waze_center", null));
        return value != null ? value : "6.4414,100.1986"; // Kangar, not a GPS fix
    }

    public void setMapCenter(String coords) {
        sp.edit().putString("waze_center", MapCenter.parse(coords)).apply();
    }

    public boolean triple() {
        return sp.getBoolean("third_pane", false);
    }

    public void setTriple(boolean enabled) {
        if (enabled && taken(SLOT_EXTRA, component(SLOT_EXTRA), user(SLOT_EXTRA))) {
            setTarget(SLOT_EXTRA, null, -1);
        }
        sp.edit().putBoolean("third_pane", enabled).apply();
    }

    public int count() { return triple() ? 3 : 2; }

    public boolean taken(int slot, String comp, int profile) {
        if (comp == null || AppList.NATIVE_WEB.equals(comp)) return false;
        int slash = comp.indexOf('/');
        if (slash < 1) return false;
        String prefix = comp.substring(0, slash + 1);
        for (int i = 0; i < count(); i++) {
            if (i == slot || user(i) != profile) continue;
            String other = component(i);
            if (other != null && other.startsWith(prefix)) return true;
        }
        return false;
    }

    public static final float DEFAULT_NAV_FRACTION = 0.34f;
    public static final float MIN_FRACTION = 0.18f;
    public static final float MAX_FRACTION = 0.82f;

    public static final int PERF_ECO = 0;      // 30 Hz, 75% resolution: coolest
    public static final int PERF_BALANCED = 1; // 30 Hz, full resolution (Android Auto streams ~30 fps)
    public static final int PERF_MAX = 2;      // display default rate (usually 60 Hz)

    public static final String LANG_AUTO = "auto";
    public static final String LANG_EN = "en";
    public static final String LANG_MS = "ms";

    private static volatile String languageCache;

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("splitx", Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ apps

    public String component(int slot) {
        String v = sp.getString("comp_" + slot, null);
        if (v == null && slot != SLOT_EXTRA) {
            v = AppList.defaultComponent(App.get(), slot);
            if (v != null) setComponent(slot, v);
        }
        return v;
    }

    public void setComponent(int slot, String flattened) {
        setTarget(slot, flattened, -1);
    }

    /** @param user Android user id of the app (Dual apps / work profile clone), -1 = this user. */
    public void setTarget(int slot, String flattened, int user) {
        sp.edit().putString("comp_" + slot, flattened).putInt("user_" + slot, user).apply();
    }

    public int user(int slot) {
        return sp.getInt("user_" + slot, -1);
    }

    /** Last page / pending link of the browser pane in this slot. */
    public String webUrl(int slot) {
        return sp.getString("web_url_" + slot, com.splitscreenx.auto.ui.WebPane.HOME);
    }

    public void setWebUrl(int slot, String url) {
        if (url == null || url.equals(sp.getString("web_url_" + slot, null))) return;
        sp.edit().putString("web_url_" + slot, url).apply();
    }

    // ------------------------------------------------------------------ layout

    /** Navigation pane first: left in a side-by-side split, top in a stacked (portrait) split. */
    public boolean navOnLeft() {
        return sp.getBoolean("nav_left", true);
    }

    public void setNavOnLeft(boolean v) {
        sp.edit().putBoolean("nav_left", v).apply();
    }

    /** Fraction of the usable length given to the navigation pane. */
    public float navFraction() {
        return clamp(sp.getFloat("nav_fraction", DEFAULT_NAV_FRACTION));
    }

    public void setNavFraction(float f) {
        sp.edit().putFloat("nav_fraction", clamp(f)).apply();
    }

    /** UI density multiplier per pane (1.0 = auto). Bigger = larger text/buttons inside the app. */
    public float density(int slot) {
        return sp.getFloat("density_" + slot, 1.0f);
    }

    public void setDensity(int slot, float v) {
        sp.edit().putFloat("density_" + slot, Math.max(0.5f, Math.min(2.0f, v))).apply();
    }

    // ------------------------------------------------------------------ performance

    /** Render resolution multiplier (1.0 = native pixels of the car screen). */
    public float resolution() {
        return sp.getFloat("resolution", 1.0f);
    }

    public void setResolution(float v) {
        sp.edit().putFloat("resolution", Math.max(0.5f, Math.min(1.5f, v))).apply();
    }

    public int perfMode() {
        return sp.getInt("perf_mode", PERF_BALANCED);
    }

    public void setPerfMode(int m) {
        sp.edit().putInt("perf_mode", Math.max(PERF_ECO, Math.min(PERF_MAX, m))).apply();
    }

    /**
     * Fast rendering: the virtual display draws into a SurfaceView that the system composites
     * directly (no texture copy through our window): less GPU work, heat and latency. Default on
     * for the phone preview; opt-in in the car until confirmed with Android Auto projection.
     */
    public boolean fastRender(boolean car) {
        return sp.getBoolean(car ? "fast_render_car" : "fast_render_preview", !car);
    }

    public void setFastRender(boolean car, boolean v) {
        sp.edit().putBoolean(car ? "fast_render_car" : "fast_render_preview", v).apply();
    }

    /** Switch new sessions to the cool preset automatically while the phone reports thermal stress. */
    public boolean autoEco() {
        return sp.getBoolean("auto_eco", true);
    }

    public void setAutoEco(boolean v) {
        sp.edit().putBoolean("auto_eco", v).apply();
    }

    /** Preset actually used for a new display (user choice, downgraded to ECO when hot). */
    public int effectivePerfMode(Context c) {
        int m = perfMode();
        if (autoEco() && Thermal.isHot(c)) return PERF_ECO;
        return m;
    }

    /** Effective render scale = resolution slider x performance preset. */
    public float effectiveResolution(int perfMode) {
        return resolution() * (perfMode == PERF_ECO ? 0.75f : perfMode == PERF_MAX ? 1.25f : 1f);
    }

    /** Experimental: private virtual displays (not discoverable by other apps). */
    public boolean privateDisplays() {
        return sp.getBoolean("private_displays", false);
    }

    public void setPrivateDisplays(boolean v) {
        sp.edit().putBoolean("private_displays", v).apply();
    }

    /** Small measured-fps label in each pane (diagnostics). */
    public boolean showFps() {
        return sp.getBoolean("show_fps", false);
    }

    public void setShowFps(boolean v) {
        sp.edit().putBoolean("show_fps", v).apply();
    }

    // ------------------------------------------------------------------ behaviour

    public boolean imeOnCar() {
        return sp.getBoolean("ime_car", true);
    }

    public void setImeOnCar(boolean v) {
        sp.edit().putBoolean("ime_car", v).apply();
    }

    public boolean moveExisting() {
        return sp.getBoolean("move_existing", true);
    }

    public void setMoveExisting(boolean v) {
        sp.edit().putBoolean("move_existing", v).apply();
    }

    public boolean autoForce() {
        return sp.getBoolean("auto_force", true);
    }

    public void setAutoForce(boolean v) {
        sp.edit().putBoolean("auto_force", v).apply();
    }

    /** On exit: true = close the apps, false = move them back to the phone screen. */
    public boolean closeOnExit() {
        return sp.getBoolean("close_on_exit", false);
    }

    public void setCloseOnExit(boolean v) {
        sp.edit().putBoolean("close_on_exit", v).apply();
    }

    /**
     * Turn the phone's car mode off before launching pane apps. Advanced option, default off:
     * field logs showed Android Auto does not use car mode on current phones, so this rarely helps.
     */
    public boolean hideCarMode() {
        return sp.getBoolean("hide_car_mode_v2", false);
    }

    public void setHideCarMode(boolean v) {
        sp.edit().putBoolean("hide_car_mode_v2", v).apply();
    }

    public long lastCarModeDisable() {
        return sp.getLong("car_mode_disabled_at", 0);
    }

    public void markCarModeDisabled() {
        sp.edit().putLong("car_mode_disabled_at", System.currentTimeMillis()).apply();
    }

    // ------------------------------------------------------------------ language / first run

    public String language() {
        String l = languageCache;
        if (l == null) {
            l = sp.getString("lang", LANG_AUTO);
            languageCache = l;
        }
        return l;
    }

    public void setLanguage(String lang) {
        languageCache = lang;
        sp.edit().putString("lang", lang).apply();
        Tr.invalidate();
    }

    /** One-time acknowledgement that the user takes responsibility for use in the vehicle. */
    public boolean disclaimerAccepted() {
        return sp.getBoolean("disclaimer_v1", false);
    }

    public void setDisclaimerAccepted() {
        sp.edit().putBoolean("disclaimer_v1", true).apply();
    }

    /** Time a detached install/update was started (0 = none pending). */
    public long pendingInstallAt() {
        return sp.getLong("pending_install_at", 0);
    }

    public void setPendingInstallAt(long t) {
        sp.edit().putLong("pending_install_at", t).apply();
    }

    /** Last car simulation profile chosen (index into CarProfile.ALL). */
    public int simProfile() {
        return sp.getInt("sim_profile", 1);
    }

    public void setSimProfile(int i) {
        sp.edit().putInt("sim_profile", i).apply();
    }

    public boolean flag(String key) {
        return sp.getBoolean(key, false);
    }

    public void setFlag(String key) {
        sp.edit().putBoolean(key, true).apply();
    }

    public static float clamp(float f) {
        if (Float.isNaN(f)) return DEFAULT_NAV_FRACTION;
        return Math.max(MIN_FRACTION, Math.min(MAX_FRACTION, f));
    }
}
