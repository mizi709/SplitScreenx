package com.splitscreenx.auto;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Logcat + in-memory ring buffer + a small persistent file, so errors from a car session (or a
 * crash) can still be read on the phone afterwards.
 */
public final class L {
    private static final String TAG = "SplitX";
    private static final int MAX = 300;
    private static final long FILE_MAX = 256 * 1024;
    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final SimpleDateFormat TIME = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US);
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "splitx-log");
        t.setDaemon(true);
        return t;
    });
    private static volatile File file;

    private L() {
    }

    public static void init(Context c) {
        file = new File(c.getFilesDir(), "splitx.log");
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
        add("E", msg + (t != null ? ": " + Log.getStackTraceString(t) : ""));
    }

    private static void add(String level, String msg) {
        final String line;
        synchronized (RING) {
            line = TIME.format(new Date()) + " " + level + " " + msg;
            if (RING.size() >= MAX) RING.removeFirst();
            RING.addLast(line);
        }
        final File f = file;
        if (f == null) return;
        WRITER.execute(() -> append(f, line));
    }

    private static void append(File f, String line) {
        try {
            if (f.length() > FILE_MAX) trim(f);
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    private static void trim(File f) throws Exception {
        byte[] keep;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = raf.length();
            int n = (int) Math.min(len, FILE_MAX / 2);
            keep = new byte[n];
            raf.seek(len - n);
            raf.readFully(keep);
        }
        try (FileOutputStream out = new FileOutputStream(f, false)) {
            out.write(keep);
        }
    }

    /** Writes synchronously; used by the crash handler before the process dies. */
    public static void crash(Throwable t) {
        String line = TIME.format(new Date()) + " E CRASH " + Log.getStackTraceString(t);
        Log.e(TAG, "crash", t);
        File f = file;
        if (f != null) append(f, line);
    }

    /** Tail of the persistent log (includes earlier sessions and crashes). */
    public static String dump() {
        File f = file;
        if (f != null && f.exists()) {
            try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
                long len = raf.length();
                int n = (int) Math.min(len, 24 * 1024);
                byte[] b = new byte[n];
                raf.seek(len - n);
                raf.readFully(b);
                return new String(b, StandardCharsets.UTF_8);
            } catch (Exception ignored) {
            }
        }
        StringBuilder sb = new StringBuilder();
        synchronized (RING) {
            for (String s : RING) sb.append(s).append('\n');
        }
        return sb.toString();
    }

    public static void clear() {
        synchronized (RING) {
            RING.clear();
        }
        File f = file;
        if (f != null) WRITER.execute(() -> f.delete());
    }
}
