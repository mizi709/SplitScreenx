package com.splitscreenx.auto.ui;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.view.*;
import android.widget.*;
import com.splitscreenx.auto.L;
import static com.splitscreenx.auto.App.lang;

/** View-only sharing. No ImageReader, file, remote transport or touch injection. */
final class MapWindow extends FrameLayout implements TextureView.SurfaceTextureListener {
    private final MapShare service;
    private final TextureView texture;
    private final TextView note;
    private Surface output;
    private int srcW, srcH;
    private boolean first, hidden, closed;
    private final Runnable settle = this::supply;
    private final Runnable slow = () -> warn();
    MapWindow(Context c,MapShare service) {
        super(c);
        this.service=service;
        setBackgroundColor(0xff000000);
        texture = new TextureView(c);
        texture.setSurfaceTextureListener(this);
        addView(texture,new LayoutParams(-1,-1,Gravity.CENTER));
        note=Ui.text(c,lang(c,"Waiting for shared window","Menunggu tetingkap dikongsi"),14,Ui.TEXT);
        note.setBackgroundColor(Ui.BG);
        note.setGravity(Gravity.CENTER);
        addView(note,new LayoutParams(-1,-1));
        postDelayed(slow,10000);
    }
    private void warn() {
        if (!closed && !first && !hidden) note.setText(lang(getContext(),
                "No frames. Check sharing on your phone.","Tiada bingkai. Semak perkongsian pada telefon."));
    }
    void visibility(boolean visible) {
        hidden=!visible;
        if (hidden) note.setText(lang(getContext(),"Keep Waze visible on your phone","Kekalkan Waze di skrin telefon"));
        note.setVisibility(first && visible ? GONE : VISIBLE);
    }
    void source(int w,int h) {
        if (w<2 || h<2 || w==srcW && h==srcH) return;
        srcW=w; srcH=h;
        requestLayout();
    }
    @Override protected void onMeasure(int ws,int hs) {
        super.onMeasure(ws,hs);
        int w=getMeasuredWidth(), h=getMeasuredHeight();
        if (srcW<=0 || srcH<=0 || w<2 || h<2) return;
        float scale=Math.min((float)w/srcW,(float)h/srcH);
        texture.measure(MeasureSpec.makeMeasureSpec(Math.max(2,Math.round(srcW*scale)),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(2,Math.round(srcH*scale)),MeasureSpec.EXACTLY));
    }
    private void supply() {
        if (!closed && output!=null) service.output(output,texture.getWidth(),texture.getHeight());
    }
    public void onSurfaceTextureAvailable(SurfaceTexture st,int w,int h) {
        if (closed) return;
        output=new Surface(st);
        supply();
    }
    public void onSurfaceTextureSizeChanged(SurfaceTexture st,int w,int h) {
        removeCallbacks(settle);
        postDelayed(settle,180);
    }
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        if (!closed && !first) {
            first=true;
            removeCallbacks(slow);
            if (!hidden) note.setVisibility(GONE);
            L.i("Map share first frame");
        }
    }
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        removeCallbacks(settle);
        service.detach();
        if (output!=null) output.release();
        output=null;
        first=false;
        return true;
    }
    void close() {
        closed=true;
        removeCallbacks(slow);
        removeCallbacks(settle);
        if(output!=null) output.release();
        output=null;
    }
}
