package com.splitscreenx.auto.car;

import com.google.android.apps.auto.sdk.CarActivity;
import com.google.android.apps.auto.sdk.CarActivityService;

/** Entry point Android Auto binds to (CATEGORY_PROJECTION). */
public class SplitCarService extends CarActivityService {
    @Override
    public Class<? extends CarActivity> getCarActivity() {
        return SplitCarActivity.class;
    }
}
