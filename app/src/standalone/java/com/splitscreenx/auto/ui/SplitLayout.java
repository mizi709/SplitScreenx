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
    public static final String MAP = "com.waze", VIDEO = "dev.begati.youtubeauto";
    private static SplitLayout car, preview;
    public static Runnable listener;
    public static void changed() { if (listener != null) listener.run(); }
    public static SplitLayout current() { return car != null ? car : preview; }
    public static boolean inCar() { return car != null; }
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
    private boolean consent;
    private int level, frameRate;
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
        ratio = RenderPolicy.clamp(prefs.getFloat("ratio", .36f));
        clockBox.setVisibility(third ? VISIBLE : GONE);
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
        scroll.addView(group);
        box.addView(scroll,new LayoutParams(-1,-1));
    }

    private void offerVideo() {
        if (video != null || videoError != null || released) return;
        Context c = getContext();
        String note = policy.stopped() ? lang(c,"Cooling down. Retry below moderate.","Telefon panas. Cuba semula selepas sejuk.")
                : lang(c,"Video only while parked. Stop before driving.","Video ketika parkir sahaja. Hentikan sebelum memandu.");
        message(videoBox,"YT Auto",note,lang(c,"Parked · Start","Sudah parkir · Mula"),v -> {
            if (level >= 3 || policy.stopped() && !policy.restart(level)) return;
            consent = true;
            open(true);
        });
    }

    private void open(boolean media) {
        if (released || !resumed || (media && (!consent || policy.stopped()))) return;
        if (media ? video != null : map != null) return;
        FrameLayout box = media ? videoBox : mapBox;
        box.removeAllViews();
        if (media) videoError = null; else mapError = null;
        CarSurfacePane pane = new CarSurfacePane(getContext(),media ? VIDEO : MAP, reason -> {
            if (released) return;
            if (media) { video = null; videoError = reason; }
            else { map = null; mapError = reason; }
            message(box,media ? "YT Auto" : "Waze",reason,lang(getContext(),"Retry","Cuba lagi"), v -> open(media));
            changed();
        });
        if (media) video = pane; else map = pane;
        box.addView(pane, new LayoutParams(-1,-1));
        requestLayout();
        changed();
    }

    public void stopVideo() {
        consent = false;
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
        try {
            temperature(power.getCurrentThermalStatus());
            power.addThermalStatusListener(thermal);
            listening = true;
        } catch (RuntimeException e) { L.w("Thermal status unavailable"); }
        if (map != null) map.setShown(true);
        else if (mapError == null) open(false);
        offerVideo();
    }

    public void onHostPause() {
        if (!resumed) return;
        resumed = false;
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
        float p=(flipped?1-pending:pending)*available+bar/2f;
        guide.setTranslationX(stacked?0:p);
        guide.setTranslationY(stacked?p:0);
    }
    public void onDividerDragEnd() {
        guide.setVisibility(INVISIBLE);
        prefs.edit().putFloat("ratio",pending).apply();
        configure();
    }
    public void onDividerTap() {
        if (video != null) stopVideo();
        else {
            prefs.edit().putBoolean("flip", !flipped).apply();
            configure();
        }
    }
}
