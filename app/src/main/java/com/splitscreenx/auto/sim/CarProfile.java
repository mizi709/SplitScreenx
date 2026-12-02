package com.splitscreenx.auto.sim;

import android.content.Context;

import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;

/** Car screens the phone preview can imitate (pixels + density as the head unit would report). */
public final class CarProfile {
    public final int width;
    public final int height;
    public final int dpi;
    private final int descRes;

    private CarProfile(int width, int height, int dpi, int descRes) {
        this.width = width;
        this.height = height;
        this.dpi = dpi;
        this.descRes = descRes;
    }

    public static final CarProfile[] ALL = {
            new CarProfile(800, 480, 160, R.string.sim_small),
            new CarProfile(1280, 720, 240, R.string.sim_hd),
            new CarProfile(1920, 720, 240, R.string.sim_wide),
            new CarProfile(1920, 1080, 320, R.string.sim_fullhd),
            new CarProfile(720, 1280, 240, R.string.sim_portrait),
    };

    public boolean portrait() {
        return height > width;
    }

    public String size() {
        return width + "×" + height + " @" + dpi + "dpi";
    }

    public String label(Context c) {
        return size() + " — " + Tr.s(c, descRes);
    }

    public static CarProfile get(int index) {
        return index >= 0 && index < ALL.length ? ALL[index] : null;
    }
}
