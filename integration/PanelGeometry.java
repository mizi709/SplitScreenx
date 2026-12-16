package com.splitscreenx.auto.ui;

final class PanelGeometry {
    static int mapPixels(int available) {
        return Math.round(Math.max(0, available) / 3f);
    }
}
