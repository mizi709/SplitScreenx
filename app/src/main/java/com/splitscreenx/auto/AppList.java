package com.splitscreenx.auto;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Launchable apps, with navigation / media apps suggested first. */
public final class AppList {

    public static final List<String> NAV_PACKAGES = Arrays.asList(
            "com.google.android.apps.maps", "com.waze", "net.osmand", "net.osmand.plus",
            "com.sygic.aura", "com.here.app.maps", "app.organicmaps", "com.mapswithme.maps.pro",
            "cz.seznam.mapy", "com.tomtom.gplay.navapp", "ru.yandex.yandexnavi", "com.google.android.apps.mapslite");

    public static final List<String> MEDIA_PACKAGES = Arrays.asList(
            "me.aap.fermata.auto", "me.aap.fermata", "com.google.android.youtube", "app.revanced.android.youtube",
            "app.rvx.android.youtube", "com.vanced.android.youtube", "com.liskovsoft.smarttubetv.beta",
            "com.liskovsoft.smarttubetv", "org.schabi.newpipe", "com.github.libretube", "org.videolan.vlc",
            "com.google.android.apps.youtube.music", "app.revanced.android.apps.youtube.music",
            "com.spotify.music", "com.netflix.mediaclient", "com.mxtech.videoplayer.ad", "is.xyz.mpv");

    public static final class Entry {
        public final String label;
        public final String component;
        public final String pkg;
        public final Drawable icon;
        public final int rank;
        /** Android user of the app: -1 = this user, else a Dual apps / work profile clone. */
        public final int user;
        public final String userName;

        Entry(String label, String component, String pkg, Drawable icon, int rank) {
            this(label, component, pkg, icon, rank, -1, null);
        }

        Entry(String label, String component, String pkg, Drawable icon, int rank, int user, String userName) {
            this.label = label;
            this.component = component;
            this.pkg = pkg;
            this.icon = icon;
            this.rank = rank;
            this.user = user;
            this.userName = userName;
        }

        public String displayLabel() {
            return user >= 0 ? label + "  [" + profileName(userName, user) + "]" : label;
        }
    }

    private AppList() {
    }

    /** Blocking; call off the main thread. */
    public static List<Entry> load(Context c, int slot) {
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
        List<String> preferred = slot == Prefs.SLOT_NAV ? NAV_PACKAGES : MEDIA_PACKAGES;
        List<Entry> out = new ArrayList<>();
        for (ResolveInfo ri : ris) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(c.getPackageName())) continue;
            String label = String.valueOf(ri.loadLabel(pm));
            String comp = new ComponentName(pkg, ri.activityInfo.name).flattenToShortString();
            int idx = preferred.indexOf(pkg);
            out.add(new Entry(label, comp, pkg, ri.loadIcon(pm), idx >= 0 ? idx * 2 + 1 : Integer.MAX_VALUE));
        }
        // Clones in Dual apps / work profiles (listed by the Shizuku bridge). A clone cannot see the
        // Android Auto connection of the main user, so Waze & co. keep their normal phone UI there.
        com.splitscreenx.auto.bridge.ISplitService svc = com.splitscreenx.auto.bridge.ShellBridge.get().service();
        if (svc != null) {
            try {
                String list = svc.listOtherUserApps(android.os.Process.myUid() / 100000);
                for (String line : list.split("\n")) {
                    String[] f = line.split("\t");
                    if (f.length < 3) continue;
                    int user;
                    try {
                        user = Integer.parseInt(f[0]);
                    } catch (NumberFormatException e) {
                        continue;
                    }
                    ComponentName cn = ComponentName.unflattenFromString(f[2]);
                    if (cn == null || cn.getPackageName().equals(c.getPackageName())) continue;
                    int idx = preferred.indexOf(cn.getPackageName());
                    out.add(new Entry(label(c, f[2]).replace(" (tidak dipasang)", ""), cn.flattenToShortString(),
                            cn.getPackageName(), icon(c, f[2]), idx >= 0 ? idx * 2 : Integer.MAX_VALUE - 1, user, f[1]));
                }
            } catch (Exception e) {
                com.splitscreenx.auto.L.w("listOtherUserApps: " + e);
            }
        }
        Collator col = Collator.getInstance();
        Collections.sort(out, (a, b) -> a.rank != b.rank ? Integer.compare(a.rank, b.rank) : col.compare(a.label, b.label));
        return out;
    }

    public static String profileName(String userName, int user) {
        String n = userName == null ? "" : userName.trim();
        if (user == 999 || n.toLowerCase(java.util.Locale.ROOT).contains("xspace")) return "Dual apps";
        return (n.isEmpty() ? "Profil" : n) + " #" + user;
    }

    public static String defaultComponent(Context c, int slot) {
        if (c == null) return null;
        PackageManager pm = c.getPackageManager();
        for (String pkg : slot == Prefs.SLOT_NAV ? NAV_PACKAGES : MEDIA_PACKAGES) {
            Intent li = pm.getLaunchIntentForPackage(pkg);
            if (li != null && li.getComponent() != null) return li.getComponent().flattenToShortString();
        }
        return null;
    }

    public static String label(Context c, String component) {
        ComponentName cn = component == null ? null : ComponentName.unflattenFromString(component);
        if (cn == null) return "(tiada)";
        PackageManager pm = c.getPackageManager();
        try {
            return String.valueOf(pm.getActivityInfo(cn, 0).loadLabel(pm));
        } catch (PackageManager.NameNotFoundException e) {
            try {
                return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(cn.getPackageName(), 0)));
            } catch (PackageManager.NameNotFoundException e2) {
                return cn.getPackageName() + " (tidak dipasang)";
            }
        }
    }

    public static Drawable icon(Context c, String component) {
        ComponentName cn = component == null ? null : ComponentName.unflattenFromString(component);
        if (cn == null) return null;
        try {
            return c.getPackageManager().getActivityIcon(cn);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    public static boolean isInstalled(Context c, String component) {
        ComponentName cn = component == null ? null : ComponentName.unflattenFromString(component);
        if (cn == null) return false;
        try {
            c.getPackageManager().getActivityInfo(cn, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}
