package com.splitscreenx.auto.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import com.splitscreenx.auto.Prefs;

/**
 * Phone remote: a small drawing of the car screen. Tap a pane to choose its app, drag the bar
 * between the panes to resize them (same snaps as the car divider).
 */
public class LayoutDiagramView extends View {

    public interface Listener {
        void onPaneTap(int slot);

        void onDividerStart();

        void onDividerMove(float navFraction);

        void onDividerEnd(float navFraction);
    }

    private static final float[] SNAPS = {1f / 3f, 0.5f, 2f / 3f};
    private static final float SNAP_DIST = 0.03f;
    private static final int NAV_COLOR = 0xFF0E3A4F;
    private static final int NAV_STROKE = 0xFF4FC3F7;
    private static final int MEDIA_COLOR = 0xFF242C5C;
    private static final int MEDIA_STROKE = 0xFF7C8CFF;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint kind = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frame = new RectF();
    private final RectF navRect = new RectF();
    private final RectF mediaRect = new RectF();
    private final RectF bar = new RectF();
    private final float gap, radius, barThick, iconSize, touchSlop;

    private Listener listener;
    private float navFraction = 0.4f;
    private boolean navFirst = true;
    private boolean stacked;
    private int maximized = -1;
    private float aspect = 5f / 3f;
    private Drawable navIcon, mediaIcon;
    private String navLabel = "", mediaLabel = "", navKind = "", mediaKind = "";

    private boolean dragging;
    private float downX, downY;
    private boolean moved;

