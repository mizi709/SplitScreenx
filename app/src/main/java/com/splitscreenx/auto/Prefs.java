package com.splitscreenx.auto;

import android.content.Context;
import android.content.SharedPreferences;

/** Persisted settings. Slot 0 = small pane (navigation), slot 1 = large pane (media). */
public final class Prefs {
    public static final int SLOT_NAV = 0;
    public static final int SLOT_MEDIA = 1;

    public static final float DEFAULT_NAV_FRACTION = 0.34f;
    public static final float MIN_FRACTION = 0.18f;
    public static final float MAX_FRACTION = 0.82f;

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("splitx", Context.MODE_PRIVATE);
    }

    public String component(int slot) {
        String v = sp.getString("comp_" + slot, null);
        if (v == null) {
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

    /** Navigation pane on the left (true, like the reference screenshot) or right. */
    public boolean navOnLeft() {
        return sp.getBoolean("nav_left", true);
    }

    public void setNavOnLeft(boolean v) {
        sp.edit().putBoolean("nav_left", v).apply();
    }

    /** Fraction of the usable width given to the navigation pane. */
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

    /** Render resolution multiplier (1.0 = native pixels of the car screen). */
    public float resolution() {
        return sp.getFloat("resolution", 1.0f);
    }

    public void setResolution(float v) {
        sp.edit().putFloat("resolution", Math.max(0.5f, Math.min(1.5f, v))).apply();
    }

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
     * Turn the phone's car mode off while the split screen runs, so apps in the panes (Waze,
     * YT Auto, …) show their normal phone UI (map / video) instead of an Android Auto companion UI.
     */
    public boolean hideCarMode() {
        return sp.getBoolean("hide_car_mode", true);
    }

    public void setHideCarMode(boolean v) {
        sp.edit().putBoolean("hide_car_mode", v).apply();
    }

    public long lastCarModeDisable() {
        return sp.getLong("car_mode_disabled_at", 0);
    }

    public void markCarModeDisabled() {
        sp.edit().putLong("car_mode_disabled_at", System.currentTimeMillis()).apply();
    }

    public static final int PERF_ECO = 0;      // 30 Hz, 75% resolution: coolest
    public static final int PERF_BALANCED = 1; // 30 Hz, full resolution (Android Auto streams ~30 fps)
    public static final int PERF_MAX = 2;      // display default rate (usually 60 Hz)

    public int perfMode() {
        return sp.getInt("perf_mode", PERF_BALANCED);
    }

    public void setPerfMode(int m) {
        sp.edit().putInt("perf_mode", Math.max(PERF_ECO, Math.min(PERF_MAX, m))).apply();
    }

    /** Effective render scale = resolution slider x performance preset. */
    public float effectiveResolution() {
        return resolution() * (perfMode() == PERF_ECO ? 0.75f : 1f);
    }

    /** One-time acknowledgement that the user takes responsibility for use in the vehicle. */
    public boolean disclaimerAccepted() {
        return sp.getBoolean("disclaimer_v1", false);
    }

    public void setDisclaimerAccepted() {
        sp.edit().putBoolean("disclaimer_v1", true).apply();
    }

    public static float clamp(float f) {
        if (Float.isNaN(f)) return DEFAULT_NAV_FRACTION;
        return Math.max(MIN_FRACTION, Math.min(MAX_FRACTION, f));
    }
}
