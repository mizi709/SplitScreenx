package com.splitscreenx.auto.ui;

/** One retry budget per pane and foreground session. No retry for policy or permission failures. */
final class SessionPolicy {
    private int attempts;
    int nextDelay(String reason) {
        if (attempts >= 2 || !("disconnected".equals(reason) || "binding died".equals(reason)
                || "surface timeout".equals(reason) || "create timeout".equals(reason))) return 0;
        return attempts++ == 0 ? 1500 : 4000;
    }
    void reset() { attempts=0; }
    static boolean mayStart(boolean foreground, boolean released, int heat, boolean locked) {
        return foreground && !released && heat < (locked ? 2 : 3);
    }
    static boolean allowed(String scheme, String host) {
        return "https".equalsIgnoreCase(scheme) && ("youtube.com".equalsIgnoreCase(host)
                || "m.youtube.com".equalsIgnoreCase(host) || "www.youtube.com".equalsIgnoreCase(host)
                || "consent.youtube.com".equalsIgnoreCase(host));
    }
}
