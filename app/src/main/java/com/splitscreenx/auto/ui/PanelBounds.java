package com.splitscreenx.auto.ui;

/** Map spans the cross axis. Optional third pane shares the media side. */
final class PanelBounds {
    int x, y, w, h;

    void set(int width, int height, boolean stacked, int first, int divider,
             boolean leading, int crossStart, int crossEnd, boolean full) {
        int pos = leading ? 0 : first + divider;
        int end = leading ? first : (stacked ? height : width);
        int length = Math.max(0, end - pos);
        x = full ? 0 : stacked ? crossStart : pos;
        y = full ? 0 : stacked ? pos : crossStart;
        w = full ? width : stacked ? crossEnd - crossStart : length;
        h = full ? height : stacked ? length : crossEnd - crossStart;
    }
}
