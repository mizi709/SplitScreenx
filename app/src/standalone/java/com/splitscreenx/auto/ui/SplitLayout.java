package com.splitscreenx.auto.ui;

import android.content.*;
import android.os.PowerManager;
import android.view.*;
import android.widget.*;
import com.splitscreenx.auto.App;
import com.splitscreenx.auto.L;
import static com.splitscreenx.auto.App.lang;
import static com.splitscreenx.auto.ui.Ui.dp;

/** Two independent app services. Optional third panel only shows time and device status. */
public final class SplitLayout extends FrameLayout implements DividerView.Callback {
    public static final String VELA="app.vela";
    private boolean vela;
    public static final String MAP = "com.waze", VIDEO = "dev.begati.youtubeauto";
    private static SplitLayout car, preview;
    public static Runnable listener;
    public static void changed() { if (listener != null) listener.run(); }
    public static SplitLayout current() { return car != null ? car : preview; }
    public static boolean inCar() { return car != null; }
    public static boolean carReady() { return car != null && car.resumed && !car.released && !car.companion && !car.vela; }
    private MapWindow mirror;
    private final boolean projected;
    private final SharedPreferences prefs;
    private final PowerManager power;
    private final PowerManager.OnThermalStatusChangedListener thermal = this::temperature;
    private final RenderPolicy policy = new RenderPolicy();
    private final DividerView divider;
    private final FrameLayout mapBox, videoBox;
    private final LinearLayout clockBox;
    private final TextView heat;
    private final View guide;
    private CarSurfacePane map, video;
    private String mapError, videoError;
    private boolean resumed, released, stacked, flipped, third, eco, listening, mediaFocused;
    private boolean consent, multi, companion;
    private final Button stop;
    private final Runnable splitHint = () -> {
        if (!multi && !released && resumed) Toast.makeText(getContext(),
                lang(getContext(),"Use Recents to split SplitScreenX and Waze manually.",
                "Gunakan Recent Apps untuk buka SplitScreenX dan Waze secara split screen."),
                Toast.LENGTH_LONG).show();
    };
    private int level, frameRate;
    private WebPane web;
    private final SessionPolicy mapBudget=new SessionPolicy(), mediaBudget=new SessionPolicy();
    private final Runnable retryMedia=()->open(true), retryMap=()->open(false);
    private final Runnable sampleHeat=new Runnable(){
        public void run(){
            if (!resumed || released) return;
            try {
                int n=power.getCurrentThermalStatus();
                if(n!=level) temperature(n);
            } catch(RuntimeException ignored){}
            postDelayed(this,5000);
        }
    };

    private boolean parkedStart(){
        if (!SessionPolicy.mayStart(resumed,released,level,policy.stopped())) return false;
        return !policy.stopped() || policy.restart(level);
    }
    private void openWeb(){
        if (!parkedStart() || web!=null || video!=null) return;
        removeCallbacks(retryMedia);
        consent=false;
        videoError=null;
        videoBox.removeAllViews();
        try {
            web=new WebPane(getContext(),this::stopVideo,this::webFailed);
            videoBox.addView(web,new LayoutParams(-1,-1));
            changed();
        } catch(RuntimeException | LinkageError e){ webFailed(); }
    }
    private void webFailed(){
        L.w("YouTube Web renderer unavailable");
        stopVideo();
        Toast.makeText(getContext(),lang(getContext(),"WebView unavailable","WebView tidak tersedia"),Toast.LENGTH_SHORT).show();
    }
    private float ratio, pending;

    public SplitLayout(Context c, boolean projected) {
        super(c);
        this.projected = projected;
        prefs = App.get().getSharedPreferences("standalone", Context.MODE_PRIVATE);
        power = App.get().getSystemService(PowerManager.class);
        setBackgroundColor(Ui.BG);
        mapBox = new FrameLayout(c);
        videoBox = new FrameLayout(c);
        addView(mapBox);
        addView(videoBox);
        clockBox = new LinearLayout(c);
        clockBox.setGravity(Gravity.CENTER);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        clockBox.setBackgroundColor(Ui.CARD);
        TextClock clock = new TextClock(c);
        clock.setTextSize(25);
        clock.setTextColor(Ui.TEXT);
        clock.setFormat24Hour("HH:mm");
        clock.setFormat12Hour("h:mm a");
        clockBox.addView(clock);
        heat = Ui.text(c, "", 13, Ui.TEXT_DIM);
        clockBox.addView(heat);
        addView(clockBox);
        divider = new DividerView(c);
        divider.setCallback(this);
        addView(divider);
        guide = new View(c);
        guide.setBackgroundColor(Ui.ACCENT);
        guide.setVisibility(INVISIBLE);
        addView(guide);
        stop = Ui.button(c,lang(c,"Stop video","Henti video"),v -> stopVideo());
        stop.setVisibility(GONE);
        addView(stop);
        configure();
        if (projected) {
            if (preview != null) preview.release();
            if (car != null) car.release();
            car = this;
        } else preview = this;
        changed();
    }

