package com.splitscreenx.auto.bridge;

import static org.junit.Assert.*;

import org.junit.Test;

public class ShizukuInfoTest {
    @Test
    public void retryBacksOffAndNeverStops() {
        assertEquals(1500, ShizukuInfo.retryDelay(0));
        long last = 0;
        for (int i = 0; i < 1000; i++) {
            long d = ShizukuInfo.retryDelay(i);
            assertTrue(d >= last && d <= 30_000);
            last = d;
        }
        assertEquals(30_000, last);
    }

    @Test
    public void autoStartNeedsShizuku136AndAndroid13() {
        assertTrue(ShizukuInfo.canAutoStart("13.6.0.r1086.2650830c", 33));
        assertTrue(ShizukuInfo.canAutoStart("14.0", 36));
        assertFalse(ShizukuInfo.canAutoStart("13.6.0", 32));
        assertFalse(ShizukuInfo.canAutoStart("13.5.4.r1049", 36));
        assertFalse(ShizukuInfo.canAutoStart(null, 36));
        assertFalse(ShizukuInfo.canAutoStart("abc", 36));
    }
}
