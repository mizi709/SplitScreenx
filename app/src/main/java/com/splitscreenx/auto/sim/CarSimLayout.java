package com.splitscreenx.auto.sim;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;
import com.splitscreenx.auto.ui.SplitLayout;
import com.splitscreenx.auto.ui.Ui;

/**
 * Imitates a car screen on the phone: the split layout is laid out at the car's pixel size and
 * density (with an Android Auto-like rail), then the whole "car screen" is scaled to fit the
 * phone and centred. View scaling also maps touches back to car pixels, so the panes, their
 * virtual displays and the touch injection behave as on that head unit.
 *
 * It does NOT simulate the Android Auto connection itself: apps that detect Android Auto (Waze
 * companion UI, YT Auto) behave as if no car was connected. Use the DHU or the car for that.
 */
public class CarSimLayout extends FrameLayout {

    private final CarProfile profile;
    private final FrameLayout screen;
    private final SplitLayout split;
    private final int railPx;

    /**
     * @param carContext context whose resources use the car density (see {@link #carContext})
     */
    public CarSimLayout(Context phoneContext, Context carContext, CarProfile profile) {
        super(phoneContext);
        this.profile = profile;
        setBackgroundColor(0xFF05070C);

        screen = new FrameLayout(carContext);
        screen.setBackgroundColor(Color.BLACK);
        railPx = Ui.dp(carContext, 72);

        // Android Auto rail (right side, like a right-hand-drive car) or bottom bar on portrait screens
        LinearLayout rail = new LinearLayout(carContext);
        rail.setOrientation(profile.portrait() ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        rail.setGravity(Gravity.CENTER);
        rail.setBackgroundColor(0xFF0B0F17);
        int[] colors = {0xFF4FC3F7, 0xFFE53935, 0xFFFB8C00, 0xFF43A047};
        for (int c : colors) {
            View dot = new View(carContext);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(c);
            dot.setBackground(g);
            int s = Ui.dp(carContext, 40);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            int m = Ui.dp(carContext, 8);
            lp.setMargins(m, m, m, m);
            rail.addView(dot, lp);
        }
        int appW = profile.portrait() ? profile.width : profile.width - railPx;
        int appH = profile.portrait() ? profile.height - railPx : profile.height;
        FrameLayout.LayoutParams railLp = profile.portrait()
                ? new FrameLayout.LayoutParams(profile.width, railPx, Gravity.BOTTOM)
                : new FrameLayout.LayoutParams(railPx, profile.height, Gravity.END);
        screen.addView(rail, railLp);

        // car=true: 30 fps like the Android Auto stream; standard rendering (view scaling of a
        // SurfaceView is not reliable on every Android version)
        split = new SplitLayout(carContext, true, false);
        screen.addView(split, new FrameLayout.LayoutParams(appW, appH, Gravity.TOP | Gravity.START));

        TextView banner = Ui.text(carContext, Tr.s(carContext, R.string.sim_banner, profile.size()), 13, Color.WHITE);
        banner.setBackgroundColor(0xB0000000);
        int p = Ui.dp(carContext, 8);
        banner.setPadding(p, p / 2, p, p / 2);
        screen.addView(banner, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        new Handler(Looper.getMainLooper()).postDelayed(() -> banner.setVisibility(GONE), 6000);

        addView(screen);
    }

    /** Resources with the car's density / size, so dp-based sizes match the head unit. */
    public static Context carContext(Context phone, CarProfile p) {
        android.content.res.Configuration conf = new android.content.res.Configuration(
                phone.getResources().getConfiguration());
        conf.densityDpi = p.dpi;
        conf.screenWidthDp = p.width * 160 / p.dpi;
        conf.screenHeightDp = p.height * 160 / p.dpi;
        conf.smallestScreenWidthDp = Math.min(conf.screenWidthDp, conf.screenHeightDp);
        conf.orientation = p.portrait() ? android.content.res.Configuration.ORIENTATION_PORTRAIT
                : android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        Context c = phone.createConfigurationContext(conf);
        return new android.view.ContextThemeWrapper(c, android.R.style.Theme_DeviceDefault_NoActionBar);
    }

    public SplitLayout split() {
        return split;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec));
        screen.measure(MeasureSpec.makeMeasureSpec(profile.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(profile.height, MeasureSpec.EXACTLY));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        screen.layout(0, 0, profile.width, profile.height);
        float scale = Math.min((float) w / profile.width, (float) h / profile.height);
        screen.setPivotX(0);
        screen.setPivotY(0);
        screen.setScaleX(scale);
        screen.setScaleY(scale);
        screen.setTranslationX((w - profile.width * scale) / 2f);
        screen.setTranslationY((h - profile.height * scale) / 2f);
    }
}
