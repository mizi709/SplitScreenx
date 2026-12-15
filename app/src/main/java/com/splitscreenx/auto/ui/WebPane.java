package com.splitscreenx.auto.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.splitscreenx.auto.L;
import com.splitscreenx.auto.Prefs;
import com.splitscreenx.auto.R;
import com.splitscreenx.auto.Tr;

import java.net.URLEncoder;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Native pane: a WebView drawn by SplitScreenX itself inside its Android Auto window, the way
 * Fermata Auto and YT Auto render their content. No virtual display, no other app, no Shizuku:
 * video is decoded straight into the car window that Android Auto encodes.
 *
 * Links that would leave the browser (intent:, vnd.youtube:, market:) are blocked: they would open
 * an app on the phone instead of the car.
 */
public class WebPane extends FrameLayout {

    public static final String HOME = "https://m.youtube.com/";
    private static final Pattern URL = Pattern.compile("https?://\\S+", Pattern.CASE_INSENSITIVE);
    private static final List<WebPane> LIVE = new CopyOnWriteArrayList<>();
    private static Bitmap poster;

    private final Prefs prefs;
    private final int slot;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final FrameLayout content;
    private final FrameLayout fullHolder;
    private final LinearLayout bar;
    private final TextView title;
    private WebView web;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;
    private boolean destroyed;
    private int renderCrashes;

    public WebPane(Context c, Prefs prefs, int slot) {
        super(c);
        this.prefs = prefs;
        this.slot = slot;
        setBackgroundColor(Color.BLACK);

        LinearLayout column = new LinearLayout(c);
        column.setOrientation(LinearLayout.VERTICAL);
        addView(column, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(Ui.BG);
        int p = Ui.dp(c, 4);
        bar.setPadding(p, p, p, p);
        bar.addView(barButton(c, "◀", v -> back()));
        bar.addView(barButton(c, "⌂", v -> load(HOME)));
        bar.addView(barButton(c, "⟳", v -> reload()));
        title = Ui.text(c, "", 13, Ui.TEXT_DIM);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(c, 8);
        bar.addView(title, tlp);
        column.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(c, 48)));

        content = new FrameLayout(c);
        column.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // HTML5 fullscreen (YouTube's fullscreen button): fills this pane, not the whole car screen
        fullHolder = new FrameLayout(c);
        fullHolder.setBackgroundColor(Color.BLACK);
        fullHolder.setVisibility(GONE);
        addView(fullHolder, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private static Button barButton(Context c, String label, View.OnClickListener l) {
        Button b = Ui.button(c, label, l);
        b.setTextSize(18);
        b.setMinWidth(0);
        b.setMinimumWidth(Ui.dp(c, 56));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(c, 56), LinearLayout.LayoutParams.MATCH_PARENT);
        lp.rightMargin = Ui.dp(c, 4);
        b.setLayoutParams(lp);
        return b;
    }

    // ------------------------------------------------------------------ public API

    /** Creates the browser (once) and opens the saved / pending page. */
    public void start() {
        if (destroyed) return;
        if (!LIVE.contains(this)) LIVE.add(this);
        if (web == null && !createWebView()) return;
        if (web.getUrl() == null) load(prefs.webUrl(slot));
    }

    public void load(String input) {
        if (destroyed) return;
        if (web == null && !createWebView()) return;
        exitFullscreen();
        String url = normalize(input);
        L.i("Web pane " + slot + ": open " + url);
        web.loadUrl(url);
    }

    public void reload() {
        if (web != null) web.reload();
        else start();
    }