    public void configure() {
        flipped = prefs.getBoolean("flip", false);
        third = prefs.getBoolean("third", false);
        eco = prefs.getBoolean("eco", false);
        ratio = RenderPolicy.clamp(prefs.getFloat("carRatio31", 1f/3f));
        boolean next=prefs.getBoolean("vela33",false);
        if (next!=vela) {
            removeCallbacks(retryMap);
            mapBudget.reset();
            if(projected) MapShare.end();
            if(map!=null) map.close();
            map=null;
            mapError=null;
            mapBox.removeAllViews();
            removeCallbacks(splitHint);
            vela=next;
            companion=false;
            mapBox.setVisibility(VISIBLE);
            divider.setVisibility(VISIBLE);
            stop.setVisibility(GONE);
            if(resumed && !released) {
                if(projected && !vela) promptShare();
                else open(false);
            }
        }
        if (projected) {
            companion=!vela && prefs.getBoolean("carCard32",false);
            if (companion) {
                MapShare.end();
                guide.setVisibility(INVISIBLE);
            }
            mapBox.setVisibility(companion ? GONE : VISIBLE);
            divider.setVisibility(companion ? GONE : VISIBLE);
            stop.setVisibility(companion && video!=null ? VISIBLE : GONE);
        }
        clockBox.setVisibility(!companion && third ? VISIBLE : GONE);
        requestLayout();
    }

    private void temperature(int status) {
        if (released) return;
        level = status;
        policy.update(status);
        heat.setText("Thermal " + level + (frameRate > 0 ? "  ·  AA " + frameRate + " fps" : ""));
        if (policy.stopped()) {
            consent = false;
            stopVideo();
            offerVideo();
        }
        requestLayout();
        changed();
    }

    public void setHostFrameRate(int fps) { frameRate = fps; temperature(level); }
    public String status(boolean media) {
        if (!media && projected && companion) return "internal map off · check dashboard";
        if (!media && projected && !vela) return mirror == null ? "share from phone" : "screen sharing";
        if (media && web!=null) return "YouTube Web · parked";
        if (media && policy.stopped()) return "thermal pause";
        CarSurfacePane pane = media ? video : map;
        String error = media ? videoError : mapError;
        return error != null ? error : pane == null ? "standby" : pane.status();
    }

