package com.splitscreenx.auto.car;

import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

import com.google.android.apps.auto.sdk.CarActivity;
import com.google.android.apps.auto.sdk.CarUiController;
import com.splitscreenx.auto.L;
import com.splitscreenx.auto.bridge.ShellBridge;
import com.splitscreenx.auto.ui.SplitLayout;

/**
 * Runs on the car screen inside Android Auto (legacy projection API). Hosts the split view.
 * Virtual displays survive onPause/onStop (e.g. switching to another Android Auto app) and are
 * only released in onDestroy (Android Auto disconnected / activity finished).
 *
 * Every call into our own UI is guarded: an exception here would crash the app process, which
 * Android Auto reports as "SplitScreenX has stopped" and closes the projection.
 */
public class SplitCarActivity extends CarActivity {

    private SplitLayout layout;
    private boolean resumed;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Handle every configuration change ourselves (day/night, density, size); recreating the
        // activity would tear down the virtual displays.
        setIgnoreConfigChanges(0xFFFFFFFF);
        try {
            ShellBridge.get().start();
            layout = new SplitLayout(this);
            setContentView(layout);
        } catch (Throwable t) {
            L.e("Car UI init failed", t);
            layout = null;
            TextView tv = new TextView(this);
            tv.setText("SplitScreenX gagal dimulakan:\n" + t + "\n\nBuka SplitScreenX di telefon → Log diagnostik.");
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(18);
            tv.setGravity(Gravity.CENTER);
            tv.setBackgroundColor(Color.BLACK);
            setContentView(tv);
        }
        hideCarChrome();
        L.i("Car activity created");
    }

    private void hideCarChrome() {
        try {
            CarUiController ui = getCarUiController();
            ui.getStatusBarController().hideAppHeader();
            ui.getMenuController().hideMenuButton();
        } catch (Throwable t) {
            L.w("Car UI controller: " + t);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        resumed = true;
        hideCarChrome();
        try {
            if (layout != null) layout.onHostResume();
        } catch (Throwable t) {
            L.e("onHostResume", t);
        }
    }

    @Override
    public void onPause() {
        resumed = false;
        try {
            if (layout != null) layout.onHostPause();
        } catch (Throwable t) {
            L.e("onHostPause", t);
        }
        super.onPause();
    }

    @Override
    public void onDestroy() {
        try {
            if (layout != null) layout.release();
        } catch (Throwable t) {
            L.e("release", t);
        }
        layout = null;
        L.i("Car activity destroyed");
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus, boolean inTouchMode) {
        super.onWindowFocusChanged(hasFocus, inTouchMode);
        if (hasFocus && resumed) hideCarChrome();
    }

    @Override
    public void onBackPressed() {
        try {
            if (layout != null && layout.handleBack()) return;
        } catch (Throwable t) {
            L.e("handleBack", t);
        }
        super.onBackPressed();
    }
}