    public LayoutDiagramView(Context c) {
        super(c);
        gap = Ui.dp(c, 6);
        radius = Ui.dp(c, 10);
        barThick = Ui.dp(c, 6);
        iconSize = Ui.dp(c, 40);
        touchSlop = Ui.dp(c, 8);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Ui.dp(c, 2));
        label.setColor(Ui.TEXT);
        label.setTextSize(Ui.dp(c, 14));
        label.setFakeBoldText(true);
        kind.setColor(Ui.TEXT_DIM);
        kind.setTextSize(Ui.dp(c, 11));
        setContentDescription("Car screen layout");
    }

    public void setListener(Listener l) {
        listener = l;
    }

    public void setState(float navFraction, boolean navFirst, boolean stacked, int maximized, float aspect,
                         Drawable navIcon, String navLabel, String navKind,
                         Drawable mediaIcon, String mediaLabel, String mediaKind) {
        if (!dragging) this.navFraction = Prefs.clamp(navFraction);
        this.navFirst = navFirst;
        this.stacked = stacked;
        this.maximized = maximized;
        float a = aspect > 0.3f && aspect < 5f ? aspect : 5f / 3f;
        boolean relayout = Math.abs(a - this.aspect) > 0.01f;
        this.aspect = a;
        this.navIcon = navIcon;
        this.mediaIcon = mediaIcon;
        this.navLabel = navLabel == null ? "" : navLabel;
        this.mediaLabel = mediaLabel == null ? "" : mediaLabel;
        this.navKind = navKind == null ? "" : navKind;
        this.mediaKind = mediaKind == null ? "" : mediaKind;
        if (relayout) requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec);
        int h = Math.round(w / aspect);
        h = Math.max(Ui.dp(getContext(), 150), Math.min(Ui.dp(getContext(), 320), h));
        setMeasuredDimension(w, h);
    }

    private final RectF extraRect = new RectF();
    private boolean triple;
    private Drawable extraIcon;
    private String extraName, extraKind;

    public void setExtra(boolean enabled, Drawable icon, String name, String title) {
        triple = enabled;
        extraIcon = icon;
        extraName = name;
        extraKind = title;
        invalidate();
    }

    private void computeRects() {
        extraRect.setEmpty();
        float w = getWidth(), h = getHeight();
        float fw = w, fh = w / aspect;
        if (fh > h) {
            fh = h;
            fw = h * aspect;
        }
        frame.set((w - fw) / 2f, (h - fh) / 2f, (w + fw) / 2f, (h + fh) / 2f);
        RectF inner = new RectF(frame.left + gap, frame.top + gap, frame.right - gap, frame.bottom - gap);
        if (triple && maximized == Prefs.SLOT_EXTRA) {
            extraRect.set(inner);
            navRect.setEmpty();
            mediaRect.setEmpty();
            bar.setEmpty();
            return;
        }
        if (maximized == Prefs.SLOT_NAV) {
            navRect.set(inner);
            mediaRect.setEmpty();
            bar.setEmpty();
            return;
        }
        if (maximized == Prefs.SLOT_MEDIA) {
            mediaRect.set(inner);
            navRect.setEmpty();
            bar.setEmpty();
            return;
        }
        float firstFrac = navFirst ? navFraction : 1f - navFraction;
        RectF first = navFirst ? navRect : mediaRect;
        RectF second = navFirst ? mediaRect : navRect;
        float space = gap * 2 + barThick;
        if (stacked) {
            float usable = inner.height() - space;
            float split = inner.top + usable * firstFrac;
            first.set(inner.left, inner.top, inner.right, split);
            bar.set(inner.left + inner.width() * 0.3f, split + gap, inner.right - inner.width() * 0.3f, split + gap + barThick);
            second.set(inner.left, split + space, inner.right, inner.bottom);
        } else {
            float usable = inner.width() - space;
            float split = inner.left + usable * firstFrac;
            first.set(inner.left, inner.top, split, inner.bottom);
            bar.set(split + gap, inner.top + inner.height() * 0.3f, split + gap + barThick, inner.bottom - inner.height() * 0.3f);
            second.set(split + space, inner.top, inner.right, inner.bottom);
        }
        if (triple) {
            extraRect.set(mediaRect);
            if (stacked) {
                extraRect.left = mediaRect.centerX() + gap / 2;
                mediaRect.right = extraRect.left - gap;
            } else {
                extraRect.top = mediaRect.centerY() + gap / 2;
                mediaRect.bottom = extraRect.top - gap;
            }
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        computeRects();
        fill.setColor(0xFF05080F);
        c.drawRoundRect(frame, radius * 1.4f, radius * 1.4f, fill);
        stroke.setColor(Ui.CARD_STROKE);
        c.drawRoundRect(frame, radius * 1.4f, radius * 1.4f, stroke);
        drawPane(c, navRect, NAV_COLOR, NAV_STROKE, navIcon, navLabel, navKind);
        if (triple) drawPane(c, extraRect, 0xFF13362F, 0xFF329B84, extraIcon, extraName, extraKind);
        drawPane(c, mediaRect, MEDIA_COLOR, MEDIA_STROKE, mediaIcon, mediaLabel, mediaKind);
        if (!bar.isEmpty()) {
            fill.setColor(dragging ? Ui.ACCENT : 0xFFFFFFFF);
            c.drawRoundRect(bar, barThick / 2f, barThick / 2f, fill);
        }
    }

    private void drawPane(Canvas c, RectF r, int color, int strokeColor, Drawable icon, String name, String kindText) {
        if (r.isEmpty()) return;
        fill.setColor(color);
        c.drawRoundRect(r, radius, radius, fill);
        stroke.setColor(strokeColor);
        c.drawRoundRect(r, radius, radius, stroke);
        float pad = Ui.dp(getContext(), 8);
        c.drawText(TextUtils.ellipsize(kindText, kind, r.width() - 2 * pad, TextUtils.TruncateAt.END).toString(),
                r.left + pad, r.top + pad - kind.ascent(), kind);
        if (r.height() < Ui.dp(getContext(), 70)) return;
        float isz = Math.min(iconSize, Math.min(r.width(), r.height()) * 0.45f);
        float cx = r.centerX(), cy = r.centerY() - Ui.dp(getContext(), 8);
        if (icon != null && isz > 8) {
            icon.setBounds(Math.round(cx - isz / 2f), Math.round(cy - isz / 2f), Math.round(cx + isz / 2f), Math.round(cy + isz / 2f));
            icon.draw(c);
        }
        String t = TextUtils.ellipsize(name, label, r.width() - 2 * pad, TextUtils.TruncateAt.END).toString();
        float tw = label.measureText(t);
        float ty = Math.min(r.bottom - pad - label.descent(), cy + isz / 2f + Ui.dp(getContext(), 6) - label.ascent());
        c.drawText(t, cx - tw / 2f, ty, label);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                computeRects();
                downX = x;
                downY = y;
                moved = false;
                dragging = false;
                if (!bar.isEmpty()) {
                    float hit = Ui.dp(getContext(), 22);
                    RectF zone = stacked
                            ? new RectF(frame.left, bar.centerY() - hit, frame.right, bar.centerY() + hit)
                            : new RectF(bar.centerX() - hit, frame.top, bar.centerX() + hit, frame.bottom);
                    if (zone.contains(x, y)) {
                        dragging = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        if (listener != null) listener.onDividerStart();
                        invalidate();
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(x - downX) > touchSlop || Math.abs(y - downY) > touchSlop) moved = true;
                if (dragging) {
                    navFraction = fractionAt(stacked ? y : x);
                    invalidate();
                    if (listener != null) listener.onDividerMove(navFraction);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    invalidate();
                    if (listener != null) listener.onDividerEnd(navFraction);
                } else if (!moved && listener != null) {
                    if (navRect.contains(x, y)) listener.onPaneTap(Prefs.SLOT_NAV);
                    else if (extraRect.contains(x, y)) listener.onPaneTap(Prefs.SLOT_EXTRA);
                    else if (mediaRect.contains(x, y)) listener.onPaneTap(Prefs.SLOT_MEDIA);
                    else return true;
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    dragging = false;
                    invalidate();
                    if (listener != null) listener.onDividerEnd(navFraction);
                }
                return true;
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private float fractionAt(float pos) {
        float start = stacked ? frame.top + gap : frame.left + gap;
        float len = (stacked ? frame.height() : frame.width()) - 2 * gap;
        if (len <= 0) return navFraction;
        float firstFrac = (pos - start) / len;
        for (float s : SNAPS) if (Math.abs(firstFrac - s) < SNAP_DIST) firstFrac = s;
        return Prefs.clamp(navFirst ? firstFrac : 1f - firstFrac);
    }
}
