package com.splitscreenx.auto;

import android.app.Activity;
import android.os.Bundle;
import com.splitscreenx.auto.ui.SplitLayout;

public class PreviewActivity extends Activity {
    private SplitLayout view;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (SplitLayout.inCar()) { finish(); return; }
        view = new SplitLayout(this,false);
        setContentView(view);
    }
    @Override protected void onResume() {
        super.onResume();
        if (view == null || SplitLayout.current() != view) finish();
        else {
            view.phoneWindow(isInMultiWindowMode());
            view.onHostResume();
        }
    }
    @Override public void onMultiWindowModeChanged(boolean multi, android.content.res.Configuration cfg) {
        super.onMultiWindowModeChanged(multi, cfg);
        if (view != null) view.phoneWindow(multi);
    }
    // Focus can move to Waze while our own activity remains visible.
    @Override protected void onStop() {
        if (view != null) view.onHostPause();
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (view != null) view.release();
        super.onDestroy();
    }
}
