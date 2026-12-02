package com.splitscreenx.auto.bridge;

import android.annotation.TargetApi;
import android.content.AttributionSource;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Build;
import android.os.Process;

/**
 * Context that reports the package of the calling uid (com.android.shell under Shizuku-adb),
 * because system services such as DisplayManagerService verify that the package name sent with
 * a request belongs to the caller. Same idea as scrcpy's FakeContext.
 */
final class ShellContext extends ContextWrapper {
    private final String pkg;

    ShellContext(Context base, String pkg) {
        super(base);
        this.pkg = pkg;
    }

    @Override
    public String getPackageName() {
        return pkg;
    }

    @Override
    public String getOpPackageName() {
        return pkg;
    }

    @Override
    public Context getApplicationContext() {
        return this;
    }

    @TargetApi(31)
    @Override
    public AttributionSource getAttributionSource() {
        if (Build.VERSION.SDK_INT < 31) return super.getAttributionSource();
        return new AttributionSource.Builder(Process.myUid()).setPackageName(pkg).build();
    }
}
