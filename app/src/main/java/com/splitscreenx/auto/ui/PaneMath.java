package com.splitscreenx.auto.ui;

/** Size, density and split arithmetic of the panes. Pure Java: covered by unit tests. */
public final class PaneMath {
    /**
     * Android's compatibility definition requires handheld screens to be at least 320dp wide
     * (smallest width). Narrower panes made apps such as Waze switch to odd layouts: field log
     * had the map pane at 377 px @ 235 dpi = 257 dp.
     */
    static final int MIN_SW_DP = 320;
    private static final float[] SNAPS = {1f / 3f, 0.5f, 2f / 3f};

    private PaneMath() {
    }

    /**
     * Virtual display size for a pane.
     *
     * @param refPx   stable length the density derives from (0 = pane height)
     * @param res     render scale (resolution setting x performance preset)
     * @param density user's UI size multiplier
     * @param prevDpi density in use, or 0 for a new session
     * @return {width, height, dpi}
     */
    public static int[] display(int viewW, int viewH, int refPx, float res, float density, int prevDpi) {
        int w = Math.max(16, Math.round(viewW * res));
        int h = Math.max(16, Math.round(viewH * res));
        int ref = Math.max(16, Math.round((refPx > 0 ? refPx : viewH) * res));
        int want = Math.max(72, Math.min(640, Math.round(ref / 3f * density)));
        int swCap = Math.max(72, Math.min(w, h) * 160 / MIN_SW_DP);
        int dpi = prevDpi;
        if (prevDpi <= 0 || Math.abs(want - prevDpi) > prevDpi * 0.15f) {
            // new session / rotation / other car screen / lower render scale
            dpi = Math.min(want, swCap);
        } else if (prevDpi > swCap * 1.05f) {
            // pane made narrower than 320dp: lower the density once (only on drag end, never while
            // dragging); widening never raises it again, so the app is not recreated back and forth
            dpi = swCap;
        }
        return new int[]{w, h, dpi};
    }

    /** @return {first, divider, second} lengths along the split axis; they always add up to length. */
    public static int[] split(int length, int divider, boolean navFirst, float navFraction) {
        int usable = Math.max(0, length - divider);
        int first = Math.round(usable * (navFirst ? navFraction : 1f - navFraction));
        return new int[]{first, divider, usable - first};
    }

    /** Pulls a divider position to 1/3, 1/2 or 2/3 when it is within {@code distance}. */
    public static float snap(float fraction, float distance) {
        for (float s : SNAPS) if (Math.abs(fraction - s) < distance) return s;
        return fraction;
    }

    /**
     * Lower the resolution of a running pane? Only once per session: temperature moving around the
     * threshold must not resize (and possibly recreate) the hosted app again and again.
     */
    public static boolean reduceForHeat(boolean hot, boolean autoEco, boolean alreadyReduced, boolean alreadyEco,
                                        boolean busy) {
        return hot && autoEco && !alreadyReduced && !alreadyEco && !busy;
    }
}
