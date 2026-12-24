package com.splitscreenx.auto.ui;

import static org.junit.Assert.*;

import org.junit.Test;

public class PaneMathTest {
    @Test
    public void narrowPaneKeepsAtLeast320dp() {
        // pane sizes from the car: 377 px wide used to be 257 dp
        int[] d = PaneMath.display(377, 705, 705, 1f, 1f, 0);
        assertEquals(377, d[0]);
        assertTrue(d[0] * 160 / d[2] >= 320);
    }

    @Test
    public void everySplitKeepsTheDisplayUsable() {
        for (int w : new int[]{800, 1280, 1920}) {
            for (int pct = 18; pct <= 82; pct++) {
                int[] s = PaneMath.split(w, 22, true, pct / 100f);
                int[] d = PaneMath.display(s[0], 720, 720, 1f, 1f, 0);
                if (d[2] > 72) assertTrue(w + "@" + pct, Math.min(d[0], d[1]) * 160 / d[2] >= 320);
            }
        }
    }

    @Test
    public void wideningNeverRaisesTheDensityAgain() {
        int dpi = PaneMath.display(500, 720, 720, 1f, 1f, 0)[2];
        int narrow = PaneMath.display(440, 720, 720, 1f, 1f, dpi)[2];
        assertTrue(narrow < dpi);
        assertEquals(narrow, PaneMath.display(500, 720, 720, 1f, 1f, narrow)[2]);
    }

    @Test
    public void heatReductionKeepsTheLayoutSizeInDp() {
        int[] full = PaneMath.display(800, 720, 720, 1f, 1f, 0);
        int[] eco = PaneMath.display(800, 720, 720, 0.75f, 1f, full[2]);
        assertEquals(600, eco[0]);
        assertEquals(full[0] * 160f / full[2], eco[0] * 160f / eco[2], 3f);
    }

    @Test
    public void splitAddsUpAndSwapsSides() {
        for (int len = 0; len < 2000; len += 7) {
            int[] s = PaneMath.split(len, 22, false, 0.34f);
            assertEquals(Math.max(22, len), s[0] + s[1] + s[2]);
            assertTrue(s[0] >= 0 && s[2] >= 0);
        }
        assertTrue(PaneMath.split(1000, 22, true, 0.34f)[0] < PaneMath.split(1000, 22, false, 0.34f)[0]);
    }

    @Test
    public void snapsOnlyWhenClose() {
        assertEquals(0.5f, PaneMath.snap(0.51f, 0.02f), 0f);
        assertEquals(0.45f, PaneMath.snap(0.45f, 0.02f), 0f);
    }

    @Test
    public void heatReducesOncePerSession() {
        assertTrue(PaneMath.reduceForHeat(true, true, false, false, false));
        assertFalse("not hot", PaneMath.reduceForHeat(false, true, false, false, false));
        assertFalse("setting off", PaneMath.reduceForHeat(true, false, false, false, false));
        assertFalse("already reduced", PaneMath.reduceForHeat(true, true, true, false, false));
        assertFalse("already eco", PaneMath.reduceForHeat(true, true, false, true, false));
        assertFalse("finger down", PaneMath.reduceForHeat(true, true, false, false, true));
    }
}
