package com.splitscreenx.auto.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;

/**
 * Divider between the panes: drag to resize, tap to open the control panel.
 * Vertical bar for a side-by-side split, horizontal bar for a stacked (portrait) split.
 */
public class DividerView extends View {

    public interface Callback {
        void onDividerDragStart();

        /** @param posInParent x (side-by-side) or y (stacked) of the finger in parent coordinates */
        void onDividerDrag(float posInParent);

        void onDividerDragEnd();

        void onDividerTap();
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final int slop;
    private final float thinPx, thickPx, dotR, dotGap;
    private Callback callback;
    private boolean stacked;
    private boolean pressed;
    private boolean dragging;
    private float downPos;

    public DividerView(Context c) {
        super(c);
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        thinPx = Ui.dp(c, 4);
        thickPx = Ui.dp(c, 6);
        dotR = Ui.dp(c, 2);
        dotGap = Ui.dp(c, 7);
        setBackgroundColor(Ui.BG);
        setContentDescription(Tr.s(c, R.string.divider_description));
    }

    public void setCallback(Callback cb) {
        callback = cb;
    }

    /** true = panes stacked top/bottom, so this divider is a horizontal bar dragged vertically. */
    public void setStacked(boolean stacked) {
        if (this.stacked != stacked) {
            this.stacked = stacked;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        float thick = pressed ? thickPx : thinPx;
        paint.setColor(pressed ? Ui.ACCENT : 0xFFB8C4D6);
        if (!stacked) {
            float len = Math.min(h * 0.3f, Ui.dp(getContext(), 72));
            rect.set((w - thick) / 2f, (h - len) / 2f, (w + thick) / 2f, (h + len) / 2f);
        } else {
            float len = Math.min(w * 0.3f, Ui.dp(getContext(), 72));
            rect.set((w - len) / 2f, (h - thick) / 2f, (w + len) / 2f, (h + thick) / 2f);
        }
        canvas.drawRoundRect(rect, thick / 2f, thick / 2f, paint);
        // three dots before the handle = "menu"
        paint.setColor(0xFF8090A8);
        for (int i = 0; i < 3; i++) {
            if (!stacked) canvas.drawCircle(w / 2f, rect.top - Ui.dp(getContext(), 22) + i * dotGap, dotR, paint);
            else canvas.drawCircle(rect.left - Ui.dp(getContext(), 22) + i * dotGap, h / 2f, dotR, paint);
        }
    }

    private float pos(MotionEvent ev) {
        return stacked ? getTop() + ev.getY() : getLeft() + ev.getX();
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = true;
                dragging = false;
                downPos = pos(ev);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float p = pos(ev);
                if (!dragging && Math.abs(p - downPos) > slop) {
                    dragging = true;
                    if (callback != null) callback.onDividerDragStart();
                }
                if (dragging && callback != null) callback.onDividerDrag(p);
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
