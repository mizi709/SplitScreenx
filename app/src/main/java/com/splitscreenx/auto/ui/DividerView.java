package com.splitscreenx.auto.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** Vertical divider: drag to resize, tap to open the control panel. */
public class DividerView extends View {

    public interface Callback {
        void onDividerDragStart();

        void onDividerDrag(float xInParent);

        void onDividerDragEnd();

        void onDividerTap();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int slop;
    private Callback callback;
    private boolean pressed;
    private boolean dragging;
    private float downX;

    public DividerView(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        setBackgroundColor(Ui.BG);
        setContentDescription("Pembahagi panel — seret untuk ubah saiz, ketik untuk menu");
    }

    public void setCallback(Callback cb) {
        callback = cb;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float pillW = Ui.dp(getContext(), pressed ? 6 : 4);
        float pillH = Math.min(h * 0.3f, Ui.dp(getContext(), 72));
        paint.setColor(pressed ? Ui.ACCENT : 0xFFB8C4D6);
        rect.set((w - pillW) / 2f, (h - pillH) / 2f, (w + pillW) / 2f, (h + pillH) / 2f);
        canvas.drawRoundRect(rect, pillW / 2f, pillW / 2f, paint);
        // three dots above the pill = "menu"
        paint.setColor(0xFF8090A8);
        float r = Ui.dp(getContext(), 2);
        float top = rect.top - Ui.dp(getContext(), 22);
        for (int i = 0; i < 3; i++) canvas.drawCircle(w / 2f, top + i * r * 3.5f, r, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = true;
                dragging = false;
                downX = getLeft() + ev.getX();
                getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = getLeft() + ev.getX();
                if (!dragging && Math.abs(x - downX) > slop) {
                    dragging = true;
                    if (callback != null) callback.onDividerDragStart();
                }
                if (dragging && callback != null) callback.onDividerDrag(x);
                return true;
            }
            case MotionEvent.ACTION_UP:
                pressed = false;
                invalidate();
                if (dragging) {
                    dragging = false;
                    if (callback != null) callback.onDividerDragEnd();
                } else {
                    performClick();
                    if (callback != null) callback.onDividerTap();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                pressed = false;
                invalidate();
                if (dragging) {
                    dragging = false;
                    if (callback != null) callback.onDividerDragEnd();
                }
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }
}
