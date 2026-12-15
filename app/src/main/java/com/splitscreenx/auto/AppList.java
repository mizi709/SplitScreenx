package com.splitscreenx.auto;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import com.splitscreenx.auto.bridge.ISplitService;
import com.splitscreenx.auto.bridge.ShellBridge;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Launchable apps (this user + Dual apps / work-profile clones), navigation / media apps first. */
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

    /**
     * Apps whose phone UI is only a remote: video plays exclusively in their own Android Auto
     * screen, so it can never appear in a pane. Field-confirmed: YT Auto shows "Video saved: it
     * plays when you open YT Auto in the car".
     */
    public static final List<String> CAR_ONLY_VIDEO = Arrays.asList("dev.begati.youtubeauto");

    /** Pane target for SplitScreenX's own browser pane (YouTube / web), drawn in the car window. */
    // Virtual targets are never passed to ActivityManager.
    public static final String WAZE_LIVE = "native:waze-live";
    public static final String WAZE_SURFACE = "com.waze/.SplitXSurface";
    public static final String YT_SURFACE = "dev.begati.youtubeauto/.SplitXSurface";

    public static boolean direct(String component) {
        return WAZE_SURFACE.equals(component) || YT_SURFACE.equals(component);
    }

    public static final String NATIVE_WEB = "native:web";

    /** App list reused for this long: opening the picker repeatedly no longer reloads icons / users. */
    private static final long CACHE_MS = 120_000;

    public static final class Entry {
        public final String label;
        public final String component;
        public final String pkg;
        public final Drawable icon;
        /** Lower = shown first; {@link Integer#MAX_VALUE} - 1 or more = not a suggested app. */
        public final int rank;
        /** Android user of the app: -1 = this user, else a Dual apps / work profile clone. */
        public final int user;
        public final String userName;

        Entry(String label, String component, String pkg, Drawable icon, int rank, int user, String userName) {
            this.label = label;
            this.component = component;
            this.pkg = pkg;
            this.icon = icon;
            this.rank = rank;
            this.user = user;
            this.userName = userName;
        }

        Entry withRank(int r) {
            return new Entry(label, component, pkg, icon, r, user, userName);
        }

        public boolean carOnlyVideo() {
            return !direct(component) && CAR_ONLY_VIDEO.contains(pkg);
        }

        public boolean suggested() {
            return rank < Integer.MAX_VALUE - 1;
        }

        public String displayLabel(Context c) {
            return user >= 0 ? label + "  [" + profileName(c, userName, user) + "]" : label;
        }
    }

    private static List<Entry> cache;
    private static long cacheTime;

    private AppList() {
    }

    public static synchronized void invalidate() {
        cache = null;
    }

    /** Blocking; call off the main thread. */
    public static List<Entry> load(Context c, int slot) {
        List<Entry> raw = loadRaw(c);
        List<String> preferred = slot == Prefs.SLOT_NAV ? NAV_PACKAGES : MEDIA_PACKAGES;
        List<Entry> out = new ArrayList<>(raw.size());
        for (Entry e : raw) {
            int idx = preferred.indexOf(e.pkg);
            // clones first among suggested apps: they are the ones that keep their phone UI
            int r = idx < 0 ? (e.user >= 0 ? Integer.MAX_VALUE - 1 : Integer.MAX_VALUE) : idx * 2 + (e.user >= 0 ? 0 : 1);
            out.add(e.withRank(r));
        }
        // our own browser pane: first for media, after the suggested apps for the map
        int nr = slot == Prefs.SLOT_MEDIA ? -1 : preferred.size() * 2;
        out.add(new Entry(label(c, NATIVE_WEB), NATIVE_WEB, "native", icon(c, NATIVE_WEB), nr, -1, null));
        if (slot == Prefs.SLOT_NAV) out.add(new Entry(label(c, WAZE_LIVE), WAZE_LIVE,
                "native", icon(c, WAZE_LIVE), -1, -1, null));
        String direct = slot == Prefs.SLOT_NAV ? WAZE_SURFACE : YT_SURFACE;
        String pkg = direct.substring(0, direct.indexOf('/'));
        if (c.getPackageManager().getLaunchIntentForPackage(pkg) != null) {
            out.add(new Entry(label(c, direct), direct, pkg, icon(c, direct), -2, -1, null));
        }
        Collator col = Collator.getInstance();
        Collections.sort(out, (a, b) -> a.rank != b.rank ? Integer.compare(a.rank, b.rank) : col.compare(a.label, b.label));
        return out;
    }

    private static synchronized List<Entry> loadRaw(Context c) {
        long now = SystemClock.uptimeMillis();
        if (cache != null && now - cacheTime < CACHE_MS) return cache;
        PackageManager pm = c.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
        List<Entry> out = new ArrayList<>();
        for (ResolveInfo ri : ris) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(c.getPackageName())) continue;
            String label = String.valueOf(ri.loadLabel(pm));
            String comp = new ComponentName(pkg, ri.activityInfo.name).flattenToShortString();
            out.add(new Entry(label, comp, pkg, ri.loadIcon(pm), Integer.MAX_VALUE, -1, null));
        }
        // Clones in Dual apps / work profiles, listed by the Shizuku bridge. A clone cannot see the
        // Android Auto connection of the main user, so Waze & co. keep their normal phone UI there.
        ISplitService svc = ShellBridge.get().service();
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
                    String lbl = label(c, f[2]);
                    out.add(new Entry(lbl != null ? lbl : cn.getPackageName(), cn.flattenToShortString(),
                            cn.getPackageName(), icon(c, f[2]), Integer.MAX_VALUE, user, f[1]));
                }
            } catch (Exception e) {
                L.w("listOtherUserApps: " + e);
            }
        }
        cache = Collections.unmodifiableList(out);
        cacheTime = now;
        return cache;
    }

    public static String profileName(Context c, String userName, int user) {
        String n = userName == null ? "" : userName.trim();
        if (user == 999 || n.toLowerCase(Locale.ROOT).contains("xspace")) return Tr.s(c, R.string.profile_dual_apps);
        return Tr.s(c, R.string.profile_generic, n.isEmpty() ? Tr.s(c, R.string.profile_word) : n, user);
    }

    public static String defaultComponent(Context c, int slot) {
        if (c == null) return null;
        // media: our own browser pane plays YouTube directly in Android Auto (no phone app needed)
        if (slot == Prefs.SLOT_MEDIA) return NATIVE_WEB;
        PackageManager pm = c.getPackageManager();
        for (String pkg : slot == Prefs.SLOT_NAV ? NAV_PACKAGES : MEDIA_PACKAGES) {
            Intent li = pm.getLaunchIntentForPackage(pkg);
            if (li != null && li.getComponent() != null) return li.getComponent().flattenToShortString();
        }
        return null;
    }

    /** @return the app label, or null if this user does not have the app installed. */
    public static String label(Context c, String component) {
        if (WAZE_LIVE.equals(component)) return Tr.s(c, R.string.live_map_label);
        if (WAZE_SURFACE.equals(component)) return "Waze · Car Surface β";
        if (YT_SURFACE.equals(component)) return "YT Auto · Car Surface β";
        if (NATIVE_WEB.equals(component)) return Tr.s(c, R.string.native_web_label);
        ComponentName cn = component == null ? null : ComponentName.unflattenFromString(component);
        if (cn == null) return null;
        PackageManager pm = c.getPackageManager();
        try {
            return String.valueOf(pm.getActivityInfo(cn, 0).loadLabel(pm));
        } catch (PackageManager.NameNotFoundException e) {
            try {
                return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(cn.getPackageName(), 0)));
            } catch (PackageManager.NameNotFoundException e2) {
                return null;
            }
        }
    }

    /** Human label for a pane target, including the profile tag for clones. */
    public static String targetLabel(Context c, String component, int user) {
        if (component == null) return Tr.s(c, R.string.app_none);
        String l = label(c, component);
        if (l == null) {
            ComponentName cn = ComponentName.unflattenFromString(component);
            l = cn != null ? cn.getPackageName() : component;
        }
        return user >= 0 ? l + " [" + profileName(c, null, user) + "]" : l;
    }

    public static Drawable icon(Context c, String component) {
        if (WAZE_LIVE.equals(component)) return icon(c, WAZE_SURFACE);
        if (direct(component)) {
            try { return c.getPackageManager().getApplicationIcon(component.split("/")[0]); }
            catch (PackageManager.NameNotFoundException e) { return null; }
        }
        if (NATIVE_WEB.equals(component)) return c.getApplicationInfo().loadIcon(c.getPackageManager());
        ComponentName cn = component == null ? null : ComponentName.unflattenFromString(component);
        if (cn == null) return null;
        try {
            return c.getPackageManager().getActivityIcon(cn);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    public static boolean isInstalled(Context c, String component) {
        return label(c, component) != null;
    }
}
