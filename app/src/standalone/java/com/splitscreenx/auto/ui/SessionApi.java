package com.splitscreenx.auto.ui;

final class SessionApi {
    private SessionApi() {}
    static int choose(int minimum, int maximum, int localMaximum) {
        int common = Math.min(maximum, localMaximum);
        return minimum < 1 || common < minimum ? -1 : common;
    }
}
