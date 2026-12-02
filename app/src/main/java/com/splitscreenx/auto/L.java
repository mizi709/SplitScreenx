package com.splitscreenx.auto;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Logcat + in-memory ring buffer shown in the app's diagnostics section. */
public final class L {
    private static final String TAG = "SplitX";
    private static final int MAX = 200;
    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private L() {
    }

    public static void i(String msg) {
        Log.i(TAG, msg);
        add("I", msg);
    }

    public static void w(String msg) {
        Log.w(TAG, msg);
        add("W", msg);
    }

    public static void e(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        add("E", msg + (t != null ? ": " + t : ""));
    }

    private static synchronized void add(String level, String msg) {
        if (RING.size() >= MAX) RING.removeFirst();
        RING.addLast(TIME.format(new Date()) + " " + level + " " + msg);
    }

    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (String s : RING) sb.append(s).append('\n');
        return sb.toString();
    }
}