    /** @return true if consumed (left fullscreen or went back a page). */
    public boolean back() {
        if (customView != null) {
            exitFullscreen();
            return true;
        }
        if (web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return false;
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        LIVE.remove(this);
        exitFullscreen();
        WebView w = web;
        web = null;
        if (w != null) {
            try {
                w.stopLoading();
                w.loadUrl("about:blank"); // stops audio/video at once
                content.removeView(w);
                w.destroy();
            } catch (Throwable t) {
                L.w("WebView destroy: " + t);
            }
        }
    }

    /**
     * Opens a link / search from the phone in every live web pane, and remembers it for the panes
     * that use the web pane, so it also opens when the car screen starts later.
     *
     * @return number of panes that opened it now
     */
    public static int openEverywhere(Context c, String input) {
        String url = normalize(input);
        Prefs prefs = new Prefs(c);
        for (int s = 0; s < prefs.count(); s++) {
            if (com.splitscreenx.auto.AppList.NATIVE_WEB.equals(prefs.component(s))) prefs.setWebUrl(s, url);
        }
        int n = 0;
        for (WebPane p : LIVE) {
            if (p.destroyed) continue;
            n++;
            p.main.post(() -> p.load(url));
        }
        return n;
    }

    /**
     * Phone → car: opens a link / search in the YouTube/Web pane. With no such pane, the media pane
     * becomes one (right away if the car screen is live). Main thread.
     *
     * @return message to show
     */
    public static String sendFromPhone(Context c, String input) {
        Prefs prefs = new Prefs(c);
        String web = com.splitscreenx.auto.AppList.NATIVE_WEB;
        boolean configured = web.equals(prefs.component(Prefs.SLOT_MEDIA)) || web.equals(prefs.component(Prefs.SLOT_NAV))
                || (prefs.triple() && web.equals(prefs.component(Prefs.SLOT_EXTRA)));
        int n = openEverywhere(c, input);
        if (n == 0 && !configured) {
            if (com.splitscreenx.auto.AppList.direct(prefs.component(Prefs.SLOT_MEDIA)))
                return Tr.s(c, R.string.surface_share);
            prefs.setWebUrl(Prefs.SLOT_MEDIA, normalize(input));
            SplitLayout live = SplitLayout.live();
            if (live != null) {
                live.setPaneTarget(Prefs.SLOT_MEDIA, web, -1, false);
                return Tr.s(c, R.string.web_sent);
            }
            prefs.setTarget(Prefs.SLOT_MEDIA, web, -1);
            return Tr.s(c, R.string.web_set_media);
        }
        return Tr.s(c, n > 0 ? R.string.web_sent : R.string.web_saved);
    }

    /** Link / address / search words → URL (search = YouTube search). */
    public static String normalize(String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty()) return HOME;
        Matcher m = URL.matcher(s);
        if (m.find()) return m.group();
        if (s.startsWith("about:")) return s;
        if (!s.contains(" ") && s.contains(".") && !s.endsWith(".")) return "https://" + s;
        try {
            return "https://m.youtube.com/results?search_query=" + URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return HOME;
        }
    }

    // ------------------------------------------------------------------ browser

    private boolean createWebView() {
        WebView w;
        try {
            w = new WebView(getContext());
        } catch (Throwable t) {
            // e.g. Android System WebView disabled / updating
            L.e("Web pane " + slot + ": WebView unavailable", t);
            TextView err = Ui.text(getContext(), Tr.s(getContext(), R.string.web_unavailable, String.valueOf(t)), 15, Ui.WARN);
            err.setGravity(Gravity.CENTER);
            content.removeAllViews();
            content.addView(err, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            return false;
        }
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        // Same page as mobile Chrome (some sites serve a reduced page to the "wv" user agent).
        String ua = s.getUserAgentString();
        if (ua != null) s.setUserAgentString(ua.replace("; wv)", ")").replace(" Version/4.0", ""));
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(w, true);
        w.setBackgroundColor(Color.BLACK);
        w.setWebViewClient(new Client());
        w.setWebChromeClient(new Chrome());
        content.removeAllViews();
        content.addView(w, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        web = w;
        return true;
    }

    private void exitFullscreen() {
        if (customView == null) return;
        fullHolder.removeView(customView);
        fullHolder.setVisibility(GONE);
        customView = null;
        WebChromeClient.CustomViewCallback cb = customCallback;
        customCallback = null;
        if (cb != null) {
            try {
                cb.onCustomViewHidden();
            } catch (Throwable ignored) {
            }
        }
    }

    private final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri u = request.getUrl();
            String scheme = u == null ? null : u.getScheme();
            if (scheme == null) return true;
            switch (scheme.toLowerCase(java.util.Locale.ROOT)) {
                case "http":
                case "https":
                case "about":
                case "data":
                case "blob":
                    return false;
                default:
                    L.i("Web pane " + slot + ": blocked " + scheme + ": link (it would open an app on the phone)");
                    return true;
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) prefs.setWebUrl(slot, url);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // Returning false would kill our whole process (and with it the Android Auto screen).
            L.w("Web pane " + slot + ": browser renderer gone (crash=" + detail.didCrash() + ")");
            if (view == web) {
                web = null;
                content.removeView(view);
                try {
                    view.destroy();
                } catch (Throwable ignored) {
                }
                if (++renderCrashes <= 3) {
                    main.postDelayed(() -> {
                        if (!destroyed && web == null && createWebView()) load(prefs.webUrl(slot));
                    }, 500);
                }
            }
            return true;
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }
            customView = view;
            customCallback = callback;
            fullHolder.addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            fullHolder.setVisibility(VISIBLE);
        }

        @Override
        public void onHideCustomView() {
            exitFullscreen();
        }

        @Override
        public Bitmap getDefaultVideoPoster() {
            // some WebView versions crash on a null poster
            if (poster == null) poster = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            return poster;
        }

        @Override
        public void onReceivedTitle(WebView view, String t) {
            title.setText(t);
        }

        // No dialogs on the car screen: page dialogs are dismissed.
        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
            result.cancel();
            return true;
        }

        @Override
        public boolean onJsBeforeUnload(WebView view, String url, String message, JsResult result) {
            result.confirm();
            return true;
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            request.deny();
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            callback.invoke(origin, false, false);
        }
    }
}
