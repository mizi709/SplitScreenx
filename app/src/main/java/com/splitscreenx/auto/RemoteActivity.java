package com.splitscreenx.auto;

import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.splitscreenx.auto.ui.AppPicker;
import com.splitscreenx.auto.ui.LayoutDiagramView;
import com.splitscreenx.auto.ui.PaneView;
import com.splitscreenx.auto.ui.SplitLayout;
import com.splitscreenx.auto.ui.Ui;
import com.splitscreenx.auto.ui.WebPane;

/**
 * Phone remote for the car screen (for a passenger): layout drawing with tap-to-choose apps and a
 * draggable divider, pane controls, "Open in car" for the web pane and the "Send to car" tile.
 * Works live while the split screen runs in the car; otherwise changes are saved for next time.
 */
public class RemoteActivity extends Activity {

    /** Last seen car screen shape, for the drawing while the car screen is closed. */
    private static float lastAspect = 5f / 3f;

    private Prefs prefs;
    private TextView status;
    private LayoutDiagramView diagram;
    private LinearLayout paneBox;
    private Button splitAgain;
    private final Runnable liveChanged = this::refresh;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Tr.wrap(base));
    }

    private String t(int id) {
        return Tr.s(this, id);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        setTitle(t(R.string.remote_title));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Ui.BG);
        FrameLayout frame = new FrameLayout(this);
        final int maxW = Ui.dp(this, 720);
        LinearLayout root = new LinearLayout(this) {
            @Override
            protected void onMeasure(int wSpec, int hSpec) {
                int w = MeasureSpec.getSize(wSpec);
                if (w > maxW) wSpec = MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.EXACTLY);
                super.onMeasure(wSpec, hSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        root.setPadding(p, Ui.dp(this, 20), p, Ui.dp(this, 32));
        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        sv.addView(frame);
        setContentView(sv);

        root.addView(Ui.title(this, t(R.string.remote_title), 24));
        status = Ui.text(this, "", 14, Ui.TEXT_DIM);
        root.addView(status, topLp(4));

        // ---- layout drawing
        diagram = new LayoutDiagramView(this);
        diagram.setListener(new LayoutDiagramView.Listener() {
            @Override
            public void onPaneTap(int slot) {
                AppPicker.show(RemoteActivity.this, prefs, slot, e -> refresh());
            }

            @Override
            public void onDividerStart() {
                SplitLayout l = SplitLayout.live();
                if (l != null) l.beginExternalResize();
            }

            @Override
            public void onDividerMove(float navFraction) {
                SplitLayout l = SplitLayout.live();
                if (l != null) l.externalResize(navFraction);
            }

            @Override
            public void onDividerEnd(float navFraction) {
                SplitLayout l = SplitLayout.live();
                if (l != null) {
                    l.externalResize(navFraction);
                    l.endExternalResize();
                } else {
                    prefs.setNavFraction(navFraction);
                    refresh();
                }
            }
        });
        root.addView(diagram, topLp(12));
        root.addView(Ui.text(this, t(R.string.remote_hint), 12, Ui.TEXT_DIM), topLp(6));

        // ---- layout buttons
        LinearLayout row = buttonRow();
        row.addView(Ui.button(this, t(R.string.action_swap_panes), v -> {
            SplitLayout l = SplitLayout.live();
            if (l != null) l.swapSides();
            else prefs.setNavOnLeft(!prefs.navOnLeft());
            refresh();
        }));
        row.addView(Ui.button(this, t(R.string.ratio_map_third), v -> setRatio(1f / 3f)));
        row.addView(Ui.button(this, "50 / 50", v -> setRatio(0.5f)));
        row.addView(Ui.button(this, t(R.string.ratio_map_two_thirds), v -> setRatio(2f / 3f)));
        root.addView(wrapScroll(row), topLp(10));

        splitAgain = Ui.accentButton(this, t(R.string.action_split_again), v -> {
            SplitLayout l = SplitLayout.live();
            if (l != null) l.setMaximized(-1);
            refresh();
        });
        root.addView(splitAgain, topLp(8));

        // ---- per-pane controls
        paneBox = new LinearLayout(this);
        paneBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(paneBox, topLp(6));

        // ---- web pane: link / search from the phone
        LinearLayout web = card(t(R.string.web_card_title));
        LinearLayout wrow = new LinearLayout(this);
        wrow.setGravity(Gravity.CENTER_VERTICAL);
        EditText in = new EditText(this);
        in.setHint(t(R.string.web_hint));
        in.setSingleLine(true);
        in.setTextColor(Ui.TEXT);
        in.setHintTextColor(Ui.TEXT_DIM);
        in.setImeOptions(EditorInfo.IME_ACTION_GO);
        in.setOnEditorActionListener((v, actionId, ev) -> {
            sendWeb(in.getText().toString());
            return true;
        });
        wrow.addView(in, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        wrow.addView(Ui.accentButton(this, t(R.string.web_send), v -> sendWeb(in.getText().toString())));
        web.addView(wrow);
        root.addView(web, topLp(16));

        // ---- Send to car tile
        LinearLayout tile = card(t(R.string.remote_tile_title));
        tile.addView(Ui.text(this, t(R.string.remote_tile_body), 13, Ui.TEXT_DIM));
        if (Build.VERSION.SDK_INT >= 33) {
            tile.addView(Ui.accentButton(this, t(R.string.remote_tile_add), v -> requestTile()), topLp(10));
        } else {
            tile.addView(Ui.text(this, t(R.string.remote_tile_manual), 13, Ui.TEXT), topLp(8));
        }
        tile.addView(Ui.button(this, t(R.string.remote_send_now), v ->
                SendToCar.send(this, false, (msg, ok) -> {
                    toast(msg);
                    refresh();
                })), topLp(8));
        tile.addView(Ui.text(this, t(R.string.remote_send_now_hint), 12, Ui.TEXT_DIM), topLp(4));
        root.addView(tile, topLp(16));
    }

    @Override
    protected void onResume() {
        super.onResume();
        SplitLayout.addLiveListener(liveChanged);
        refresh();
    }

    @Override
    protected void onPause() {
        SplitLayout.removeLiveListener(liveChanged);
        super.onPause();
    }

    private void setRatio(float navFraction) {
        SplitLayout l = SplitLayout.live();
        if (l != null) {
            if (l.maximizedSlot() >= 0) l.setMaximized(-1);
            l.setNavFraction(navFraction);
        } else {
            prefs.setNavFraction(navFraction);
        }
        refresh();
    }

    private void sendWeb(String text) {
        if (text == null || text.trim().isEmpty()) return;
        toast(WebPane.sendFromPhone(this, text));
        refresh();
    }

    private void refresh() {
        if (isFinishing()) return;
        SplitLayout l = SplitLayout.live();
        boolean live = l != null;
        if (live && l.getWidth() > 0 && l.getHeight() > 0) lastAspect = (float) l.getWidth() / l.getHeight();
        status.setText(t(live ? R.string.remote_live : R.string.remote_offline));
        status.setTextColor(live ? Ui.OK : Ui.TEXT_DIM);

        String navComp = prefs.component(Prefs.SLOT_NAV), mediaComp = prefs.component(Prefs.SLOT_MEDIA);
        float frac = live ? l.navFraction() : prefs.navFraction();
        boolean navFirst = live ? l.isNavFirst() : prefs.navOnLeft();
        int max = live ? l.maximizedSlot() : -1;
        diagram.setState(frac, navFirst, live && l.isStacked(), max, lastAspect,
                AppList.icon(this, navComp), AppList.targetLabel(this, navComp, prefs.user(Prefs.SLOT_NAV)), t(R.string.kind_map),
                AppList.icon(this, mediaComp), AppList.targetLabel(this, mediaComp, prefs.user(Prefs.SLOT_MEDIA)), t(R.string.kind_media));
        String third = prefs.component(Prefs.SLOT_EXTRA);
        diagram.setExtra(prefs.triple(), AppList.icon(this, third),
                AppList.targetLabel(this, third, prefs.user(Prefs.SLOT_EXTRA)), t(R.string.kind_extra));
        splitAgain.setVisibility(max >= 0 ? View.VISIBLE : View.GONE);

        paneBox.removeAllViews();
        paneBox.addView(Ui.button(this, t(prefs.triple() ? R.string.enable_two : R.string.enable_three), v -> {
            SplitLayout current = SplitLayout.live();
            if (current != null) current.setTriple(!prefs.triple());
            else prefs.setTriple(!prefs.triple());
            refresh();
        }));
        paneBox.addView(paneRow(Prefs.SLOT_NAV, l));
        paneBox.addView(paneRow(Prefs.SLOT_MEDIA, l), topLp(8));
        if (prefs.triple()) paneBox.addView(paneRow(Prefs.SLOT_EXTRA, l), topLp(8));
    }

    private View paneRow(int slot, SplitLayout l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 10);
        box.setPadding(p, p, p, p);
        box.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 12), Ui.CARD_STROKE, Ui.dp(this, 1)));
        String comp = prefs.component(slot);
        TextView title = Ui.title(this, t(slot == Prefs.SLOT_NAV ? R.string.kind_map : slot == Prefs.SLOT_EXTRA ? R.string.kind_extra : R.string.kind_media) + ": "
                + AppList.targetLabel(this, comp, prefs.user(slot)), 15);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(title);

        LinearLayout row = buttonRow();
        row.addView(Ui.button(this, t(R.string.action_change_app_icon),
                v -> AppPicker.show(this, prefs, slot, e -> refresh())));
        row.addView(Ui.button(this, t(R.string.action_back), v -> withPane(slot, PaneView::sendBack)));
        row.addView(Ui.button(this, t(R.string.action_reopen_icon), v -> withPane(slot, pv -> pv.relaunch(false))));
        boolean isMax = l != null && l.maximizedSlot() == slot;
        row.addView(Ui.button(this, t(isMax ? R.string.action_split_again : R.string.action_fullscreen), v -> {
            SplitLayout live = SplitLayout.live();
            if (live == null) {
                toast(t(R.string.remote_need_car));
                return;
            }
            live.setMaximized(live.maximizedSlot() == slot ? -1 : slot);
            refresh();
        }));
        box.addView(wrapScroll(row), topLp(6));
        return box;
    }

    private void withPane(int slot, java.util.function.Consumer<PaneView> action) {
        SplitLayout l = SplitLayout.live();
        if (l == null) {
            toast(t(R.string.remote_need_car));
            return;
        }
        if (l.pane(slot) != null) action.accept(l.pane(slot));
    }

    private void requestTile() {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            StatusBarManager sbm = getSystemService(StatusBarManager.class);
            sbm.requestAddTileService(new ComponentName(this, SendToCarTile.class), t(R.string.tile_label),
                    Icon.createWithResource(this, R.drawable.ic_tile_car), getMainExecutor(), result -> {
                        // 0 = not added, 1 = already added, 2 = added, >= 1000 = error
                        L.i("Add tile result: " + result);
                        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            toast(t(R.string.remote_tile_added));
                        } else if (result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                            toast(t(R.string.remote_tile_manual));
                        }
                    });
        } catch (Throwable t) {
            L.w("requestAddTileService: " + t);
            toast(t(R.string.remote_tile_manual));
        }
    }

    // ------------------------------------------------------------------ small helpers

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 14);
        c.setPadding(p, p, p, p);
        c.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 16), Ui.CARD_STROKE, Ui.dp(this, 1)));
        c.addView(Ui.title(this, title, 16), new LinearLayout.LayoutParams(-1, -2));
        c.addView(new View(this), new LinearLayout.LayoutParams(1, Ui.dp(this, 8)));
        return c;
    }

    private LinearLayout buttonRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        android.graphics.drawable.GradientDrawable gap = new android.graphics.drawable.GradientDrawable();
        gap.setSize(Ui.dp(this, 8), 1);
        gap.setColor(0);
        row.setDividerDrawable(gap);
        return row;
    }

    private View wrapScroll(LinearLayout row) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        return hs;
    }

    private LinearLayout.LayoutParams topLp(int dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, dp);
        return lp;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
