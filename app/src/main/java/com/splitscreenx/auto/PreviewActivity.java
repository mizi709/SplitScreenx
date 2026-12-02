package com.splitscreenx.auto;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import com.splitscreenx.auto.sim.CarProfile;
import com.splitscreenx.auto.sim.CarSimLayout;
import com.splitscreenx.auto.ui.SplitLayout;

/**
 * Runs the exact same split view on the phone screen, to test without a car. With
 * {@link #EXTRA_SIM_PROFILE} it imitates a car screen ({@link CarSimLayout}): car pixels, car
 * density, Android Auto-like rail and the 30 fps stream rate, scaled to fit the phone.
 */
public class PreviewActivity extends Activity {
    public static final String EXTRA_SIM_PROFILE = "sim_profile";

    private SplitLayout layout;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Tr.wrap(base));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        CarProfile profile = CarProfile.get(getIntent().getIntExtra(EXTRA_SIM_PROFILE, -1));
        if (profile != null) {
            setRequestedOrientation(profile.portrait() ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            CarSimLayout sim = new CarSimLayout(this, CarSimLayout.carContext(this, profile), profile);
            layout = sim.split();
            setContentView(sim);
            L.i("Car simulation " + profile.size());
        } else {
            layout = new SplitLayout(this, false);
            setContentView(layout);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        immersive();
        layout.onHostResume();
    }

    @Override
    protected void onPause() {
        layout.onHostPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        layout.release();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    @Override
    public void onBackPressed() {
        if (layout.isOverlayOpen()) layout.closeOverlay();
        else super.onBackPressed();
    }

    private void immersive() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }
}
