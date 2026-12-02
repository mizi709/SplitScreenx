package com.splitscreenx.auto;

import android.content.Context;
import android.os.PowerManager;

/** Phone thermal status (Android 10+), used to fall back to the cool preset automatically. */
public final class Thermal {
    private static boolean listening;

    private Thermal() {
    }

    public static int status(Context c) {
        try {
            PowerManager pm = (PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE);
            return pm != null ? pm.getCurrentThermalStatus() : PowerManager.THERMAL_STATUS_NONE;
        } catch (Throwable t) {
            return PowerManager.THERMAL_STATUS_NONE;
        }
    }

    /** MODERATE or worse: the phone is already throttling or about to. */
    public static boolean isHot(Context c) {
        return status(c) >= PowerManager.THERMAL_STATUS_MODERATE;
    }

    public static int labelRes(int status) {
        if (status >= PowerManager.THERMAL_STATUS_SEVERE) return R.string.thermal_severe;
        if (status >= PowerManager.THERMAL_STATUS_MODERATE) return R.string.thermal_moderate;
        if (status >= PowerManager.THERMAL_STATUS_LIGHT) return R.string.thermal_light;
        return R.string.thermal_normal;
    }

    /** Logs thermal changes so heat reports can be correlated with sessions. */
    public static synchronized void startLogging(Context c) {
        if (listening) return;
        try {
            PowerManager pm = (PowerManager) c.getApplicationContext().getSystemService(Context.POWER_SERVICE);
            if (pm == null) return;
            pm.addThermalStatusListener(s -> L.i("Thermal status: " + s));
            listening = true;
        } catch (Throwable t) {
            L.w("Thermal listener unavailable: " + t);
        }
    }
}
