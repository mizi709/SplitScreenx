package com.splitscreenx.auto.bridge;

/** Shizuku retry timing and version facts. Pure Java: covered by unit tests. */
public final class ShizukuInfo {
    private ShizukuInfo() {
    }

    /** Wait before retry number {@code errors} (0 = first): 1.5 s doubling up to 30 s. */
    static long retryDelay(int errors) {
        return Math.min(30_000L, 1500L << Math.max(0, Math.min(errors, 5)));
    }

    /**
     * Shizuku 13.6+ can start itself without root on Android 13+ once the phone joins a trusted
     * Wi-Fi network (release notes of v13.6.0).
     */
    public static boolean canAutoStart(String shizukuVersion, int sdk) {
        if (shizukuVersion == null || sdk < 33) return false;
        String[] p = shizukuVersion.trim().split("[^0-9]+");
        if (p.length == 0) return false;
        try {
            int major = Integer.parseInt(p[0]);
            int minor = p.length > 1 ? Integer.parseInt(p[1]) : 0;
            return major > 13 || (major == 13 && minor >= 6);
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
