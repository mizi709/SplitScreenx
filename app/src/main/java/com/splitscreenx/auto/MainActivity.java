package com.splitscreenx.auto;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.splitscreenx.auto.bridge.ISplitService;
import com.splitscreenx.auto.sim.CarProfile;
import com.splitscreenx.auto.bridge.ShellBridge;
import com.splitscreenx.auto.ui.Ui;


/** Phone-side setup screen: Shizuku status, app selection, layout & performance, guide, diagnostics. */
public class MainActivity extends Activity implements ShellBridge.Listener {

    private static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    private static final String GEARHEAD_PKG = "com.google.android.projection.gearhead";
    private static final String STORE = "com.android.vending";
    private static final int REQ_PICK_APK = 4401;
    private static final int PACKAGE_SOURCE_STORE = 2;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private TextView statusText;
    private TextView thermalText;
    private LinearLayout statusButtons;
    private LinearLayout appsBox;
    private TextView installerText;
    private TextView logText;
    private boolean installerIsStore = true;
    private boolean storePromptShown;
    /** APK picked while the bridge was not connected yet (e.g. HyperOS killed us behind the picker). */
    private android.net.Uri pendingUpdateUri;
    private boolean checkingInstall;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(Tr.wrap(base));
    }

    private String t(int id) {
        return Tr.s(this, id);
    }

    private String t(int id, Object... a) {
        return Tr.s(this, id, a);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Ui.BG);
        // Tablets / landscape: keep a readable column instead of stretching across the screen.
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
        root.setPadding(p, Ui.dp(this, 24), p, Ui.dp(this, 32));
        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        sv.addView(frame);
        setContentView(sv);

        root.addView(Ui.title(this, "SplitScreenX", 26));
        root.addView(Ui.text(this, t(R.string.main_subtitle), 14, Ui.TEXT_DIM));
        root.addView(buildLanguageRow(), topLp(10));

        root.addView(buildStatusCard(), cardLp());
        root.addView(buildAppsCard(), cardLp());
        root.addView(buildLayoutCard(), cardLp());
        root.addView(buildTestCard(), cardLp());
        root.addView(buildGuideCard(), cardLp());
        root.addView(buildLogCard(), cardLp());
        handleShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShare(intent);
    }

    /** Text / link shared from another app (e.g. YouTube → Share → SplitScreenX). */
    private void handleShare(Intent i) {
        if (i == null || !Intent.ACTION_SEND.equals(i.getAction())) return;
        CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        i.setAction(null); // not again on recreation
        if (text != null && text.length() > 0) {
            L.i("Shared to the web pane: " + text);
            sendToWeb(text.toString());
        }
    }

    /** Android user of a clone chosen for a pane (Dual apps / work profile), or -1. */
    private int cloneUser() {
        int me = android.os.Process.myUid() / 100000;
        for (int s = 0; s < prefs.count(); s++) {
            int u = prefs.user(s);
            if (u >= 0 && u != me) return u;
        }
        return -1;
    }

    /**
     * Waze & co. switch their phone UI (turn list instead of map) while they see the Android Auto
     * connection. A clone profile may still see it through its own copy of Android Auto: show what
     * each user sees and offer to remove / restore Android Auto in the clone profile only.
     */
    private void showCloneAutoDialog() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            toast(ShellBridge.describe(this, ShellBridge.get().state()));
            return;
        }
        int user = cloneUser();
        if (user <= 0) {
            toast(t(R.string.clone_none));
            return;
        }
        toast(t(R.string.clone_checking));
        ShellBridge.IO.execute(() -> {
            String mainState, cloneState;
            try {
                mainState = s.carConnection(0);
                cloneState = s.carConnection(user);
            } catch (Exception e) {
                mainState = cloneState = "ERR:" + e;
            }
            final String a = mainState, b = cloneState;
            main.post(() -> {
                if (isFinishing()) return;
                boolean present = !b.contains("aa=absent");
                new AlertDialog.Builder(this)
                        .setTitle(t(R.string.clone_auto_title))
                        .setMessage(t(R.string.clone_auto_body, a, user, b))
                        .setPositiveButton(t(present ? R.string.clone_auto_remove : R.string.clone_auto_restore),
                                (d, w) -> setCloneAuto(s, user, !present))
                        .setNegativeButton(t(R.string.action_close), null)
                        .show();
            });
        });
    }

    private void setCloneAuto(ISplitService s, int user, boolean present) {
        ShellBridge.IO.execute(() -> {
            String r;
            try {
                r = s.setAutoForUser(user, present);
            } catch (Exception e) {
                r = "ERR:" + e;
            }
            L.i("Android Auto in profile " + user + " present=" + present + ": " + r);
            final String res = r;
            main.post(() -> toast(t(res.startsWith("OK") ? R.string.clone_auto_done : R.string.clone_auto_failed, res)));
        });
    }

    private void sendToWeb(String text) {
        if (text == null || text.trim().isEmpty()) return;
        String msg = com.splitscreenx.auto.ui.WebPane.sendFromPhone(this, text);
        refreshApps();
        toast(msg);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ShellBridge.get().addListener(this);
        ShellBridge.get().start();
        ShellBridge.get().acquire();
        refreshStatus();
        refreshApps();
        refreshInstaller();
        refreshLog();
        if (!prefs.disclaimerAccepted()) showDisclaimer();
        checkPendingInstall();
    }

    @Override
    protected void onPause() {
        ShellBridge.get().removeListener(this);
        ShellBridge.get().release();
        super.onPause();
    }

    @Override
    public void onBridgeStateChanged(ShellBridge.State state) {
        refreshStatus();
        if (state == ShellBridge.State.READY) {
            AppList.invalidate(); // clones become listable once the bridge is up
            if (pendingUpdateUri != null) {
                android.net.Uri u = pendingUpdateUri;
                pendingUpdateUri = null;
                startUpdate(u);
            }
            checkPendingInstall();
            maybePromptStoreInstall();
        }
    }

    // ------------------------------------------------------------------ language

    private View buildLanguageRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(Ui.text(this, t(R.string.language) + "  ", 14, Ui.TEXT_DIM));
        String cur = prefs.language();
        String[][] options = {
                {Prefs.LANG_AUTO, t(R.string.language_auto)},
                {Prefs.LANG_MS, "Bahasa Melayu"},
                {Prefs.LANG_EN, "English"}};
        LinearLayout buttons = buttonRow();
        for (String[] o : options) {
            boolean sel = o[0].equals(cur);
            buttons.addView(sel ? Ui.accentButton(this, "✓ " + o[1], null) : Ui.button(this, o[1], v -> {
                prefs.setLanguage(o[0]);
                recreate();
            }));
        }
        row.addView(wrapScroll(buttons));
        return row;
    }

    // ------------------------------------------------------------------ disclaimer

    private void showDisclaimer() {
        new AlertDialog.Builder(this)
                .setTitle(t(R.string.disclaimer_title))
                .setMessage(t(R.string.disclaimer_body))
                .setCancelable(false)
                .setPositiveButton(t(R.string.disclaimer_accept), (d, w) -> {
                    prefs.setDisclaimerAccepted();
                    maybePromptStoreInstall();
                })
                .setNegativeButton(t(R.string.action_exit), (d, w) -> finish())
                .show();
    }

    // ------------------------------------------------------------------ status

    private View buildStatusCard() {
        LinearLayout c = card(t(R.string.card_status));
        statusText = Ui.text(this, "", 15, Ui.TEXT);
        c.addView(statusText);
        thermalText = Ui.text(this, "", 13, Ui.TEXT_DIM);
        c.addView(thermalText, topLp(4));
        statusButtons = buttonRow();
        c.addView(wrapScroll(statusButtons), topLp(10));
        installerText = Ui.text(this, "", 13, Ui.TEXT_DIM);
        c.addView(installerText, topLp(10));
        return c;
    }

    private void refreshStatus() {
        ShellBridge b = ShellBridge.get();
        ShellBridge.State st = b.state();
        boolean installed = isInstalled(SHIZUKU_PKG);
        String text;
        if (st == ShellBridge.State.READY) {
            text = t(R.string.status_ready, b.serviceInfo());
        } else if (st == ShellBridge.State.NO_SHIZUKU && !installed) {
            text = "✗ " + t(R.string.status_shizuku_missing);
        } else {
            text = (st == ShellBridge.State.CONNECTING ? "… " : st == ShellBridge.State.IDLE ? "✓ " : "✗ ")
                    + ShellBridge.describe(this, st);
        }
        statusText.setText(text);
        statusText.setTextColor(st == ShellBridge.State.READY || st == ShellBridge.State.IDLE ? Ui.OK
                : st == ShellBridge.State.CONNECTING ? Ui.WARN : Ui.ERROR);

        int thermal = Thermal.status(this);
        thermalText.setText(t(R.string.thermal_label, t(Thermal.labelRes(thermal))));
        thermalText.setTextColor(thermal >= android.os.PowerManager.THERMAL_STATUS_MODERATE ? Ui.WARN : Ui.TEXT_DIM);

        statusButtons.removeAllViews();
        if (st == ShellBridge.State.NEED_PERMISSION) {
            statusButtons.addView(Ui.accentButton(this, t(R.string.action_grant_permission), v -> b.requestPermission()));
        }
        if (installed) statusButtons.addView(Ui.button(this, t(R.string.action_open_shizuku), v -> openApp(SHIZUKU_PKG)));
        if (st == ShellBridge.State.READY) {
            statusButtons.addView(Ui.button(this, t(R.string.action_reinstall_store), v -> reinstallAsStore()));
            statusButtons.addView(Ui.button(this, t(R.string.action_update_from_apk), v -> pickUpdateApk()));
        }
        statusButtons.addView(Ui.button(this, t(R.string.action_recheck), v -> {
            b.evaluate();
            refreshStatus();
        }));
    }

    @SuppressWarnings("deprecation")
    private void refreshInstaller() {
        StringBuilder sb = new StringBuilder(t(R.string.installer_header)).append('\n');
        boolean allStore = true;
        String installer = null;
        try {
            PackageManager pm = getPackageManager();
            if (Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo info = pm.getInstallSourceInfo(getPackageName());
                installer = info.getInstallingPackageName();
                allStore &= line(sb, t(R.string.installer_installer), installer);
                allStore &= line(sb, t(R.string.installer_initiating), info.getInitiatingPackageName());
                line(sb, t(R.string.installer_originating), info.getOriginatingPackageName());
                if (Build.VERSION.SDK_INT >= 33) {
                    int src = info.getPackageSource();
                    boolean store = src == PACKAGE_SOURCE_STORE;
                    sb.append(store ? "✓ " : "• ").append(t(R.string.installer_source)).append(": ").append(src)
                            .append(store ? " (STORE)" : "").append('\n');
                }
                if (Build.VERSION.SDK_INT >= 34) line(sb, t(R.string.installer_update_owner), info.getUpdateOwnerPackageName());
            } else {
                installer = pm.getInstallerPackageName(getPackageName());
                allStore &= line(sb, t(R.string.installer_installer), installer);
            }
        } catch (Exception e) {
            sb.append("(").append(e).append(")\n");
        }
        boolean play = STORE.equals(installer);
        sb.append(play ? (allStore ? t(R.string.installer_ok) : t(R.string.installer_ok_partial))
                : t(R.string.installer_not_store));
        sb.append('\n').append(t(isInstalled(GEARHEAD_PKG) ? R.string.aa_installed : R.string.aa_missing));
        installerText.setText(sb.toString());
        installerText.setTextColor(play ? Ui.TEXT_DIM : Ui.WARN);
        installerIsStore = play;
        maybePromptStoreInstall();
    }

    /** @return true if the value is the Play Store */
    private boolean line(StringBuilder sb, String name, String value) {
        boolean store = STORE.equals(value);
        sb.append(store ? "✓ " : "• ").append(name).append(": ").append(value == null ? t(R.string.none) : value).append('\n');
        return store;
    }

    /** A normal (file manager) install hides the app from Android Auto: offer the fix once per version. */
    private void maybePromptStoreInstall() {
        if (installerIsStore || storePromptShown || isFinishing() || !prefs.disclaimerAccepted()) return;
        if (ShellBridge.get().state() != ShellBridge.State.READY) return;
        String key = "store_prompt_" + BuildConfig.VERSION_CODE;
        if (prefs.flag(key)) return;
        storePromptShown = true;
        prefs.setFlag(key);
        new AlertDialog.Builder(this)
                .setTitle(t(R.string.store_prompt_title))
                .setMessage(t(R.string.store_prompt_body))
                .setPositiveButton(t(R.string.action_fix_now), (d, w) -> reinstallAsStore())
                .setNegativeButton(t(R.string.action_later), null)
                .show();
    }

    private void reinstallAsStore() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            toast(ShellBridge.describe(this, ShellBridge.get().state()));
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(t(R.string.reinstall_title))
                .setMessage(t(R.string.reinstall_body))
                .setPositiveButton(t(R.string.action_continue), (d, w) -> {
                    String apk = getApplicationInfo().sourceDir;
                    L.i("Reinstall as store: " + apk);
                    toast(t(R.string.reinstalling));
                    ShellBridge.IO.execute(() -> {
                        String r;
                        try {
                            r = s.reinstallAsStore(getPackageName(), apk);
                        } catch (Exception e) {
                            r = "ERR:" + e;
                        }
                        final String res = r;
                        L.i("Reinstall: " + res);
                        main.post(() -> onInstallStarted(res));
                    });
                })
                .setNegativeButton(t(R.string.action_cancel), null)
                .show();
    }

    private void pickUpdateApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.android.package-archive");
        try {
            startActivityForResult(i, REQ_PICK_APK);
        } catch (Exception e) {
            i.setType("*/*");
            try {
                startActivityForResult(i, REQ_PICK_APK);
            } catch (Exception e2) {
                toast(String.valueOf(e2));
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_APK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        if (ShellBridge.get().service() == null) {
            // The picker can outlive our process on aggressive ROMs: wait for the bridge, do not drop it.
            pendingUpdateUri = uri;
            toast(t(R.string.update_waiting_bridge));
            ShellBridge.get().evaluate();
            return;
        }
        startUpdate(uri);
    }

    private void startUpdate(final android.net.Uri uri) {
        final ISplitService s = ShellBridge.get().service();
        if (s == null) {
            pendingUpdateUri = uri;
            return;
        }
        toast(t(R.string.checking_apk));
        ShellBridge.IO.execute(() -> {
            String res;
            java.io.File tmp = new java.io.File(getCacheDir(), "update.apk");
            try {
                try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                    if (in == null) throw new java.io.IOException("no input");
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(tmp.getPath(), 0);
                if (pi == null || !getPackageName().equals(pi.packageName)) {
                    res = "MSG:" + t(R.string.apk_not_ours, pi != null ? pi.packageName : "?");
                } else if (versionCodeOf(pi) < BuildConfig.VERSION_CODE) {
                    res = "MSG:" + t(R.string.apk_older, pi.versionName, BuildConfig.VERSION_NAME);
                } else {
                    L.i("Installing update " + pi.versionName + " as Play Store (detached)");
                    try (android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(tmp,
                            android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                        res = s.installApk(pfd, tmp.length());
                    }
                }
            } catch (Exception e) {
                res = "ERR:" + e;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
            final String r = res;
            L.i("Update: " + r);
            main.post(() -> onInstallStarted(r));
        });
    }

    @SuppressWarnings("deprecation")
    private static long versionCodeOf(android.content.pm.PackageInfo pi) {
        return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
    }

    /** Result of handing an install to the bridge (the install itself continues in the background). */
    private void onInstallStarted(String res) {
        if (isFinishing()) return;
        if (res != null && res.startsWith("OK")) {
            prefs.setPendingInstallAt(System.currentTimeMillis());
            new AlertDialog.Builder(this)
                    .setTitle(t(R.string.update_started_title))
                    .setMessage(t(R.string.update_started_body))
                    .setPositiveButton("OK", null)
                    .show();
        } else {
            String msg = res != null && res.startsWith("MSG:") ? res.substring(4) : t(R.string.update_failed, res);
            new AlertDialog.Builder(this).setTitle(t(R.string.update_title)).setMessage(msg)
                    .setPositiveButton("OK", null).show();
        }
    }

    /** After the app was reopened by the installer (or by hand): report success or the failure log. */
    private void checkPendingInstall() {
        long at = prefs.pendingInstallAt();
        if (at == 0 || checkingInstall) return;
        ISplitService s = ShellBridge.get().service();
        if (s == null) return; // runs again on READY
        checkingInstall = true;
        ShellBridge.IO.execute(() -> {
            String log;
            try {
                log = s.installResult();
            } catch (Exception e) {
                log = null;
            }
            final String l = log;
            main.post(() -> {
                checkingInstall = false;
                if (l == null || isFinishing()) return;
                if (l.startsWith("RUNNING")) {
                    toast(t(R.string.update_running));
                    return;
                }
                if (l.isEmpty()) {
                    // no log left: fine if it is old, otherwise keep waiting for it
                    if (System.currentTimeMillis() - at > 10 * 60_000) prefs.setPendingInstallAt(0);
                    return;
                }
                prefs.setPendingInstallAt(0);
                L.i("Install log: " + l.replace('\n', ' '));
                boolean ok = l.contains("result=ok");
                new AlertDialog.Builder(this)
                        .setTitle(t(R.string.update_title))
                        .setMessage(ok ? t(R.string.update_done, BuildConfig.VERSION_NAME)
                                : t(R.string.update_failed_log, l.trim()))
                        .setPositiveButton("OK", null)
                        .show();
                refreshInstaller();
            });
        });
    }

    // ------------------------------------------------------------------ apps

    private void wazeDestination() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(t(R.string.nav_hint));
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(t(R.string.nav_waze))
                .setView(input).setMessage(t(R.string.nav_help))
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(t(R.string.nav_external), null)
                .setPositiveButton(t(R.string.nav_panel), null).create();
        dialog.show();
        for (int button : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL}) {
            dialog.getButton(button).setOnClickListener(v -> {
                String value = input.getText().toString().trim();
                String pair = MapCenter.parse(value);
                if (value.isEmpty() || value.length() > 256 || (pair == null && value.matches("[0-9.,+ -]+"))) {
                    input.setError(t(R.string.nav_hint));
                    return;
                }
                boolean panel = button == AlertDialog.BUTTON_POSITIVE;
                com.splitscreenx.auto.ui.SplitLayout live = com.splitscreenx.auto.ui.SplitLayout.live();
                com.splitscreenx.auto.ui.PaneView nav = live == null ? null : live.pane(Prefs.SLOT_NAV);
                if (panel) {
                    if (nav == null) { toast(t(R.string.nav_unavailable)); return; }
                    String geo = pair != null ? "geo:" + pair :
                            "geo:0,0?q=" + android.net.Uri.encode(value).replace("%20", "+");
                    if (nav.navigateWaze(geo)) {
                        dialog.dismiss();
                        return;
                    }
                    if (nav.wazeDisplay() <= 0) { toast(t(R.string.nav_unavailable)); return; }
                }
                android.net.Uri uri = android.net.Uri.parse("https://www.waze.com/ul").buildUpon()
                        .appendQueryParameter(pair == null ? "q" : "ll", pair == null ? value : pair)
                        .appendQueryParameter("navigate", "yes").appendQueryParameter("utm_source", getPackageName()).build();
                Intent intent = new Intent(Intent.ACTION_VIEW, uri).setPackage("com.waze")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    if (panel) startActivity(intent, android.app.ActivityOptions.makeBasic()
                            .setLaunchDisplayId(nav.wazeDisplay()).toBundle());
                    else startActivity(intent);
                    dialog.dismiss();
                } catch (RuntimeException e) {
                    L.w("Waze intent: " + e.getClass().getSimpleName());
                    toast(t(R.string.nav_unavailable));
                }
            });
        }
    }

    private View buildAppsCard() {
        LinearLayout c = card(t(R.string.card_apps));
        // phone remote for the car screen (passenger): layout diagram, apps, divider, Send to car
        c.addView(Ui.accentButton(this, t(R.string.remote_open), v -> startActivity(new Intent(this, RemoteActivity.class))),
                new LinearLayout.LayoutParams(-1, -2));
        TextView rh = Ui.text(this, t(R.string.remote_open_hint), 12, Ui.TEXT_DIM);
        c.addView(rh, topLp(4));
        appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(appsBox, topLp(12));
        c.addView(Ui.button(this, "Waze + YT Auto · Car Surface β", v -> {
            if (getPackageManager().getLaunchIntentForPackage("com.waze") == null ||
                    getPackageManager().getLaunchIntentForPackage("dev.begati.youtubeauto") == null) {
                toast(t(R.string.surface_missing));
                return;
            }
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Car Surface β")
                    .setMessage(t(R.string.surface_info))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        com.splitscreenx.auto.ui.SplitLayout live = com.splitscreenx.auto.ui.SplitLayout.live();
                        if (live != null) {
                            live.setTriple(false);
                            live.setMaximized(-1);
                        }
                        prefs.setTriple(false);
                        prefs.setTarget(0, AppList.WAZE_SURFACE, -1);
                        prefs.setTarget(1, AppList.YT_SURFACE, -1);
                        if (live != null) {
                            live.setPaneTarget(0, AppList.WAZE_SURFACE, -1, false);
                            live.setPaneTarget(1, AppList.YT_SURFACE, -1, false);
                        }
                        refreshApps();
                    }).show();
        }), topLp(8));
        c.addView(Ui.button(this, t(R.string.nav_waze), v -> wazeDestination()), topLp(6));
        c.addView(Ui.text(this, t(R.string.apps_clone_hint), 12, Ui.TEXT_DIM), topLp(8));
        c.addView(Ui.button(this, t(R.string.clone_auto_button), v -> showCloneAutoDialog()), topLp(6));

        // remote for the YouTube / Web pane (typing on the car screen is not practical)
        c.addView(Ui.title(this, t(R.string.web_card_title), 15), topLp(14));
        c.addView(Ui.text(this, t(R.string.web_note), 12, Ui.TEXT_DIM), topLp(4));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        EditText in = new EditText(this);
        in.setHint(t(R.string.web_hint));
        in.setSingleLine(true);
        in.setTextColor(Ui.TEXT);
        in.setHintTextColor(Ui.TEXT_DIM);
        in.setImeOptions(EditorInfo.IME_ACTION_GO);
        in.setOnEditorActionListener((v, actionId, ev) -> {
            sendToWeb(in.getText().toString());
            return true;
        });
        row.addView(in, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(Ui.accentButton(this, t(R.string.web_send), v -> sendToWeb(in.getText().toString())));
        c.addView(row, topLp(6));
        return c;
    }

    private void refreshApps() {
        appsBox.removeAllViews();
        appsBox.addView(toggle(t(R.string.opt_three), prefs.triple(), enabled -> {
            com.splitscreenx.auto.ui.SplitLayout live = com.splitscreenx.auto.ui.SplitLayout.live();
            if (live != null) live.setTriple(enabled);
            else prefs.setTriple(enabled);
            refreshApps();
        }));
        appsBox.addView(appRow(Prefs.SLOT_NAV, t(R.string.pane_nav_title)));
        appsBox.addView(appRow(Prefs.SLOT_MEDIA, t(R.string.pane_media_title)), topLp(8));
        if (prefs.triple()) appsBox.addView(appRow(Prefs.SLOT_EXTRA, t(R.string.kind_extra)), topLp(8));
    }

    private View appRow(int slot, String title) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        row.setBackground(Ui.rounded(Ui.BG, Ui.dp(this, 12), Ui.CARD_STROKE, Ui.dp(this, 1)));
        String comp = prefs.component(slot);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(AppList.icon(this, comp));
        row.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(Ui.text(this, title, 12, Ui.TEXT_DIM));
        TextView name = Ui.title(this, AppList.targetLabel(this, comp, prefs.user(slot)), 16);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = Ui.dp(this, 12);
        row.addView(texts, tlp);
        row.addView(Ui.button(this, t(R.string.action_change), v -> pickApp(slot)));
        return row;
    }

    private void pickApp(int slot) {
        com.splitscreenx.auto.ui.AppPicker.show(this, prefs, slot, e -> refreshApps());
    }

    // ------------------------------------------------------------------ layout & performance

    private View buildLayoutCard() {
        LinearLayout c = card(t(R.string.card_layout));
        c.addView(Ui.text(this, t(R.string.perf_title), 15, Ui.TEXT));
        RadioGroup rg = new RadioGroup(this);
        int[] labels = {R.string.perf_eco, R.string.perf_balanced, R.string.perf_max};
        for (int i = 0; i < labels.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(1000 + i);
            rb.setText(t(labels[i]));
            rb.setTextColor(Ui.TEXT);
            rb.setTextSize(14);
            rg.addView(rb);
        }
        rg.check(1000 + prefs.perfMode());
        rg.setOnCheckedChangeListener((g, id) -> prefs.setPerfMode(id - 1000));
        c.addView(rg, topLp(2));
        c.addView(toggle(t(R.string.opt_auto_eco), prefs.autoEco(), prefs::setAutoEco), topLp(6));
        c.addView(toggle(t(R.string.opt_show_fps), prefs.showFps(), prefs::setShowFps), topLp(6));
        c.addView(toggle(t(R.string.opt_fast_render_preview), prefs.fastRender(false), v -> prefs.setFastRender(false, v)), topLp(6));
        c.addView(toggle(t(R.string.opt_fast_render_car), prefs.fastRender(true), v -> prefs.setFastRender(true, v)), topLp(6));
        c.addView(toggle(t(R.string.opt_nav_first), prefs.navOnLeft(), prefs::setNavOnLeft), topLp(6));
        c.addView(slider(t(R.string.opt_nav_width), 18, 82, Math.round(prefs.navFraction() * 100), "%",
                v -> prefs.setNavFraction(v / 100f)), topLp(6));
        c.addView(slider(t(R.string.opt_ui_size_nav), 50, 200, Math.round(prefs.density(Prefs.SLOT_NAV) * 100), "%",
                v -> prefs.setDensity(Prefs.SLOT_NAV, v / 100f)), topLp(6));
        c.addView(slider(t(R.string.opt_ui_size_media), 50, 200, Math.round(prefs.density(Prefs.SLOT_MEDIA) * 100), "%",
                v -> prefs.setDensity(Prefs.SLOT_MEDIA, v / 100f)), topLp(6));
        c.addView(slider(t(R.string.opt_resolution), 50, 150, Math.round(prefs.resolution() * 100), "%",
                v -> prefs.setResolution(v / 100f)), topLp(6));
        c.addView(toggle(t(R.string.opt_ime_car), prefs.imeOnCar(), prefs::setImeOnCar), topLp(6));
        c.addView(toggle(t(R.string.opt_move_existing), prefs.moveExisting(), prefs::setMoveExisting), topLp(6));
        c.addView(toggle(t(R.string.opt_auto_force), prefs.autoForce(), prefs::setAutoForce), topLp(6));
        c.addView(toggle(t(R.string.opt_close_on_exit), prefs.closeOnExit(), prefs::setCloseOnExit), topLp(6));
        c.addView(toggle(t(R.string.opt_car_mode), prefs.hideCarMode(), prefs::setHideCarMode), topLp(6));
        c.addView(toggle(t(R.string.opt_private_displays), prefs.privateDisplays(), prefs::setPrivateDisplays), topLp(6));
        c.addView(Ui.text(this, t(R.string.opt_note_next_session), 12, Ui.TEXT_DIM), topLp(8));
        return c;
    }

    private interface IntSetter {
        void set(int v);
    }

    private interface BoolSetter {
        void set(boolean v);
    }

    private View toggle(String label, boolean value, BoolSetter setter) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextColor(Ui.TEXT);
        s.setTextSize(15);
        s.setChecked(value);
        s.setMinHeight(Ui.dp(this, 44));
        s.setOnCheckedChangeListener((b, v) -> setter.set(v));
        return s;
    }

    private View slider(String label, int min, int max, int value, String unit, IntSetter setter) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView tv = Ui.text(this, label + ": " + value + unit, 15, Ui.TEXT);
        box.addView(tv);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, value - min)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tv.setText(label + ": " + (progress + min) + unit);
                if (fromUser) setter.set(progress + min);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(sb, new LinearLayout.LayoutParams(-1, Ui.dp(this, 40)));
        return box;
    }

    // ------------------------------------------------------------------ test

    private View buildTestCard() {
        LinearLayout c = card(t(R.string.card_test));
        c.addView(Ui.text(this, t(R.string.test_hint), 13, Ui.TEXT_DIM));
        LinearLayout row = buttonRow();
        row.addView(Ui.accentButton(this, t(R.string.action_preview),
                v -> startActivity(new Intent(this, PreviewActivity.class))));
        row.addView(Ui.accentButton(this, t(R.string.action_car_sim), v -> pickCarSimulation()));
        row.addView(Ui.button(this, t(R.string.action_test_bridge), v -> testBridge()));
        row.addView(Ui.button(this, t(R.string.action_restart_bridge), v -> {
            ShellBridge.get().shutdown();
            toast(t(R.string.bridge_restarted));
        }));
        c.addView(wrapScroll(row), topLp(10));
        return c;
    }

    /** Preview imitating a car screen (size, density, AA rail, 30 fps); remembers the last choice. */
    private void pickCarSimulation() {
        CarProfile[] all = CarProfile.ALL;
        String[] labels = new String[all.length];
        for (int i = 0; i < all.length; i++) labels[i] = all[i].label(this);
        int last = prefs.simProfile();
        new AlertDialog.Builder(this)
                .setTitle(t(R.string.sim_title))
                .setSingleChoiceItems(labels, last, (d, which) -> {
                    d.dismiss();
                    prefs.setSimProfile(which);
                    startActivity(new Intent(this, PreviewActivity.class)
                            .putExtra(PreviewActivity.EXTRA_SIM_PROFILE, which));
                })
                .setNegativeButton(t(R.string.action_cancel), null)
                .show();
    }

    private void testBridge() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            toast(ShellBridge.describe(this, ShellBridge.get().state()));
            return;
        }
        ShellBridge.IO.execute(() -> {
            String r;
            try {
                r = "Protocol v" + s.version() + "\n" + s.info();
            } catch (Exception e) {
                r = String.valueOf(e);
            }
            final String msg = r;
            main.post(() -> {
                L.i("Bridge test: " + msg.replace('\n', ' '));
                if (isFinishing()) return;
                new AlertDialog.Builder(this).setTitle(t(R.string.bridge_title)).setMessage(msg)
                        .setPositiveButton("OK", null).show();
                refreshLog();
            });
        });
    }

    // ------------------------------------------------------------------ guide

    private View buildGuideCard() {
        LinearLayout c = card(t(R.string.card_guide));
        TextView tv = Ui.text(this, t(R.string.guide_body), 14, Ui.TEXT);
        tv.setLineSpacing(0, 1.15f);
        c.addView(tv);
        if (isInstalled(GEARHEAD_PKG)) {
            LinearLayout row = buttonRow();
            row.addView(Ui.button(this, t(R.string.action_open_aa_info), v -> openAppInfo(GEARHEAD_PKG)));
            c.addView(wrapScroll(row), topLp(10));
        }
        return c;
    }

    // ------------------------------------------------------------------ log

    private View buildLogCard() {
        LinearLayout c = card(t(R.string.card_log));
        logText = Ui.text(this, "", 11, Ui.TEXT_DIM);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        c.addView(logText);
        LinearLayout row = buttonRow();
        row.addView(Ui.button(this, t(R.string.action_refresh), v -> refreshLog()));
        row.addView(Ui.button(this, t(R.string.action_bridge_log), v -> showBridgeLog()));
        row.addView(Ui.button(this, t(R.string.action_copy), v -> {
            copy("SplitScreenX log", L.dump());
            toast(t(R.string.copied));
        }));
        row.addView(Ui.button(this, t(R.string.action_clear), v -> {
            L.clear();
            logText.setText(t(R.string.empty));
        }));
        c.addView(wrapScroll(row), topLp(8));
        return c;
    }

    private void showBridgeLog() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            toast(ShellBridge.describe(this, ShellBridge.get().state()));
            return;
        }
        ShellBridge.IO.execute(() -> {
            String r;
            try {
                r = s.log();
            } catch (Exception e) {
                r = String.valueOf(e);
            }
            final String text = r == null || r.isEmpty() ? t(R.string.empty) : r;
            main.post(() -> {
                if (isFinishing()) return;
                TextView tv = Ui.text(this, text, 11, Ui.TEXT);
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setTextIsSelectable(true);
                int p = Ui.dp(this, 16);
                tv.setPadding(p, p, p, p);
                ScrollView sv = new ScrollView(this);
                sv.addView(tv);
                new AlertDialog.Builder(this).setTitle(t(R.string.bridge_log_title)).setView(sv)
                        .setPositiveButton(t(R.string.action_copy), (d, w) -> copy("SplitScreenX bridge log", text))
                        .setNegativeButton(t(R.string.action_close), null).show();
            });
        });
    }

    private void refreshLog() {
        String[] lines = L.dump().split("\n");
        int from = Math.max(0, lines.length - 60);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) sb.append(lines[i]).append('\n');
        logText.setText(sb.toString().trim().isEmpty() ? t(R.string.empty) : sb.toString());
    }

    // ------------------------------------------------------------------ helpers

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 14);
        c.setPadding(p, p, p, p);
        c.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 16), Ui.CARD_STROKE, Ui.dp(this, 1)));
        c.addView(Ui.title(this, title, 17), new LinearLayout.LayoutParams(-1, -2));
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

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 14);
        return lp;
    }

    private LinearLayout.LayoutParams topLp(int dp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, dp);
        return lp;
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openApp(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i);
    }

    private void openAppInfo(String pkg) {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + pkg)));
        } catch (Exception e) {
            toast(String.valueOf(e));
        }
    }

    private void copy(String label, String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
