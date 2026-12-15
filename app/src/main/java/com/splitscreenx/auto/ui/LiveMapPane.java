package com.splitscreenx.auto.ui;

import android.content.Context;
import android.view.Gravity;
import android.webkit.*;
import android.widget.*;
import com.splitscreenx.auto.*;

/** Optional Waze web map, isolated from YouTube sharing and WebPane's last URL. */
final class LiveMapPane extends LinearLayout {
    private WebView view;
    private final Runnable retry;

    LiveMapPane(Context context, Runnable retry) {
        super(context);
        this.retry = retry;
        setOrientation(VERTICAL);
        setBackgroundColor(Ui.BG);
        TextView label = Ui.text(context, Tr.s(context, R.string.live_map_label), 12, Ui.TEXT_DIM);
        label.setGravity(Gravity.CENTER);
        addView(label, new LayoutParams(-1, Ui.dp(context, 32)));
        try {
            view = new WebView(context);
            view.getSettings().setJavaScriptEnabled(true);
            view.getSettings().setDomStorageEnabled(true);
            view.getSettings().setAllowFileAccess(false);
            view.getSettings().setAllowContentAccess(false);
            view.getSettings().setGeolocationEnabled(false);
            view.setWebViewClient(new WebViewClient() {
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                    return r.isForMainFrame() || !"https".equals(r.getUrl().getScheme());
                }
                public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail detail) {
                    error();
                    return true;
                }
                public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                    if (r.isForMainFrame() || "embed.waze.com".equals(r.getUrl().getHost())
                            && r.getUrl().getPath() != null && r.getUrl().getPath().endsWith("/iframe"))
                        post(() -> { if (view == v) error(); });
                }
            });
            addView(view, new LayoutParams(-1, 0, 1f));
            String coords = new Prefs(context).mapCenter();
            String html = "<!doctype html><meta name=viewport content='width=device-width,initial-scale=1'>"
                    + "<style>body{margin:0}iframe{width:100vw;height:100vh;border:0;display:block}</style>"
                    + "<iframe title='Waze Live Map' src='https://embed.waze.com/iframe?zoom=13&amp;lat="
                    + coords.replace(",", "&amp;lon=") + "'></iframe>";
            view.loadDataWithBaseURL("https://splitx.invalid/", html, "text/html", "UTF-8", null);
        } catch (RuntimeException e) { error(); }
    }

    void visible(boolean shown) {
        if (view == null) return;
        if (shown) view.onResume(); else view.onPause();
    }

    private void error() {
        close();
        addView(Ui.button(getContext(), Tr.s(getContext(), R.string.action_retry), v -> retry.run()));
    }

    void close() {
        if (view == null) return;
        WebView old = view;
        view = null;
        removeView(old);
        old.destroy();
    }
}
