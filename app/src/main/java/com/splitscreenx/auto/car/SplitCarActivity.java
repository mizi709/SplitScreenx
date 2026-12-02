package com.splitscreenx.auto.car;

import android.os.Bundle;

import com.google.android.apps.auto.sdk.CarActivity;
import com.google.android.apps.auto.sdk.CarUiController;
import com.splitscreenx.auto.L;
import com.splitscreenx.auto.bridge.ShellBridge;
import com.splitscreenx.auto.ui.SplitLayout;

/**
 * Runs on the car screen inside Android Auto (legacy projection API). Hosts the split view.
 * Virtual displays survive onPause/onStop (e.g. switching to another Android Auto app) and are
 * only released in onDestroy (Android Auto disconnected / activity finished).
 */
public class SplitCarActivity extends CarActivity {

    private SplitLayout layout;
    private boolean resumed;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Handle every configuration change ourselves; recreating would kill the virtual displays.
        setIgnoreConfigChanges(0xFFFFFFFF);
        ShellBridge.get().start();
        layout = new SplitLayout(this);
        setContentView(layout);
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
        if (layout != null) layout.onHostResume();
    }

    @Override
    public void onPause() {
        resumed = false;
        if (layout != null) layout.onHostPause();
        super.onPause();
    }

    @Override
    public void onDestroy() {
        if (layout != null) layout.release();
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
        if (layout != null && layout.handleBack()) return;
        super.onBackPressed();
    }
}
