package com.splitscreenx.auto.ui;

import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.splitscreenx.auto.AppList;
import com.splitscreenx.auto.Prefs;
import com.splitscreenx.auto.bridge.ShellBridge;

import java.util.List;

/**
 * Root view of the split screen (used by the Android Auto CarActivity and by the phone preview).
 * Layout: [nav pane | divider | media pane] (sides swappable), free resize by dragging the divider,
 * snap at 1/3, 1/2, 2/3. Tapping the divider opens the control panel.
 */
public class SplitLayout extends FrameLayout implements DividerView.Callback, PaneView.Host,
        ShellBridge.Listener {

    private static final float[] SNAPS = {1f / 3f, 0.5f, 2f / 3f};
    private static final float SNAP_DIST = 0.02f;

    private final Prefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final PaneView navPane;
    private final PaneView mediaPane;
    private final DividerView divider;
    private final Button restoreButton;
    private final FrameLayout overlayLayer;
    private final int dividerWidth;
    private final int gap;

    private boolean navLeft;
    private float navFraction;
    private int maximizedSlot = -1;
    private PaneView lastTouched;
    private View currentOverlay;
    private TextView panelStatus;
    private boolean released;

    public SplitLayout(Context context) {
        super(context);
        prefs = new Prefs(context);
        navLeft = prefs.navOnLeft();
        navFraction = prefs.navFraction();
        dividerWidth = Ui.dp(context, 22);
        gap = Ui.dp(context, 5);
        setBackgroundColor(Color.BLACK);
        setKeepScreenOn(true);
        setMotionEventSplittingEnabled(true);

        // Keeps the Shizuku bridge process alive only while a split screen exists.
        ShellBridge.get().acquire();
        navPane = new PaneView(context, Prefs.SLOT_NAV, prefs);
        mediaPane = new PaneView(context, Prefs.SLOT_MEDIA, prefs);
        navPane.setHost(this);
        mediaPane.setHost(this);
        lastTouched = mediaPane;
        addView(navPane);
        addView(mediaPane);

        divider = new DividerView(context);
        divider.setCallback(this);
        addView(divider);

        restoreButton = Ui.button(context, "⧉ Pisah", Ui.BUTTON_ACCENT, v -> setMaximized(-1));
        restoreButton.setAlpha(0.85f);
        restoreButton.setVisibility(GONE);
        restoreButton.setOnLongClickListener(v -> {
            showControlPanel();
            return true;
        });
        addView(restoreButton);

        overlayLayer = new FrameLayout(context);
        overlayLayer.setVisibility(GONE);
        addView(overlayLayer);
    }

    // ------------------------------------------------------------------ lifecycle

    public void onHostResume() {
        if (released) return;
        ShellBridge.get().addListener(this);
        navPane.onHostResume();
        mediaPane.onHostResume();
    }

    public void onHostPause() {
        navPane.onHostPause();
        mediaPane.onHostPause();
    }

    public void release() {
        if (released) return;
        released = true;
        ShellBridge.get().removeListener(this);
        navPane.release();
        mediaPane.release();
        ShellBridge.get().release();
    }

    /** @return true if consumed (closes overlays or sends BACK to the last touched pane). */
    public boolean handleBack() {
        if (currentOverlay != null) {
            closeOverlay();
            return true;
        }
        PaneView target = lastTouched != null ? lastTouched : mediaPane;
        if (target.hasDisplay()) {
            target.sendBack();
            return true;
        }
        return false;
    }

    @Override
    public void onBridgeStateChanged(ShellBridge.State state) {
        if (panelStatus != null) updatePanelStatus();
    }

    // ------------------------------------------------------------------ layout

    private PaneView leftPane() {
        return navLeft ? navPane : mediaPane;
    }

    private PaneView rightPane() {
        return navLeft ? mediaPane : navPane;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(w, h);
        int fullW = w, fullH = h;
        w = Math.max(0, w - 2 * gap);
        h = Math.max(0, h - 2 * gap);
        int[] r = computeSplit(w);
        int leftW = r[0], dw = r[1], rightW = r[2];
        PaneView left = leftPane(), right = rightPane();
        if (maximizedSlot >= 0) {
            PaneView max = maximizedSlot == Prefs.SLOT_NAV ? navPane : mediaPane;
            PaneView other = max == navPane ? mediaPane : navPane;
            measureExact(max, w, h);
            measureExact(other, other == left ? leftW : rightW, h);
        } else {
            measureExact(left, leftW, h);
            measureExact(right, rightW, h);
        }
        measureExact(divider, Math.max(1, dw), fullH);
        restoreButton.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(Ui.dp(getContext(), 44), MeasureSpec.EXACTLY));
        measureExact(overlayLayer, fullW, fullH);
    }

    private static void measureExact(View v, int w, int h) {
        v.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, h), MeasureSpec.EXACTLY));
    }

    /** @return {leftWidth, dividerWidth, rightWidth} for the split (ignores maximize). */
    private int[] computeSplit(int w) {
        int usable = Math.max(0, w - dividerWidth);
        float leftFrac = navLeft ? navFraction : 1f - navFraction;
        int leftW = Math.round(usable * leftFrac);
        return new int[]{leftW, dividerWidth, usable - leftW};
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int fullW = r - l, fullH = b - t;
        int g = gap;
        int w = Math.max(0, fullW - 2 * g), h = Math.max(0, fullH - 2 * g);
        int[] s = computeSplit(w);
        int leftW = s[0], dw = s[1];
        PaneView left = leftPane(), right = rightPane();
        if (maximizedSlot >= 0) {
            PaneView max = maximizedSlot == Prefs.SLOT_NAV ? navPane : mediaPane;
            PaneView other = max == navPane ? mediaPane : navPane;
            if (other == left) other.layout(g, g, g + leftW, g + h);
            else other.layout(g + leftW + dw, g, g + w, g + h);
            // z-order is not changed here (bringToFront() would re-request layout); the other
            // pane is INVISIBLE, so it neither draws nor receives touches.
            max.layout(g, g, g + w, g + h);
            divider.layout(0, 0, 0, 0);
            int bw = restoreButton.getMeasuredWidth();
            int margin = Ui.dp(getContext(), 8);
            restoreButton.layout((fullW - bw) / 2, margin + g, (fullW + bw) / 2, margin + g + restoreButton.getMeasuredHeight());
        } else {
            left.layout(g, g, g + leftW, g + h);
            divider.layout(g + leftW, 0, g + leftW + dw, fullH);
            right.layout(g + leftW + dw, g, g + w, g + h);
            restoreButton.layout(0, 0, 0, 0);
        }
        overlayLayer.layout(0, 0, fullW, fullH);
    }

    private void applyLayoutState() {
        boolean max = maximizedSlot >= 0;
        divider.setVisibility(max ? GONE : VISIBLE);
        restoreButton.setVisibility(max ? VISIBLE : GONE);
        boolean navShown = !max || maximizedSlot == Prefs.SLOT_NAV;
        boolean mediaShown = !max || maximizedSlot == Prefs.SLOT_MEDIA;
        navPane.setVisibility(navShown ? VISIBLE : INVISIBLE);
        mediaPane.setVisibility(mediaShown ? VISIBLE : INVISIBLE);
        navPane.setHidden(!navShown);
        mediaPane.setHidden(!mediaShown);
        requestLayout();
    }

    public void setMaximized(int slot) {
        maximizedSlot = slot;
        applyLayoutState();
    }

    public void swapSides() {
        navLeft = !navLeft;
        prefs.setNavOnLeft(navLeft);
        requestLayout();
    }

    public void setNavFraction(float f) {
        navFraction = Prefs.clamp(f);
        prefs.setNavFraction(navFraction);
        requestLayout();
    }

    // ------------------------------------------------------------------ divider

    @Override
    public void onDividerDragStart() {
        navPane.beginResize();
        mediaPane.beginResize();
    }

    @Override
    public void onDividerDrag(float x) {
        int usable = getWidth() - 2 * gap - dividerWidth;
        if (usable <= 0) return;
        float leftFrac = (x - gap - dividerWidth / 2f) / usable;
        for (float s : SNAPS) if (Math.abs(leftFrac - s) < SNAP_DIST) leftFrac = s;
        float nav = navLeft ? leftFrac : 1f - leftFrac;
        navFraction = Prefs.clamp(nav);
        requestLayout();
    }

    @Override
    public void onDividerDragEnd() {
        prefs.setNavFraction(navFraction);
        navPane.endResize();
        mediaPane.endResize();
    }

    @Override
    public void onDividerTap() {
        showControlPanel();
    }

    // ------------------------------------------------------------------ PaneView.Host

    @Override
    public void onPaneTouched(PaneView pane) {
        lastTouched = pane;
    }

    @Override
    public void onPaneRequestPicker(PaneView pane) {
        showAppPicker(pane);
    }

    // ------------------------------------------------------------------ overlays

    private void showOverlay(View content, int maxWidthDp) {
        overlayLayer.removeAllViews();
        FrameLayout scrim = new FrameLayout(getContext());
        scrim.setBackgroundColor(Ui.SCRIM);
        scrim.setClickable(true);
        scrim.setOnClickListener(v -> closeOverlay());
        int avail = getWidth() - Ui.dp(getContext(), 24);
        int w = avail > 0 ? Math.min(avail, Ui.dp(getContext(), maxWidthDp)) : LayoutParams.MATCH_PARENT;
        LayoutParams lp = new LayoutParams(w, LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        int m = Ui.dp(getContext(), 12);
        lp.setMargins(0, m, 0, m);
        content.setClickable(true);
        scrim.addView(content, lp);
        overlayLayer.addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        overlayLayer.setVisibility(VISIBLE);
        currentOverlay = scrim;
        requestLayout();
    }

    public boolean isOverlayOpen() {
        return currentOverlay != null;
    }

    public void closeOverlay() {
        overlayLayer.removeAllViews();
        overlayLayer.setVisibility(GONE);
        currentOverlay = null;
        panelStatus = null;
    }

    private void updatePanelStatus() {
        ShellBridge.State st = ShellBridge.get().state();
        panelStatus.setText("Shizuku: " + ShellBridge.describe(st));
        panelStatus.setTextColor(st == ShellBridge.State.READY ? Ui.OK : Ui.WARN);
    }

    public void showControlPanel() {
        Context c = getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(c, 14);
        box.setPadding(p, p, p, p);

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(Ui.title(c, "SplitScreenX", 18), new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(Ui.button(c, "✕ Tutup", v -> closeOverlay()));
        box.addView(header);

        panelStatus = Ui.text(c, "", 13, Ui.TEXT_DIM);
        updatePanelStatus();
        box.addView(panelStatus);

        box.addView(paneRow(leftPane(), "Kiri"), rowLp(c));
        box.addView(paneRow(rightPane(), "Kanan"), rowLp(c));

        LinearLayout layoutRow = buttonRow(c);
        layoutRow.addView(Ui.button(c, "⇆ Tukar kiri/kanan", v -> {
            swapSides();
            closeOverlay();
        }));
        layoutRow.addView(Ui.button(c, "Peta 1/3", v -> {
            setMaximized(-1);
            setNavFraction(1f / 3f);
            closeOverlay();
        }));
        layoutRow.addView(Ui.button(c, "50 / 50", v -> {
            setMaximized(-1);
            setNavFraction(0.5f);
            closeOverlay();
        }));
        layoutRow.addView(Ui.button(c, "Peta 2/3", v -> {
            setMaximized(-1);
            setNavFraction(2f / 3f);
            closeOverlay();
        }));
        boolean hide = prefs.hideCarMode();
        layoutRow.addView(Ui.button(c, hide ? "Car mode: MATI ✓" : "Car mode: BIASA", v -> {
            prefs.setHideCarMode(!hide);
            toggleCarMode(!hide);
            closeOverlay();
        }));
        if (maximizedSlot >= 0) {
            layoutRow.addView(Ui.accentButton(c, "⧉ Pisah semula", v -> {
                setMaximized(-1);
                closeOverlay();
            }));
        }
        box.addView(scrollRow(layoutRow), rowLp(c));

        TextView hint = Ui.text(c, "Seret pembahagi untuk ubah saiz • Ketik pembahagi untuk menu ini • "
                + "Butang Back kereta → panel terakhir disentuh.", 12, Ui.TEXT_DIM);
        box.addView(hint, rowLp(c));

        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        sv.setBackground(Ui.rounded(Ui.CARD, Ui.dp(c, 18), Ui.CARD_STROKE, Ui.dp(c, 1)));
        showOverlay(sv, 760);
    }

    /**
     * Hiding applies immediately (apps in the panes switch back to their phone UI). Restoring is
     * NOT forced from here: car mode enabled by the shell would outlive the Android Auto session
     * and leave the phone stuck in car mode; Android Auto turns it on again on its next connection.
     */
    private void toggleCarMode(boolean hide) {
        if (!hide) {
            com.splitscreenx.auto.L.i("Car mode hiding off; Android Auto restores car mode on next connection");
            return;
        }
        com.splitscreenx.auto.bridge.ISplitService svc = ShellBridge.get().service();
        if (svc == null) return;
        ShellBridge.IO.execute(() -> {
            try {
                prefs.markCarModeDisabled();
                String r = svc.carMode(com.splitscreenx.auto.bridge.ISplitService.CAR_MODE_DISABLE);
                com.splitscreenx.auto.L.i("Car mode hidden: " + r);
            } catch (Exception e) {
                com.splitscreenx.auto.L.w("carMode toggle: " + e);
            }
        });
    }

    private View paneRow(PaneView pane, String side) {
        Context c = getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(Ui.dp(c, 10), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 10));
        row.setBackground(Ui.rounded(Ui.BG, Ui.dp(c, 12), Ui.CARD_STROKE, Ui.dp(c, 1)));

        LinearLayout title = new LinearLayout(c);
        title.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(c);
        icon.setImageDrawable(AppList.icon(c, pane.component()));
        title.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 28), Ui.dp(c, 28)));
        String kind = pane.slot == Prefs.SLOT_NAV ? "Peta" : "Media";
        TextView name = Ui.title(c, side + " · " + kind + ": " + pane.label(), 15);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1f);
        nlp.leftMargin = Ui.dp(c, 8);
        title.addView(name, nlp);
        row.addView(title);

        LinearLayout buttons = buttonRow(c);
        buttons.addView(Ui.button(c, "◀ Back", v -> {
            pane.sendBack();
            closeOverlay();
        }));
        buttons.addView(Ui.button(c, "⇄ Tukar app", v -> showAppPicker(pane)));
        buttons.addView(Ui.button(c, "↻ Buka semula", v -> {
            pane.relaunch(false);
            closeOverlay();
        }));
        buttons.addView(Ui.button(c, "⟲ Paksa mula", v -> {
            pane.relaunch(true);
            closeOverlay();
        }));
        boolean testing = pane.component() != null
                && pane.component().endsWith(com.splitscreenx.auto.TestPatternActivity.class.getName());
        buttons.addView(Ui.button(c, testing ? "↩ App asal" : "🧪 Uji video", v -> {
            if (testing) pane.restoreSavedApp();
            else pane.runVideoTest();
            closeOverlay();
        }));
        boolean isMax = maximizedSlot == pane.slot;
        buttons.addView(Ui.button(c, isMax ? "⧉ Pisah" : "⛶ Skrin penuh", v -> {
            setMaximized(isMax ? -1 : pane.slot);
            closeOverlay();
        }));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.topMargin = Ui.dp(c, 8);
        row.addView(scrollRow(buttons), blp);
        return row;
    }

    public void showAppPicker(PaneView pane) {
        Context c = getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(c, 14);
        box.setPadding(p, p, p, p);

        LinearLayout header = new LinearLayout(c);
        header.setGravity(Gravity.CENTER_VERTICAL);
        String kind = pane.slot == Prefs.SLOT_NAV ? "panel peta (kecil)" : "panel media (besar)";
        header.addView(Ui.title(c, "Pilih app untuk " + kind, 17), new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(Ui.button(c, "✕", v -> closeOverlay()));
        box.addView(header);

        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(Ui.text(c, "Memuatkan senarai app…", 14, Ui.TEXT_DIM));
        ScrollView sv = new ScrollView(c);
        sv.addView(list);
        int maxH = (int) (getHeight() * 0.72f);
        box.addView(sv, new LinearLayout.LayoutParams(-1, Math.max(Ui.dp(c, 160), maxH)));
        box.setBackground(Ui.rounded(Ui.CARD, Ui.dp(c, 18), Ui.CARD_STROKE, Ui.dp(c, 1)));
        showOverlay(box, 640);

        final View token = currentOverlay;
        PaneView other = pane == navPane ? mediaPane : navPane;
        String otherPkg = pkgOf(other.component());
        new Thread(() -> {
            List<AppList.Entry> apps = AppList.load(c, pane.slot);
            main.post(() -> {
                if (currentOverlay != token) return;
                list.removeAllViews();
                if (apps.isEmpty()) list.addView(Ui.text(c, "Tiada app ditemui.", 14, Ui.TEXT_DIM));
                for (AppList.Entry e : apps) list.addView(appRow(e, pane, otherPkg));
            });
        }, "splitx-apps").start();
    }

    private View appRow(AppList.Entry e, PaneView pane, String otherPkg) {
        Context c = getContext();
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(c, 56));
        row.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4));
        row.setClickable(true);
        row.setFocusable(true);
        PaneView otherPane = pane == navPane ? mediaPane : navPane;
        boolean current = e.component.equals(pane.component()) && e.user == pane.targetUser();
        boolean taken = e.pkg.equals(otherPkg) && e.user == otherPane.targetUser();
        row.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x40FFFFFF),
                Ui.rounded(current ? 0xFF1B3A5C : Color.TRANSPARENT, Ui.dp(c, 10), 0, 0), null));
        ImageView icon = new ImageView(c);
        icon.setImageDrawable(e.icon);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
        String suffix = e.rank < Integer.MAX_VALUE - 1 ? "  ★" : "";
        if (taken) suffix += "  (di panel lain)";
        TextView label = Ui.text(c, e.displayLabel() + suffix, 16, taken ? Ui.TEXT_DIM : Ui.TEXT);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = Ui.dp(c, 12);
        row.addView(label, lp);
        row.setOnClickListener(v -> {
            if (taken) {
                label.setText(e.label + " — sudah digunakan di panel lain. Guna \"Tukar kiri/kanan\".");
                return;
            }
            closeOverlay();
            prefs.setTarget(pane.slot, e.component, e.user);
            pane.setTarget(e.component, e.user);
        });
        return row;
    }

    private static String pkgOf(String component) {
        if (component == null) return null;
        int i = component.indexOf('/');
        return i > 0 ? component.substring(0, i) : component;
    }

    private static LinearLayout buttonRow(Context c) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        android.graphics.drawable.GradientDrawable gap = new android.graphics.drawable.GradientDrawable();
        gap.setSize(Ui.dp(c, 8), 1);
        gap.setColor(Color.TRANSPARENT);
        row.setDividerDrawable(gap);
        return row;
    }

    private View scrollRow(LinearLayout row) {
        HorizontalScrollView hs = new HorizontalScrollView(getContext());
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(getContext(), 48)));
        return hs;
    }

    private static LinearLayout.LayoutParams rowLp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(c, 10);
        return lp;
    }
}
