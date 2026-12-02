package com.splitscreenx.auto;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Self-test for a pane: renders moving colour bars into a SurfaceView (a separate surface layer,
 * exactly like a video player or a GL map). If the bars move inside the pane, the split-screen
 * pipeline shows video/map layers correctly and a black video / missing map is caused by the
 * app itself (e.g. its Android Auto companion mode).
 */
public class TestPatternActivity extends Activity implements SurfaceHolder.Callback {
    private volatile boolean running;
    private Thread renderer;
    private TextView info;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        root.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setTextSize(16);
        info.setGravity(Gravity.CENTER);
        info.setBackgroundColor(0x99000000);
        info.setPadding(24, 16, 24, 16);
        info.setText("UJIAN VIDEO SplitScreenX\nJika jalur warna BERGERAK = lapisan video/peta OK.\nTekan Back untuk keluar.");
        root.addView(info, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        running = true;
        renderer = new Thread(() -> render(holder), "splitx-testpattern");
        renderer.start();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        running = false;
        if (renderer != null) {
            try {
                renderer.join(500);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private void render(SurfaceHolder holder) {
        int[] colors = {0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047, 0xFF1E88E5, 0xFF8E24AA, 0xFFFFFFFF};
        Paint p = new Paint();
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(Color.WHITE);
        long start = SystemClock.uptimeMillis();
        long frames = 0;
        while (running) {
            Canvas c = null;
            try {
                c = holder.lockHardwareCanvas();
                if (c == null) break;
                int w = c.getWidth(), h = c.getHeight();
                float t = (SystemClock.uptimeMillis() - start) / 1000f;
                int barW = Math.max(1, w / colors.length);
                int shift = (int) (t * 120);
                int off = shift % barW, base = shift / barW, n = colors.length;
                for (int i = -1; i <= w / barW + 1; i++) {
                    p.setColor(colors[(((i - base) % n) + n) % n]);
                    int x = i * barW + off;
                    c.drawRect(x, 0, x + barW, h, p);
                }
                frames++;
                text.setTextSize(Math.max(18, h / 18f));
                c.drawText(String.format(java.util.Locale.US, "%dx%d  %.1fs  frame %d", w, h, t, frames),
                        20, h - 24, text);
            } catch (Throwable e) {
                break;
            } finally {
                if (c != null) {
                    try {
                        holder.unlockCanvasAndPost(c);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }
}
