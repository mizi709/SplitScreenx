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
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.splitscreenx.auto.bridge.ISplitService;
import com.splitscreenx.auto.bridge.ShellBridge;
import com.splitscreenx.auto.ui.Ui;

import java.util.List;
import java.util.Locale;

/** Phone-side setup screen: Shizuku status, app selection, layout settings, guide, diagnostics. */
public class MainActivity extends Activity implements ShellBridge.Listener {

    private static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    private static final String GEARHEAD_PKG = "com.google.android.projection.gearhead";

    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private TextView statusText;
    private LinearLayout statusButtons;
    private LinearLayout appsBox;
    private TextView installerText;
    private TextView logText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 16);
        root.setPadding(p, Ui.dp(this, 24), p, Ui.dp(this, 32));
        sv.addView(root);
        setContentView(sv);

        root.addView(Ui.title(this, "SplitScreenX", 26));
        root.addView(Ui.text(this, "Skrin terbahagi untuk Android Auto • Peta + Media • Shizuku (tanpa root)",
                14, Ui.TEXT_DIM));

        root.addView(buildStatusCard(), cardLp());
        root.addView(buildAppsCard(), cardLp());
        root.addView(buildLayoutCard(), cardLp());
        root.addView(buildTestCard(), cardLp());
        root.addView(buildGuideCard(), cardLp());
        root.addView(buildLogCard(), cardLp());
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
    }

    private void showDisclaimer() {
        new AlertDialog.Builder(this)
                .setTitle("Penafian penggunaan")
                .setMessage("SplitScreenX memaparkan app telefon (termasuk video) di skrin kereta melalui Android Auto "
                        + "tanpa had kelajuan dari pihak app ini.\n\n"
                        + "• Paparan video bertujuan untuk penumpang.\n"
                        + "• Pemandu menanggung sepenuhnya risiko dan tanggungjawab penggunaan semasa kenderaan bergerak, "
                        + "termasuk pematuhan undang-undang jalan raya.\n"
                        + "• Pembangun tidak bertanggungjawab atas sebarang kemalangan, saman atau kerosakan.\n\n"
                        + "Teruskan hanya jika anda bersetuju.")
                .setCancelable(false)
                .setPositiveButton("Saya faham & setuju", (d, w) -> prefs.setDisclaimerAccepted())
                .setNegativeButton("Keluar", (d, w) -> finish())
                .show();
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
        if (state == ShellBridge.State.READY) maybePromptStoreInstall();
    }

    // ------------------------------------------------------------------ status

    private View buildStatusCard() {
        LinearLayout c = card("1. Status Shizuku");
        statusText = Ui.text(this, "", 15, Ui.TEXT);
        c.addView(statusText);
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
            text = "✓ Sedia — bridge berjalan (" + b.serviceInfo() + ")";
        } else if (st == ShellBridge.State.NO_SHIZUKU && !installed) {
            text = "✗ Shizuku belum dipasang.";
        } else {
            text = (st == ShellBridge.State.CONNECTING ? "… " : "✗ ") + ShellBridge.describe(st);
        }
        statusText.setText(text);
        statusText.setTextColor(st == ShellBridge.State.READY ? Ui.OK
                : st == ShellBridge.State.CONNECTING ? Ui.WARN : Ui.ERROR);

        statusButtons.removeAllViews();
        if (st == ShellBridge.State.NEED_PERMISSION) {
            statusButtons.addView(Ui.accentButton(this, "Beri kebenaran", v -> b.requestPermission()));
        }
        if (installed) {
            statusButtons.addView(Ui.button(this, "Buka Shizuku", v -> openApp(SHIZUKU_PKG)));
        }
        if (st == ShellBridge.State.READY) {
            statusButtons.addView(Ui.button(this, "Pasang semula sebagai Play Store", v -> reinstallAsStore()));
            statusButtons.addView(Ui.button(this, "Kemas kini dari fail APK", v -> pickUpdateApk()));
        }
        statusButtons.addView(Ui.button(this, "Semak semula", v -> {
            b.evaluate();
            refreshStatus();
        }));
    }

    private void refreshInstaller() {
        StringBuilder sb = new StringBuilder("Sumber pemasangan (yang disemak Android Auto):\n");
        boolean allStore = true;
        String installer = null;
        try {
            PackageManager pm = getPackageManager();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                InstallSourceInfo info = pm.getInstallSourceInfo(getPackageName());
                installer = info.getInstallingPackageName();
                allStore &= line(sb, "Installer", installer);
                allStore &= line(sb, "Initiating", info.getInitiatingPackageName());
                line(sb, "Originating", info.getOriginatingPackageName());
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    int src = info.getPackageSource();
                    boolean store = src == PackageInstaller_PACKAGE_SOURCE_STORE;
                    sb.append(store ? "✓ " : "• ").append("Package source: ").append(src)
                            .append(store ? " (STORE)" : " (bukan STORE)").append('\n');
                }
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    line(sb, "Update owner", info.getUpdateOwnerPackageName());
                }
            } else {
                installer = installerOf(getPackageName());
                allStore &= line(sb, "Installer", installer);
            }
        } catch (Exception e) {
            sb.append("(tidak dapat dibaca: ").append(e).append(")\n");
        }
        boolean play = "com.android.vending".equals(installer);
        sb.append(play
                ? (allStore ? "✓ Android Auto sepatutnya memaparkan app ini."
                : "✓ Installer = Play Store. Jika AA masih tidak papar, aktifkan \"Unknown sources\" dalam tetapan developer AA.")
                : "⚠ Installer bukan Play Store — AA mungkin sembunyikan app ini. Tekan \"Pasang semula sebagai Play Store\" "
                + "(guna Shizuku), atau KingInstaller, atau aktifkan \"Unknown sources\" dalam tetapan developer AA.");
        sb.append('\n').append(isInstalled(GEARHEAD_PKG) ? "Android Auto dipasang." : "Android Auto tidak dijumpai.");
        installerText.setText(sb.toString());
        installerText.setTextColor(play ? Ui.TEXT_DIM : Ui.WARN);
        installerIsStore = play;
        maybePromptStoreInstall();
    }

    private boolean installerIsStore = true;
    private boolean storePromptShown;

    /**
     * A normal (file manager) install hides the app from Android Auto. Offer the one-tap fix as
     * soon as the bridge is ready, once per app version.
     */
    private void maybePromptStoreInstall() {
        if (installerIsStore || storePromptShown || isFinishing() || !prefs.disclaimerAccepted()) return;
        if (ShellBridge.get().state() != ShellBridge.State.READY) return;
        android.content.SharedPreferences sp = getSharedPreferences("splitx", MODE_PRIVATE);
        String key = "store_prompt_" + BuildConfig.VERSION_CODE;
        if (sp.getBoolean(key, false)) return;
        storePromptShown = true;
        sp.edit().putBoolean(key, true).apply();
        new AlertDialog.Builder(this)
                .setTitle("Android Auto belum boleh nampak app ini")
                .setMessage("App ini dipasang cara biasa, jadi Android Auto menyembunyikannya daripada "
                        + "\"Customize launcher\". Betulkan sekarang? Shizuku akan memasangnya semula sebagai "
                        + "Play Store (sama seperti KingInstaller). Selepas itu, putuskan & sambung semula Android Auto.")
                .setPositiveButton("Betulkan sekarang", (d, w) -> reinstallAsStore())
                .setNegativeButton("Nanti", null)
                .show();
    }

    private static final int REQ_PICK_APK = 4401;

    private void pickUpdateApk() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/vnd.android.package-archive");
        try {
            startActivityForResult(i, REQ_PICK_APK);
        } catch (Exception e) {
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK_APK);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_PICK_APK || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final android.net.Uri uri = data.getData();
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            Toast.makeText(this, ShellBridge.describe(ShellBridge.get().state()), Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "Menyemak APK…", Toast.LENGTH_SHORT).show();
        ShellBridge.IO.execute(() -> {
            String msg;
            java.io.File tmp = new java.io.File(getCacheDir(), "update.apk");
            try {
                try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                     java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(tmp.getPath(), 0);
                if (pi == null || !getPackageName().equals(pi.packageName)) {
                    msg = "Fail ini bukan APK SplitScreenX" + (pi != null ? " (" + pi.packageName + ")" : "") + ".";
                } else {
                    L.i("Installing update " + pi.versionName + " as Play Store");
                    try (android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(tmp,
                            android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                        String r = s.installApk(pfd, tmp.length());
                        msg = r.startsWith("OK") ? "Berjaya dipasang (" + pi.versionName + ")." : "Gagal: " + r;
                    }
                }
            } catch (Exception e) {
                // the package manager kills this process when it replaces the app
                msg = "Proses ditutup oleh pemasangan (biasanya bermaksud berjaya): " + e;
            } finally {
                tmp.delete();
            }
            final String m = msg;
            L.i("Update result: " + m);
            main.post(() -> {
                if (isFinishing()) return;
                new AlertDialog.Builder(this).setTitle("Kemas kini").setMessage(m).setPositiveButton("OK", null).show();
            });
        });
    }

    private static final int PackageInstaller_PACKAGE_SOURCE_STORE = 2;

    /** @return true if the value is the Play Store */
    private static boolean line(StringBuilder sb, String name, String value) {
        boolean store = "com.android.vending".equals(value);
        sb.append(store ? "✓ " : "• ").append(name).append(": ").append(value == null ? "(tiada)" : value).append('\n');
        return store;
    }

    private void reinstallAsStore() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            Toast.makeText(this, ShellBridge.describe(ShellBridge.get().state()), Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Pasang semula sebagai Play Store?")
                .setMessage("SplitScreenX akan dipasang semula oleh Shizuku dengan installer com.android.vending "
                        + "(sama seperti KingInstaller). Tetapan dikekalkan. App akan tertutup sendiri; buka semula selepas ~10 saat.")
                .setPositiveButton("Teruskan", (d, w) -> {
                    String apk = getApplicationInfo().sourceDir;
                    L.i("Reinstall as store: " + apk);
                    Toast.makeText(this, "Memasang semula…", Toast.LENGTH_LONG).show();
                    ShellBridge.IO.execute(() -> {
                        String r;
                        try {
                            r = s.reinstallAsStore(getPackageName(), apk);
                        } catch (Exception e) {
                            r = "Proses ditutup oleh pemasangan (biasanya bermaksud berjaya): " + e;
                        }
                        final String msg = r;
                        L.i("Reinstall result: " + msg);
                        main.post(() -> {
                            if (isFinishing()) return;
                            new AlertDialog.Builder(this).setTitle("Keputusan").setMessage(msg)
                                    .setPositiveButton("OK", null).show();
                            refreshInstaller();
                        });
                    });
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    // ------------------------------------------------------------------ apps

    private View buildAppsCard() {
        LinearLayout c = card("2. App untuk setiap panel");
        appsBox = new LinearLayout(this);
        appsBox.setOrientation(LinearLayout.VERTICAL);
        c.addView(appsBox);
        return c;
    }

    private void refreshApps() {
        appsBox.removeAllViews();
        appsBox.addView(appRow(Prefs.SLOT_NAV, "Panel kecil — Peta / Navigasi"));
        appsBox.addView(appRow(Prefs.SLOT_MEDIA, "Panel besar — Media / Video"), topLp(8));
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
        int user = prefs.user(slot);
        TextView name = Ui.title(this, AppList.label(this, comp)
                + (user >= 0 ? "  [" + AppList.profileName(null, user) + "]" : ""), 16);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(name);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        tlp.leftMargin = Ui.dp(this, 12);
        row.addView(texts, tlp);
        row.addView(Ui.button(this, "Tukar", v -> pickApp(slot)));
        return row;
    }

    private void pickApp(int slot) {
        Toast.makeText(this, "Memuatkan senarai app…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            List<AppList.Entry> apps = AppList.load(this, slot);
            main.post(() -> {
                if (isFinishing()) return;
                ArrayAdapter<AppList.Entry> ad = new ArrayAdapter<AppList.Entry>(this, 0, apps) {
                    @Override
                    public View getView(int position, View convertView, ViewGroup parent) {
                        Context ctx = getContext();
                        LinearLayout r = new LinearLayout(ctx);
                        r.setGravity(Gravity.CENTER_VERTICAL);
                        r.setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 8), Ui.dp(ctx, 16), Ui.dp(ctx, 8));
                        AppList.Entry e = getItem(position);
                        ImageView i = new ImageView(ctx);
                        i.setImageDrawable(e.icon);
                        r.addView(i, new LinearLayout.LayoutParams(Ui.dp(ctx, 36), Ui.dp(ctx, 36)));
                        TextView t = Ui.text(ctx, e.displayLabel() + (e.rank < Integer.MAX_VALUE - 1 ? "  ★" : ""), 16, Ui.TEXT);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                        lp.leftMargin = Ui.dp(ctx, 14);
                        r.addView(t, lp);
                        return r;
                    }
                };
                new AlertDialog.Builder(this)
                        .setTitle(slot == Prefs.SLOT_NAV ? "Pilih app peta" : "Pilih app media")
                        .setAdapter(ad, (d, which) -> {
                            AppList.Entry e = apps.get(which);
                            int os = slot == Prefs.SLOT_NAV ? Prefs.SLOT_MEDIA : Prefs.SLOT_NAV;
                            String other = prefs.component(os);
                            if (other != null && other.startsWith(e.pkg + "/") && prefs.user(os) == e.user) {
                                Toast.makeText(this, "App ini sudah digunakan di panel lain.", Toast.LENGTH_LONG).show();
                                return;
                            }
                            prefs.setTarget(slot, e.component, e.user);
                            refreshApps();
                        })
                        .setNegativeButton("Batal", null)
                        .show();
            });
        }, "splitx-apps").start();
    }

    // ------------------------------------------------------------------ layout settings

    private View buildLayoutCard() {
        LinearLayout c = card("3. Susun atur & prestasi");
        c.addView(Ui.text(this, "Mod prestasi (kurangkan haba telefon):", 15, Ui.TEXT));
        android.widget.RadioGroup rg = new android.widget.RadioGroup(this);
        String[] perfLabels = {
                "Jimat haba: 30 fps, resolusi 75%",
                "Seimbang: 30 fps, resolusi penuh (disyorkan, AA stream ~30 fps)",
                "Maksimum: kadar penuh paparan (lebih panas)"};
        for (int i = 0; i < perfLabels.length; i++) {
            android.widget.RadioButton rb = new android.widget.RadioButton(this);
            rb.setId(1000 + i);
            rb.setText(perfLabels[i]);
            rb.setTextColor(Ui.TEXT);
            rb.setTextSize(14);
            rg.addView(rb);
        }
        rg.check(1000 + prefs.perfMode());
        rg.setOnCheckedChangeListener((g, id) -> prefs.setPerfMode(id - 1000));
        c.addView(rg, topLp(2));
        c.addView(toggle("Panel peta di sebelah kiri", prefs.navOnLeft(), prefs::setNavOnLeft));
        c.addView(slider("Lebar panel peta", 18, 82, Math.round(prefs.navFraction() * 100), "%",
                v -> prefs.setNavFraction(v / 100f)), topLp(6));
        c.addView(slider("Saiz UI dalam panel peta", 50, 200, Math.round(prefs.density(Prefs.SLOT_NAV) * 100), "%",
                v -> prefs.setDensity(Prefs.SLOT_NAV, v / 100f)), topLp(6));
        c.addView(slider("Saiz UI dalam panel media", 50, 200, Math.round(prefs.density(Prefs.SLOT_MEDIA) * 100), "%",
                v -> prefs.setDensity(Prefs.SLOT_MEDIA, v / 100f)), topLp(6));
        c.addView(slider("Resolusi render (rendah = lebih lancar)", 50, 150, Math.round(prefs.resolution() * 100), "%",
                v -> prefs.setResolution(v / 100f)), topLp(6));
        c.addView(toggle("Matikan car mode jika aktif (sesetengah app guna car mode untuk kesan Android Auto)",
                prefs.hideCarMode(), prefs::setHideCarMode), topLp(6));
        c.addView(toggle("Papan kekunci muncul di skrin kereta", prefs.imeOnCar(), prefs::setImeOnCar), topLp(6));
        c.addView(toggle("Pindahkan app yang sudah terbuka ke panel (kekalkan lagu / navigasi)",
                prefs.moveExisting(), prefs::setMoveExisting), topLp(6));
        c.addView(toggle("Paksa mula semula jika app enggan muncul di panel", prefs.autoForce(), prefs::setAutoForce),
                topLp(6));
        c.addView(toggle("Tutup app bila keluar Android Auto (off = pindah balik ke telefon)",
                prefs.closeOnExit(), prefs::setCloseOnExit), topLp(6));
        c.addView(Ui.text(this, "Saiz UI dan resolusi berkuat kuasa pada sesi seterusnya "
                + "(keluar & masuk semula SplitScreenX di Android Auto).", 12, Ui.TEXT_DIM), topLp(8));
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
        TextView t = Ui.text(this, label + ": " + value + unit, 15, Ui.TEXT);
        box.addView(t);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, value - min)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                t.setText(label + ": " + (progress + min) + unit);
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
        LinearLayout c = card("4. Uji tanpa kereta");
        c.addView(Ui.text(this, "Pratonton menjalankan skrin terbahagi yang sama di telefon (landskap). "
                + "Seret pembahagi untuk ubah saiz, ketik pembahagi untuk menu.", 13, Ui.TEXT_DIM));
        LinearLayout row = buttonRow();
        row.addView(Ui.accentButton(this, "▶ Pratonton di telefon",
                v -> startActivity(new Intent(this, PreviewActivity.class))));
        row.addView(Ui.button(this, "Uji bridge", v -> testBridge()));
        row.addView(Ui.button(this, "Mulakan semula bridge", v -> {
            ShellBridge.get().shutdown();
            Toast.makeText(this, "Bridge dimulakan semula. Semua paparan maya ditutup.", Toast.LENGTH_SHORT).show();
        }));
        c.addView(wrapScroll(row), topLp(10));
        return c;
    }

    private void testBridge() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            Toast.makeText(this, ShellBridge.describe(ShellBridge.get().state()), Toast.LENGTH_LONG).show();
            return;
        }
        ShellBridge.IO.execute(() -> {
            String r;
            try {
                r = "Protokol v" + s.version() + "\n" + s.info();
            } catch (Exception e) {
                r = "Gagal: " + e;
            }
            final String msg = r;
            main.post(() -> {
                L.i("Bridge test: " + msg.replace('\n', ' '));
                new AlertDialog.Builder(this).setTitle("Bridge Shizuku").setMessage(msg)
                        .setPositiveButton("OK", null).show();
                refreshLog();
            });
        });
    }

    // ------------------------------------------------------------------ guide

    private View buildGuideCard() {
        LinearLayout c = card("5. Panduan pemasangan Android Auto");
        String guide = String.format(Locale.US,
                "A. Shizuku (tanpa root)\n"
                        + "  1. Pasang Shizuku. Aktifkan Developer options → Wireless debugging.\n"
                        + "  2. Dalam Shizuku: \"Start via Wireless debugging\" (pair sekali sahaja).\n"
                        + "  3. Kembali ke sini → \"Beri kebenaran\".\n"
                        + "  Nota: Shizuku perlu dimulakan semula selepas telefon reboot.\n\n"
                        + "B. Supaya Android Auto paparkan app ini\n"
                        + "  • Tekan \"Pasang semula sebagai Play Store\" di atas (guna Shizuku), ATAU\n"
                        + "  • Pasang APK guna KingInstaller dengan installer \"com.android.vending\", ATAU\n"
                        + "  • Android Auto → ketik \"Version\" 10x → menu ⋮ Developer settings → "
                        + "aktifkan \"Unknown sources\".\n"
                        + "  • Kemudian Android Auto → Customize launcher → tandakan SplitScreenX.\n\n"
                        + "C. Dalam kereta\n"
                        + "  • Buka SplitScreenX dari launcher Android Auto.\n"
                        + "  • Seret pembahagi tengah untuk ubah saiz (snap 1/3, 1/2, 2/3).\n"
                        + "  • Ketik pembahagi → menu: Back, Tukar app, Buka semula, Skrin penuh, Tukar kiri/kanan.\n"
                        + "  • Butang Back kereta dihantar ke panel yang terakhir disentuh.\n\n"
                        + "D. Peta kosong (Waze) atau video tak keluar (audio sahaja)\n"
                        + "  • Punca: app yang ada sokongan Android Auto (Waze, YT Auto) kesan sambungan AA dan tukar UI "
                        + "telefon ke mod \"companion\" (peta/video dihantar ke sesi AA app itu sendiri).\n"
                        + "  • PENYELESAIAN: guna KLON app dalam profil lain, kerana klon tidak nampak Android Auto.\n"
                        + "    Xiaomi: Settings → Apps → Dual apps → aktifkan Waze (jika tersenarai), ATAU\n"
                        + "    pasang Shelter (F-Droid) → klon Waze ke Shelter.\n"
                        + "    Kemudian pilih app yang bertanda [Dual apps] / [Profil …] untuk panel.\n"
                        + "  • Menu → 🧪 Uji video: jika jalur warna bergerak, panel kita OK dan masalah ialah app itu sendiri.\n"
                        + "  • Untuk video, pemain yang render dalam UI telefon paling serasi: YouTube / ReVanced, "
                        + "NewPipe, LibreTube, SmartTube, VLC, Fermata.\n\n"
                        + "E. Telefon panas\n"
                        + "  • Guna Mod prestasi \"Jimat haba\" atau \"Seimbang\".\n"
                        + "  • Punca utama haba: Android Auto wayarles (WiFi + encoder video), video & peta GPU, "
                        + "pengecas wayarles. Kabel USB + telefon jauh dari cahaya matahari/aliran udara membantu.\n"
                        + "  • Shizuku sendiri hampir tidak guna CPU. Bridge SplitScreenX berhenti sendiri 30 saat selepas tidak digunakan.\n\n"
                        + "F. Kemas kini app\n"
                        + "  • Guna \"Kemas kini dari fail APK\" (perlu Shizuku) supaya app kekal dikenali sebagai Play Store. "
                        + "Pasang cara biasa akan menyembunyikannya semula dari Android Auto.\n\n"
                        + "G. Jika panel hitam / app tak muncul\n"
                        + "  • Menu → ⟲ Paksa mula. Android 10–12: biarkan telefon tidak berkunci.\n"
                        + "  • Salin Log diagnostik + Log bridge dan hantar untuk analisis."
        );
        TextView t = Ui.text(this, guide, 14, Ui.TEXT);
        t.setLineSpacing(0, 1.15f);
        c.addView(t);
        LinearLayout row = buttonRow();
        if (isInstalled(GEARHEAD_PKG)) {
            row.addView(Ui.button(this, "Buka tetapan Android Auto", v -> openAndroidAutoSettings()));
        }
        c.addView(wrapScroll(row), topLp(10));
        return c;
    }

    private void openAndroidAutoSettings() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.setClassName(GEARHEAD_PKG, "com.google.android.apps.auto.carservice.service.impl.CarSettingsActivity");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + GEARHEAD_PKG));
                startActivity(i);
            } catch (Exception e2) {
                Toast.makeText(this, "Tidak dapat membuka tetapan Android Auto.", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ------------------------------------------------------------------ log

    private View buildLogCard() {
        LinearLayout c = card("6. Log diagnostik");
        logText = Ui.text(this, "", 11, Ui.TEXT_DIM);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        c.addView(logText);
        LinearLayout row = buttonRow();
        row.addView(Ui.button(this, "Muat semula", v -> refreshLog()));
        row.addView(Ui.button(this, "Log bridge", v -> showBridgeLog()));
        row.addView(Ui.button(this, "Kosongkan", v -> {
            L.clear();
            logText.setText("(kosong)");
        }));
        row.addView(Ui.button(this, "Salin", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("SplitScreenX log", L.dump()));
            Toast.makeText(this, "Log disalin.", Toast.LENGTH_SHORT).show();
        }));
        c.addView(wrapScroll(row), topLp(8));
        return c;
    }

    private void showBridgeLog() {
        ISplitService s = ShellBridge.get().service();
        if (s == null) {
            Toast.makeText(this, ShellBridge.describe(ShellBridge.get().state()), Toast.LENGTH_LONG).show();
            return;
        }
        ShellBridge.IO.execute(() -> {
            String r;
            try {
                r = s.log();
            } catch (Exception e) {
                r = "Gagal: " + e;
            }
            final String text = r == null || r.isEmpty() ? "(kosong)" : r;
            main.post(() -> {
                if (isFinishing()) return;
                TextView tv = Ui.text(this, text, 11, Ui.TEXT);
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setTextIsSelectable(true);
                int p = Ui.dp(this, 16);
                tv.setPadding(p, p, p, p);
                ScrollView sv = new ScrollView(this);
                sv.addView(tv);
                new AlertDialog.Builder(this).setTitle("Log bridge (Shizuku)").setView(sv)
                        .setPositiveButton("Salin", (d, w) -> {
                            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                            cm.setPrimaryClip(ClipData.newPlainText("SplitScreenX bridge log", text));
                        })
                        .setNegativeButton("Tutup", null).show();
            });
        });
    }

    private void refreshLog() {
        String d = L.dump();
        String[] lines = d.split("\n");
        int from = Math.max(0, lines.length - 60);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.length; i++) sb.append(lines[i]).append('\n');
        logText.setText(sb.length() == 0 ? "(kosong)" : sb.toString());
    }

    // ------------------------------------------------------------------ helpers

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 14);
        c.setPadding(p, p, p, p);
        c.setBackground(Ui.rounded(Ui.CARD, Ui.dp(this, 16), Ui.CARD_STROKE, Ui.dp(this, 1)));
        TextView t = Ui.title(this, title, 17);
        c.addView(t, new LinearLayout.LayoutParams(-1, -2));
        View spacer = new View(this);
        c.addView(spacer, new LinearLayout.LayoutParams(1, Ui.dp(this, 8)));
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
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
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

    @SuppressWarnings("deprecation")
    private String installerOf(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                return pm.getInstallSourceInfo(pkg).getInstallingPackageName();
            }
            return pm.getInstallerPackageName(pkg);
        } catch (Exception e) {
            return null;
        }
    }
}
