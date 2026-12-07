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
import com.splitscreenx.auto.L;
import com.splitscreenx.auto.Prefs;
import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;
import com.splitscreenx.auto.bridge.ShellBridge;

import java.util.List;

/**
 * Root view of the split screen (used by the Android Auto CarActivity and by the phone preview).
 *
 * Landscape screens: [nav | divider | media] side by side. Portrait screens (vertical head units,
 * phones / tablets held upright): panes stacked top / bottom. Free resize by dragging the divider,
 * snap at 1/3, 1/2, 2/3; tapping the divider opens the control panel.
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
    private final int dividerSize;
    private final int gap;

    private boolean navFirst;
    private boolean stacked;
    private float navFraction;
    private int maximizedSlot = -1;
    private PaneView lastTouched;
    private View currentOverlay;
    private TextView panelStatus;
    private boolean released;

    // ------------------------------------------------------------------ live instance (phone remote, Send to car)

    private static SplitLayout live;
    private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> LIVE_LISTENERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /** The split screen currently shown in the car (or car simulation), null if none. Main thread. */
    public static SplitLayout live() {
        return live;
    }

    /** Called on the main thread whenever the live layout appears, goes, or changes. */
    public static void addLiveListener(Runnable r) {
        LIVE_LISTENERS.addIfAbsent(r);
    }

    public static void removeLiveListener(Runnable r) {
        LIVE_LISTENERS.remove(r);
    }

    private static void notifyLive() {
        for (Runnable r : LIVE_LISTENERS) {
            try {
                r.run();
            } catch (Throwable t) {
                L.w("live listener: " + t);
            }
        }
    }

    /** @param car true inside Android Auto, false for the phone preview */
    public SplitLayout(Context context, boolean car) {
        this(context, car, true);
    }

    /**
     * @param allowFast false forces standard (TextureView) rendering, e.g. inside the car
     *                  simulation, which scales the whole screen
     */
    public SplitLayout(Context context, boolean car, boolean allowFast) {
        super(context);
        prefs = new Prefs(context);
        navFirst = prefs.navOnLeft();
        navFraction = prefs.navFraction();
        dividerSize = Ui.dp(context, 22);
        gap = Ui.dp(context, 5);
        setBackgroundColor(Color.BLACK);
        setKeepScreenOn(true);
        setMotionEventSplittingEnabled(true);

        // Keeps the Shizuku bridge process alive only while a split screen exists.
        ShellBridge.get().acquire();
        navPane = new PaneView(context, Prefs.SLOT_NAV, prefs, car, allowFast);
        mediaPane = new PaneView(context, Prefs.SLOT_MEDIA, prefs, car, allowFast);
        navPane.setHost(this);
        mediaPane.setHost(this);
        lastTouched = mediaPane;
        addView(navPane);
        addView(mediaPane);

        divider = new DividerView(context);
        divider.setCallback(this);
        addView(divider);

        restoreButton = Ui.button(context, t(R.string.action_split_again), Ui.BUTTON_ACCENT, v -> setMaximized(-1));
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
        if (car) {
            live = this;
            notifyLive();
        }
    }

    private String t(int id) {
        return Tr.s(getContext(), id);
    }

    private String t(int id, Object... a) {
        return Tr.s(getContext(), id, a);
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
        if (live == this) {
            live = null;
            notifyLive();
        }
        ShellBridge.get().removeListener(this);
        navPane.release();
        mediaPane.release();
        ShellBridge.get().release();
    }

    /** Android Auto told us the car stream's frame rate: new panes render at that rate. */
    public void setHostFrameRate(int fps) {
        navPane.setHostFrameRate(fps);
        mediaPane.setHostFrameRate(fps);
    }

    /** @return true if consumed (closes overlays or sends BACK to the last touched pane). */
    public boolean handleBack() {
        if (currentOverlay != null) {
            closeOverlay();
            return true;
        }
        PaneView target = lastTouched != null ? lastTouched : mediaPane;
        if (target.handlesBack()) {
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

    private PaneView firstPane() {
        return navFirst ? navPane : mediaPane;
    }

    private PaneView secondPane() {
        return navFirst ? mediaPane : navPane;
    }

    /** @return {firstLength, dividerSize, secondLength} along the split axis (ignores maximize). */
    private int[] computeSplit(int length) {
        int usable = Math.max(0, length - dividerSize);
        float firstFrac = navFirst ? navFraction : 1f - navFraction;
        int first = Math.round(usable * firstFrac);
        return new int[]{first, dividerSize, usable - first};
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int fullW = MeasureSpec.getSize(widthMeasureSpec);
        int fullH = MeasureSpec.getSize(heightMeasureSpec);
        setMeasuredDimension(fullW, fullH);
        boolean nowStacked = fullH > fullW * 1.05f;
        if (nowStacked != stacked) {
            stacked = nowStacked;
            divider.setStacked(stacked);
        }
        int w = Math.max(0, fullW - 2 * gap), h = Math.max(0, fullH - 2 * gap);
        int[] r = computeSplit(stacked ? h : w);
        // density reference = the cross-axis length, identical for both panes and unaffected by the divider
        int ref = stacked ? w : h;
        navPane.setDensityReference(ref);
        mediaPane.setDensityReference(ref);
        PaneView first = firstPane(), second = secondPane();
        if (maximizedSlot >= 0) {
            PaneView max = maximizedSlot == Prefs.SLOT_NAV ? navPane : mediaPane;
            PaneView other = max == navPane ? mediaPane : navPane;
            measureExact(max, w, h);
            int len = other == first ? r[0] : r[2];
            measureExact(other, stacked ? w : len, stacked ? len : h);
        } else {
            measureExact(first, stacked ? w : r[0], stacked ? r[0] : h);
            measureExact(second, stacked ? w : r[2], stacked ? r[2] : h);
        }
        if (stacked) measureExact(divider, fullW, Math.max(1, r[1]));
        else measureExact(divider, Math.max(1, r[1]), fullH);
        restoreButton.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(Ui.dp(getContext(), 44), MeasureSpec.EXACTLY));
        measureExact(overlayLayer, fullW, fullH);
    }

    private static void measureExact(View v, int w, int h) {
        v.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0, h), MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int fullW = r - l, fullH = b - t;
        int g = gap;
        int w = Math.max(0, fullW - 2 * g), h = Math.max(0, fullH - 2 * g);
        int[] s = computeSplit(stacked ? h : w);
        int a = s[0], dv = s[1];
        PaneView first = firstPane(), second = secondPane();
        if (maximizedSlot >= 0) {
            PaneView max = maximizedSlot == Prefs.SLOT_NAV ? navPane : mediaPane;
            PaneView other = max == navPane ? mediaPane : navPane;
            // the other pane keeps its normal bounds (no resize) but is INVISIBLE: no drawing, no touch
            if (other == first) layoutFirst(other, g, a, w, h);
            else layoutSecond(other, g, a, dv, w, h);
            max.layout(g, g, g + w, g + h);
            divider.layout(0, 0, 0, 0);
            int bw = restoreButton.getMeasuredWidth();
            int margin = Ui.dp(getContext(), 8);
            restoreButton.layout((fullW - bw) / 2, margin + g, (fullW + bw) / 2, margin + g + restoreButton.getMeasuredHeight());
        } else {
            layoutFirst(first, g, a, w, h);
            if (stacked) divider.layout(0, g + a, fullW, g + a + dv);
            else divider.layout(g + a, 0, g + a + dv, fullH);
            layoutSecond(second, g, a, dv, w, h);
            restoreButton.layout(0, 0, 0, 0);
        }
        overlayLayer.layout(0, 0, fullW, fullH);
    }

    private void layoutFirst(View v, int g, int a, int w, int h) {
        if (stacked) v.layout(g, g, g + w, g + a);
        else v.layout(g, g, g + a, g + h);
    }

    private void layoutSecond(View v, int g, int a, int dv, int w, int h) {
        if (stacked) v.layout(g, g + a + dv, g + w, g + h);
        else v.layout(g + a + dv, g, g + w, g + h);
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
        notifyLive();
    }

    public void swapSides() {
        navFirst = !navFirst;
        prefs.setNavOnLeft(navFirst);
        requestLayout();
        notifyLive();
    }

    public void setNavFraction(float f) {
        navFraction = Prefs.clamp(f);
        prefs.setNavFraction(navFraction);
        requestLayout();
        notifyLive();
    }

    // ------------------------------------------------------------------ remote API (phone remote, tile)

    public float navFraction() {
        return navFraction;
    }

    public boolean isNavFirst() {
        return navFirst;
    }

    public boolean isStacked() {
        return stacked;
    }

    public int maximizedSlot() {
        return maximizedSlot;
    }

    public PaneView pane(int slot) {
        return slot == Prefs.SLOT_NAV ? navPane : mediaPane;
    }

    /** Divider dragged on the phone remote: same behaviour as dragging it on the car screen. */
    public void beginExternalResize() {
        if (maximizedSlot >= 0) setMaximized(-1);
        onDividerDragStart();
    }

    public void externalResize(float navFrac) {
        navFraction = Prefs.clamp(navFrac);
        requestLayout();
    }

    public void endExternalResize() {
        onDividerDragEnd();
    }

    /**
     * Shows an app in a pane.
     *
     * @param moveExisting take over its running task (Send to car: same video / route)
     */
    public void setPaneTarget(int slot, String comp, int user, boolean moveExisting) {
        prefs.setTarget(slot, comp, user);
        if (maximizedSlot >= 0 && maximizedSlot != slot) setMaximized(-1);
        pane(slot).setTarget(comp, user, moveExisting);
        notifyLive();
    }

    // ------------------------------------------------------------------ divider

    @Override
    public void onDividerDragStart() {
        navPane.beginResize();
        mediaPane.beginResize();
    }

    @Override
    public void onDividerDrag(float pos) {
        int length = stacked ? getHeight() : getWidth();
        int usable = length - 2 * gap - dividerSize;
        if (usable <= 0) return;
        float firstFrac = (pos - gap - dividerSize / 2f) / usable;
        for (float s : SNAPS) if (Math.abs(firstFrac - s) < SNAP_DIST) firstFrac = s;
        navFraction = Prefs.clamp(navFirst ? firstFrac : 1f - firstFrac);
        requestLayout();
    }

    @Override
    public void onDividerDragEnd() {
        prefs.setNavFraction(navFraction);
        navPane.endResize();
        mediaPane.endResize();
        notifyLive();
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
        panelStatus.setText("Shizuku: " + ShellBridge.describe(getContext(), st));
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
        header.addView(Ui.button(c, t(R.string.action_close), v -> closeOverlay()));
        box.addView(header);

        panelStatus = Ui.text(c, "", 13, Ui.TEXT_DIM);
        updatePanelStatus();
        box.addView(panelStatus);

        box.addView(paneRow(firstPane(), t(stacked ? R.string.side_top : R.string.side_left)), rowLp(c));
        box.addView(paneRow(secondPane(), t(stacked ? R.string.side_bottom : R.string.side_right)), rowLp(c));

        LinearLayout layoutRow = buttonRow(c);
        layoutRow.addView(Ui.button(c, t(R.string.action_swap_panes), v -> {
            swapSides();
            closeOverlay();
        }));
        layoutRow.addView(Ui.button(c, t(R.string.ratio_map_third), v -> {
            setMaximized(-1);
            setNavFraction(1f / 3f);
            closeOverlay();
        }));
        layoutRow.addView(Ui.button(c, "50 / 50", v -> {
            setMaximized(-1);
            setNavFraction(0.5f);
            closeOverlay();
        }));
        layoutRow.addView(Ui.button(c, t(R.string.ratio_map_two_thirds), v -> {
            setMaximized(-1);
            setNavFraction(2f / 3f);
            closeOverlay();
        }));
        if (maximizedSlot >= 0) {
            layoutRow.addView(Ui.accentButton(c, t(R.string.action_split_again), v -> {
                setMaximized(-1);
                closeOverlay();
            }));
        }
        box.addView(scrollRow(layoutRow), rowLp(c));

        box.addView(Ui.text(c, t(R.string.panel_hint), 12, Ui.TEXT_DIM), rowLp(c));

        ScrollView sv = new ScrollView(c);
        sv.addView(box);
        sv.setBackground(Ui.rounded(Ui.CARD, Ui.dp(c, 18), Ui.CARD_STROKE, Ui.dp(c, 1)));
        showOverlay(sv, 760);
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
        String kind = t(pane.slot == Prefs.SLOT_NAV ? R.string.kind_map : R.string.kind_media);
        TextView name = Ui.title(c, side + " · " + kind + ": " + pane.label(), 15);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1f);
        nlp.leftMargin = Ui.dp(c, 8);
        title.addView(name, nlp);
        row.addView(title);

        LinearLayout buttons = buttonRow(c);
        buttons.addView(Ui.button(c, t(R.string.action_back), v -> {
            pane.sendBack();
            closeOverlay();
        }));
        buttons.addView(Ui.button(c, t(R.string.action_change_app_icon), v -> showAppPicker(pane)));
        buttons.addView(Ui.button(c, t(R.string.action_reopen_icon), v -> {
            pane.relaunch(false);
            closeOverlay();
        }));
        buttons.addView(Ui.button(c, t(R.string.action_force_start), v -> {
            pane.relaunch(true);
            closeOverlay();
        }));
        boolean testing = pane.isTestPattern();
        buttons.addView(Ui.button(c, t(testing ? R.string.action_back_to_app : R.string.action_video_test), v -> {
            if (testing) pane.restoreSavedApp();
            else pane.runVideoTest();
            closeOverlay();
        }));
        boolean isMax = maximizedSlot == pane.slot;
        buttons.addView(Ui.button(c, t(isMax ? R.string.action_split_again : R.string.action_fullscreen), v -> {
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
        String kind = t(pane.slot == Prefs.SLOT_NAV ? R.string.picker_for_map : R.string.picker_for_media);
        header.addView(Ui.title(c, kind, 17), new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(Ui.button(c, "✕", v -> closeOverlay()));
        box.addView(header);

        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(Ui.text(c, t(R.string.loading_apps), 14, Ui.TEXT_DIM));
        ScrollView sv = new ScrollView(c);
        sv.addView(list);
        int maxH = (int) (getHeight() * 0.72f);
        box.addView(sv, new LinearLayout.LayoutParams(-1, Math.max(Ui.dp(c, 160), maxH)));
        box.setBackground(Ui.rounded(Ui.CARD, Ui.dp(c, 18), Ui.CARD_STROKE, Ui.dp(c, 1)));
        showOverlay(box, 640);

        final View token = currentOverlay;
        new Thread(() -> {
            List<AppList.Entry> apps = AppList.load(c, pane.slot);
            main.post(() -> {
                if (currentOverlay != token) return;
                list.removeAllViews();
                if (apps.isEmpty()) list.addView(Ui.text(c, t(R.string.no_apps_found), 14, Ui.TEXT_DIM));
                for (AppList.Entry e : apps) list.addView(appRow(e, pane));
            });
        }, "splitx-apps").start();
    }

    private View appRow(AppList.Entry e, PaneView pane) {
        Context c = getContext();
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Ui.dp(c, 56));
        row.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8), Ui.dp(c, 4));
        row.setClickable(true);
        row.setFocusable(true);
        PaneView otherPane = pane == navPane ? mediaPane : navPane;
        boolean current = e.component.equals(pane.component()) && e.user == pane.targetUser();
        boolean taken = e.pkg.equals(pkgOf(otherPane.component())) && e.user == otherPane.targetUser();
        row.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x40FFFFFF),
                Ui.rounded(current ? 0xFF1B3A5C : Color.TRANSPARENT, Ui.dp(c, 10), 0, 0), null));
        ImageView icon = new ImageView(c);
        icon.setImageDrawable(e.icon);
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
        String suffix = e.suggested() ? "  ★" : "";
        if (taken) suffix += "  " + t(R.string.picker_in_other_pane);
        if (e.carOnlyVideo() && pane.slot == Prefs.SLOT_MEDIA) suffix += "  " + t(R.string.picker_car_only_video);
        TextView label = Ui.text(c, e.displayLabel(c) + suffix, 16, taken ? Ui.TEXT_DIM : Ui.TEXT);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
        lp.leftMargin = Ui.dp(c, 12);
        row.addView(label, lp);
        row.setOnClickListener(v -> {
            if (taken) {
                label.setText(t(R.string.picker_taken, e.label));
                return;
            }
            closeOverlay();
            prefs.setTarget(pane.slot, e.component, e.user);
            pane.setTarget(e.component, e.user);
            notifyLive();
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
        android.graphics.drawable.GradientDrawable gapDrawable = new android.graphics.drawable.GradientDrawable();
        gapDrawable.setSize(Ui.dp(c, 8), 1);
        gapDrawable.setColor(Color.TRANSPARENT);
        row.setDividerDrawable(gapDrawable);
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
