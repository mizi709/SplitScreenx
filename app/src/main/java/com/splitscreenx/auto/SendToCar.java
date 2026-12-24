package com.splitscreenx.auto;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Handler;
import android.os.Looper;

import com.splitscreenx.auto.bridge.ShellBridge;
import com.splitscreenx.auto.ui.SplitLayout;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * "Send to car": takes the app the user is looking at on the phone and shows it in a car pane,
 * moving its running task (same video, same route) instead of starting it again.
 */
public final class SendToCar {

    public interface Callback {
        void onResult(String message, boolean ok);
    }

    /** Never sent: system UI and Android Auto's own phone screen. */
    private static final List<String> EXCLUDED = Arrays.asList(
            "com.android.systemui",
            "com.google.android.projection.gearhead");

    static final class Pick {
        String pkg;
        String comp;
        int user;
    }

    private SendToCar() {
    }

    /**
     * Main thread. {@code cb} runs on the main thread.
     *
     * @param fromTile true: the app visible behind Quick Settings (then the shade is closed);
     *                 false: the app used last before ours (from the remote screen)
     */
    public static void send(Context ctx, boolean fromTile, Callback cb) {
        Context app = ctx.getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        ShellBridge.get().withService(6000, svc -> {
            if (svc == null) {
                main.post(() -> cb.onResult(Tr.s(app, R.string.send_need_shizuku), false));
                return;
            }
            String list = "";
            try {
                list = svc.tasksOn(0);
            } catch (Throwable t) {
                L.w("Send to car: tasksOn failed: " + t);
            }
            Pick p = pick(app, list, !fromTile);
            if (p == null) L.i("Send to car: no app on the phone screen; tasks=" + String.valueOf(list).replace('\n', ' '));
            if (fromTile) {
                try {
                    svc.collapsePanels(); // so the result toast and the phone home screen are visible
                } catch (Throwable ignored) {
                }
            }
            main.post(() -> {
                if (p == null) cb.onResult(Tr.s(app, R.string.send_no_app), false);
                else apply(app, p, cb);
            });
        });
    }

    static Pick pick(Context c, String list, boolean allowHidden) {
        Set<String> skip = homePackages(c);
        skip.addAll(EXCLUDED);
        skip.add(c.getPackageName());
        TaskPicker.Task task = TaskPicker.pick(list, skip, allowHidden);
        if (task == null) return null;
        Pick p = new Pick();
        p.pkg = task.pkg;
        p.user = task.user == android.os.Process.myUid() / 100000 ? -1 : task.user;
        Intent li = c.getPackageManager().getLaunchIntentForPackage(task.pkg);
        p.comp = li != null && li.getComponent() != null ? li.getComponent().flattenToShortString() : task.component;
        return p;
    }

    private static void apply(Context app, Pick p, Callback cb) {
        Prefs prefs = new Prefs(app);
        int slot = AppList.NAV_PACKAGES.contains(p.pkg) ? Prefs.SLOT_NAV : Prefs.SLOT_MEDIA;
        for (int s : new int[]{Prefs.SLOT_NAV, Prefs.SLOT_MEDIA}) {
            String cur = prefs.component(s);
            if (cur != null && cur.startsWith(p.pkg + "/") && prefs.user(s) == p.user) slot = s; // already there
        }
        String label = AppList.targetLabel(app, p.comp, p.user);
        String where = Tr.s(app, slot == Prefs.SLOT_NAV ? R.string.kind_map : R.string.kind_media);
        SplitLayout live = SplitLayout.live();
        L.i("Send to car: " + p.comp + " user " + p.user + " -> slot " + slot + (live != null ? " (live)" : " (saved)"));
        if (live != null) {
            live.setPaneTarget(slot, p.comp, p.user, true);
            cb.onResult(Tr.s(app, R.string.send_done, label, where), true);
        } else {
            prefs.setTarget(slot, p.comp, p.user);
            cb.onResult(Tr.s(app, R.string.send_saved, label, where), true);
        }
    }

    private static Set<String> homePackages(Context c) {
        Set<String> out = new HashSet<>();
        try {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            for (ResolveInfo ri : c.getPackageManager().queryIntentActivities(i, 0)) {
                if (ri.activityInfo != null) out.add(ri.activityInfo.packageName);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }
}