    private void message(FrameLayout box, String title, String text, String button, OnClickListener click) {
        box.removeAllViews();
        Context c = getContext();
        ScrollView scroll = new ScrollView(c);
        scroll.setFillViewport(true);
        LinearLayout group = new LinearLayout(c);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setGravity(Gravity.CENTER);
        int pad = dp(c, 10);
        group.setPadding(pad,pad,pad,pad);
        group.addView(Ui.title(c,title,17));
        TextView sub = Ui.text(c,text,13,Ui.TEXT_DIM);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0,pad,0,pad);
        group.addView(sub);
        group.addView(Ui.accentButton(c,button,click));
        if (box==videoBox) {
            Button fallback=Ui.button(c,lang(c,"Parked · YouTube Web","Sudah parkir · YouTube Web"),v->openWeb());
            group.addView(fallback);
            if(consent) group.addView(Ui.button(c,lang(c,"Stop","Henti"),v->stopVideo()));
        }
        scroll.addView(group);
        box.addView(scroll,new LayoutParams(-1,-1));
    }

    private void offerVideo() {
        if (web != null || video != null || videoError != null || released) return;
        Context c = getContext();
        String note = policy.stopped() ? lang(c,"Cooling down. Retry below moderate.","Telefon panas. Cuba semula selepas sejuk.")
                : lang(c,"Video only while parked. Stop before driving.","Video ketika parkir sahaja. Hentikan sebelum memandu.");
        message(videoBox,"YT Auto",note,lang(c,"Parked · Start","Sudah parkir · Mula"),v -> {
            if (!parkedStart()) return;
            consent = true;
            open(true);
        });
    }

    public void phoneWindow(boolean enabled) {
        if (projected || released) return;
        multi = enabled;
        if (multi) removeCallbacks(splitHint);
        boolean next = !vela && multi && "handshake security rejected".equals(mapError);
        if (next == companion) return;
        companion = next;
        mapBox.setVisibility(next ? GONE : VISIBLE);
        clockBox.setVisibility(!next && third ? VISIBLE : GONE);
        divider.setVisibility(next ? GONE : VISIBLE);
        stop.setVisibility(next && video != null ? VISIBLE : GONE);
        guide.setVisibility(INVISIBLE);
        L.i("Phone multi-window video layout: " + next);
        requestLayout();
    }

    private void adjacent() {
        if (projected || released || !(getContext() instanceof android.app.Activity)) return;
        try {
            Intent launch=getContext().getPackageManager().getLaunchIntentForPackage(MAP);
            if (launch == null) throw new ActivityNotFoundException();
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT);
            getContext().startActivity(launch);
            removeCallbacks(splitHint);
            postDelayed(splitHint,1800);
        } catch (RuntimeException e) {
            L.w("Adjacent Waze: " + e.getClass().getSimpleName());
            splitHint.run();
        }
    }

    private void rejectedMap(FrameLayout box) {
        Context c=getContext();
        message(box,"Waze",lang(c,"Use the Android divider to adjust the two phone windows.",
                "Seret pembahagi Android untuk ubah saiz tetingkap telefon."),
                lang(c,"Split with Waze","Buka sebelah Waze"),v -> adjacent());
        phoneWindow(multi);
    }

    // Android Auto uses its own panel sizes, independent of the phone window manager.
    private void promptShare() {
        Context c=getContext();
        message(mapBox,"Waze",lang(c,"On your phone open SplitScreenX and share the Waze app only.",
                "Buka SplitScreenX pada telefon dan kongsi app Waze sahaja."),
                lang(c,"Exit split","Keluar"),v -> {
                    if (c instanceof com.splitscreenx.auto.car.SplitCarActivity)
                        ((com.splitscreenx.auto.car.SplitCarActivity)c).leaveSplit();
                });
    }
    void showShare(MapShare service) {
        mapBox.removeAllViews();
        mirror=new MapWindow(getContext(),service);
        mapBox.addView(mirror,new LayoutParams(-1,-1));
        changed();
    }
    void sourceSize(int w,int h) { if(mirror!=null) mirror.source(w,h); }
    void sourceVisible(boolean visible) { if(mirror!=null) mirror.visibility(visible); }
    void shareEnded() {
        if (vela && mirror==null) return;
        if (mirror!=null) mirror.close();
        mirror=null;
        mapBox.removeAllViews();
        if (!released && resumed && !vela) promptShare();
        changed();
    }

    private void open(boolean media) {
        if (released || !resumed || (media && (!consent || policy.stopped()))) return;
        if (media ? video != null || web != null : map != null) return;
        removeCallbacks(media ? retryMedia : retryMap);
        if (media) policy.beginVideo(eco);
        FrameLayout box = media ? videoBox : mapBox;
        box.removeAllViews();
        if (media) videoError = null; else mapError = null;
        CarSurfacePane pane = new CarSurfacePane(getContext(),media ? VIDEO : (vela ? VELA : MAP), reason -> {
            if (released) return;
            if (media) { video = null; videoError = reason; }
            else { map = null; mapError = reason; }
            if (media) {
                policy.endVideo();
                stop.setVisibility(GONE);
            }
            SessionPolicy budget=media ? mediaBudget : mapBudget;
            int delay=resumed && (media ? consent && !policy.stopped() : vela) ? budget.nextDelay(reason) : 0;
            if(delay>0) {
                L.i((media?"YT Auto":"Vela")+" retry in "+delay+" ms");
                postDelayed(media ? retryMedia : retryMap,delay);
            }
            if (!media && !vela && reason.startsWith("handshake security rejected")) rejectedMap(box);
            else message(box,media ? "YT Auto" : (vela ? "Vela" : "Waze"),reason+(delay>0 ? " · "+lang(getContext(),"reconnecting","menyambung semula") : ""),
                    lang(getContext(),"Retry","Cuba lagi"), v -> {budget.reset();open(media);});
            changed();
        });
        if (media) {
            video = pane;
            if (companion) stop.setVisibility(VISIBLE);
        } else map = pane;
        box.addView(pane, new LayoutParams(-1,-1));
        requestLayout();
        changed();
    }

    public void stopVideo() {
        removeCallbacks(retryMedia);
        mediaBudget.reset();
        policy.endVideo();
        if(web!=null){
            WebPane old=web; web=null;
            try {old.close();} catch(RuntimeException ignored){}
        }
        consent = false;
        stop.setVisibility(GONE);
        if (video != null) video.close();
        video = null;
        videoError = null;
        videoBox.removeAllViews();
        offerVideo();
        changed();
    }

    public boolean navigate(String geo) { return map != null && map.navigate(geo); }

    public void onHostResume() {
        if (released || resumed) return;
        resumed = true;
        postDelayed(sampleHeat,5000);
        try {
            temperature(power.getCurrentThermalStatus());
            power.addThermalStatusListener(thermal);
            listening = true;
        } catch (RuntimeException e) { L.w("Thermal status unavailable"); }
        if (projected && !vela) promptShare();
        else if (map != null) map.setShown(true);
        else if (vela || mapError == null) open(false);
        offerVideo();
    }

    public void onHostPause() {
        if (!resumed) return;
        resumed = false;
        removeCallbacks(sampleHeat);
        removeCallbacks(retryMap);
        mapBudget.reset();
        if (projected && mirror!=null) MapShare.end();
        if (listening) {
            try { power.removeThermalStatusListener(thermal); } catch (RuntimeException ignored) {}
            listening = false;
        }
        if (map != null) map.setShown(false);
        stopVideo();
    }

    public void release() {
        if (released) return;
        released = true;
        removeCallbacks(splitHint);
        onHostPause();
        if (map != null) map.close();
        if (video != null) video.close();
        map = video = null;
        if (car == this) car = null;
        if (preview == this) preview = null;
        changed();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN)
            mediaFocused = e.getX() >= videoBox.getLeft() && e.getX() < videoBox.getRight()
                    && e.getY() >= videoBox.getTop() && e.getY() < videoBox.getBottom();
        return super.dispatchTouchEvent(e);
    }
    public boolean handleBack() {
        if(mediaFocused && web!=null){web.back(this::stopVideo);return true;}
        CarSurfacePane pane = mediaFocused ? video : map;
        if (pane == null) return false;
        pane.back();
        return true;
    }

    private void size(View v, int w, int h) {
        v.measure(MeasureSpec.makeMeasureSpec(Math.max(0,w),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(Math.max(0,h),MeasureSpec.EXACTLY));
    }
    private int bar, split;
    @Override protected void onMeasure(int ws,int hs) {
        int w=MeasureSpec.getSize(ws), h=MeasureSpec.getSize(hs);
        setMeasuredDimension(w,h);
        stacked=h>w;
        divider.setStacked(stacked);
        bar=Math.min(dp(getContext(),24), stacked?h:w);
        int axis=(stacked?h:w)-bar;
        split=Math.round(axis*ratio);
        int cross=stacked?w:h;
        int clock=third ? cross/3 : 0;
        size(mapBox,stacked?w:split,stacked?split:h);
        int vw=stacked?w-clock:axis-split, vh=stacked?axis-split:h-clock;
        if (companion) {
            int sh=video==null ? 0 : Math.min(h,dp(getContext(),44));
            size(stop,w,sh);
            vw=w;
            vh=h-sh;
        }
        float factor=video==null?1f:policy.scale(eco);
        int rw=Math.max(1,Math.round(vw*factor)), rh=Math.max(1,Math.round(vh*factor));
        videoBox.setPivotX(0); videoBox.setPivotY(0);
        videoBox.setScaleX((float)vw/rw); videoBox.setScaleY((float)vh/rh);
        size(videoBox,rw,rh);
        size(clockBox,stacked?clock:vw,stacked?vh:clock);
        size(divider,stacked?w:bar,stacked?bar:h);
        size(guide,stacked?w:dp(getContext(),3),stacked?dp(getContext(),3):h);
    }
    private void place(View v,int x,int y) { v.layout(x,y,x+v.getMeasuredWidth(),y+v.getMeasuredHeight()); }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
        if (companion) {
            place(videoBox,0,0);
            place(stop,0,getHeight()-stop.getMeasuredHeight());
            return;
        }
        int axis=stacked?getHeight():getWidth();
        int a=flipped?axis-bar-split:split;
        int nav=flipped?a+bar:0, media=flipped?0:a+bar;
        place(mapBox,stacked?0:nav,stacked?nav:0);
        place(videoBox,stacked?0:media,stacked?media:0);
        place(clockBox,stacked?getWidth()-clockBox.getMeasuredWidth():media,
                stacked?media:getHeight()-clockBox.getMeasuredHeight());
        place(divider,stacked?0:a,stacked?a:0);
        place(guide,0,0);
    }
    public void onDividerDragStart() { pending=ratio; guide.setVisibility(VISIBLE); }
    public void onDividerDrag(float position) {
        int available=Math.max(1,(stacked?getHeight():getWidth())-bar);
        float f=(position-bar/2f)/available;
        pending=RenderPolicy.clamp(flipped?1-f:f);
        for (float snap : new float[]{1f/3f,.5f,2f/3f})
            if (Math.abs(pending-snap)<.018f) pending=snap;
        float p=(flipped?1-pending:pending)*available+bar/2f;
        guide.setTranslationX(stacked?0:p);
        guide.setTranslationY(stacked?p:0);
    }
    public void onDividerDragEnd() {
        guide.setVisibility(INVISIBLE);
        prefs.edit().putFloat("carRatio31",pending).apply();
        configure();
    }
    public void onDividerTap() {
        if(web!=null || videoError!=null){stopVideo();return;}
        if (video != null) stopVideo();
        else {
            prefs.edit().putBoolean("flip", !flipped).apply();
            configure();
        }
    }
}
