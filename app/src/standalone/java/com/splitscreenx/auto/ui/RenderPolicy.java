package com.splitscreenx.auto.ui;

/** Android thermal levels: moderate=2, severe=3. Avoid repeated video rebuilds. */
final class RenderPolicy {
    private boolean reduced;
    private boolean stopped;
    private float pinned;
    void beginVideo(boolean eco) { pinned=scale(eco); }
    void endVideo() { pinned=0; }
    void update(int status) {
        if (status >= 2) reduced = true;
        if (status >= 3) stopped = true;
    }
    boolean restart(int status) {
        if (status >= 2) return false;
        stopped = false;
        return true;
    }
    boolean stopped() { return stopped; }
    float scale(boolean eco) { return pinned>0 ? pinned : reduced || eco ? .75f : 1f; }
    static float clamp(float ratio) { return Math.min(.72f, Math.max(.28f, ratio)); }
}
