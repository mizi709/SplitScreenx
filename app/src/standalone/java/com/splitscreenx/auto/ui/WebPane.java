package com.splitscreenx.auto.ui;

import android.content.Context;
import android.net.Uri;
import android.webkit.*;
import android.widget.*;
import static com.splitscreenx.auto.App.lang;

/** In-process parked fallback adapted from the v2 native pane. No JS bridge or external intents. */
final class WebPane extends LinearLayout {
    private WebView view;
    private static final String HOME="https://m.youtube.com/";
    WebPane(Context c, Runnable stop, Runnable failed) {
        super(c);
        setOrientation(VERTICAL);
        LinearLayout bar=new LinearLayout(c);
        bar.addView(Ui.button(c,lang(c,"Back","Kembali"),v->back(stop)),new LayoutParams(0,-1,1));
        bar.addView(Ui.button(c,"YouTube",v->{if(view!=null)view.loadUrl(HOME);}),new LayoutParams(0,-1,1));
        bar.addView(Ui.button(c,lang(c,"Stop","Henti"),v->stop.run()),new LayoutParams(0,-1,1));
        addView(bar,new LayoutParams(-1,Ui.dp(c,48)));
        view=new WebView(c);
        try {
            WebSettings s=view.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setAllowFileAccess(false);
            s.setAllowContentAccess(false);
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            s.setMediaPlaybackRequiresUserGesture(true);
            s.setGeolocationEnabled(false);
            view.setWebViewClient(new WebViewClient(){
                @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest req){
                    Uri u=req.getUrl();
                    return !SessionPolicy.allowed(u.getScheme(),u.getHost()) || u.getUserInfo()!=null
                        || (u.getPort()!=-1 && u.getPort()!=443);
                }
                @Override public boolean onRenderProcessGone(WebView w,RenderProcessGoneDetail detail){
                    if(view==w){
                        view=null;
                        removeView(w);
                        w.destroy();
                        failed.run();
                    }
                    return true;
                }
            });
            addView(view,new LayoutParams(-1,0,1));
            view.loadUrl(HOME);
        } catch(RuntimeException e){ close(); throw e; }
    }
    void back(Runnable stop){
        if(view!=null && view.canGoBack()) view.goBack(); else stop.run();
    }
    void close(){
        WebView w=view;
        view=null;
        if(w!=null){
            removeView(w);
            try { w.stopLoading(); w.onPause(); } finally { w.destroy(); }
        }
    }
}
