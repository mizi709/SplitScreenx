package com.splitscreenx.auto.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.splitscreenx.auto.AppList;
import com.splitscreenx.auto.Prefs;
import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;

import java.util.List;

/**
 * Phone-side app chooser for a pane (setup screen and car remote). Saves the choice and, when a
 * split screen is live in the car, switches that pane right away.
 */
public final class AppPicker {

    public interface Done {
        void onPicked(AppList.Entry e);
    }

    private AppPicker() {
    }

    public static void show(Activity a, Prefs prefs, int slot, Done done) {
        Toast.makeText(a, Tr.s(a, R.string.loading_apps), Toast.LENGTH_SHORT).show();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            List<AppList.Entry> apps = AppList.load(a, slot);
            main.post(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                ArrayAdapter<AppList.Entry> ad = new ArrayAdapter<AppList.Entry>(a, 0, apps) {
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
                        String sfx = (e.suggested() ? "  ★" : "")
                                + (e.carOnlyVideo() && slot == Prefs.SLOT_MEDIA
                                ? "  " + Tr.s(ctx, R.string.picker_car_only_video) : "");
                        TextView tv = Ui.text(ctx, e.displayLabel(ctx) + sfx, 16, Ui.TEXT);
                        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
                        lp.leftMargin = Ui.dp(ctx, 14);
                        r.addView(tv, lp);
                        return r;
                    }
                };
                new AlertDialog.Builder(a)
                        .setTitle(Tr.s(a, slot == Prefs.SLOT_NAV ? R.string.picker_for_map : R.string.picker_for_media))
                        .setAdapter(ad, (d, which) -> {
                            AppList.Entry e = apps.get(which);
                            int os = slot == Prefs.SLOT_NAV ? Prefs.SLOT_MEDIA : Prefs.SLOT_NAV;
                            String other = prefs.component(os);
                            if (other != null && !AppList.NATIVE_WEB.equals(e.component)
                                    && other.startsWith(e.pkg + "/") && prefs.user(os) == e.user) {
                                Toast.makeText(a, Tr.s(a, R.string.picker_taken, e.label), Toast.LENGTH_LONG).show();
                                return;
                            }
                            SplitLayout live = SplitLayout.live();
                            if (live != null) live.setPaneTarget(slot, e.component, e.user, false);
                            else prefs.setTarget(slot, e.component, e.user);
                            if (done != null) done.onPicked(e);
                        })
                        .setNegativeButton(Tr.s(a, R.string.action_cancel), null)
                        .show();
            });
        }, "splitx-apps").start();
    }
}
