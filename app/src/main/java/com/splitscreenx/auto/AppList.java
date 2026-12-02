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

        Entry(String label, String component, String pkg, Drawable icon, int rank) {
            this.label = label;
            this.component = component;
            this.pkg = pkg;
            this.icon = icon;
            this.rank = rank;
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
            out.add(new Entry(label, comp, pkg, ri.loadIcon(pm), idx >= 0 ? idx : Integer.MAX_VALUE));
        }
        Collator col = Collator.getInstance();
        Collections.sort(out, (a, b) -> a.rank != b.rank ? Integer.compare(a.rank, b.rank) : col.compare(a.label, b.label));
        return out;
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
