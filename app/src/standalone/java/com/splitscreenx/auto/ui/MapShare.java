package com.splitscreenx.auto.ui;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.display.*;
import android.media.projection.*;
import android.os.*;
import android.view.Surface;
import com.splitscreenx.auto.L;
import static com.splitscreenx.auto.App.lang;

/** Single consent grant, single virtual display. Only one active head unit can attach. */
public final class MapShare extends Service {
    private static MapShare active;
    private static final String CHANNEL = "map-sharing";
    private static final String STOP = "stop";
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaProjection projection;
    private VirtualDisplay display;
    private SplitLayout owner;
    private boolean ended;
    private int width, height;
    private final Runnable watchdog = () -> finishSession("display timeout");
    private final MediaProjection.Callback events = new MediaProjection.Callback() {
        @Override public void onStop() { finishSession("system stop"); }
        @Override public void onCapturedContentResize(int w, int h) {
            if (!ended && owner != null) owner.sourceSize(w,h);
        }
        @Override public void onCapturedContentVisibilityChanged(boolean visible) {
            if (!ended && owner != null) owner.sourceVisible(visible);
        }
    };

    public static boolean running() { return active != null; }
    public static void end() { if (active != null) active.finishSession("user stop"); }

    public static void begin(Activity activity, Intent grant) {
        if (active != null || !SplitLayout.carReady()) return;
        activity.startForegroundService(new Intent(activity,MapShare.class).putExtra("grant",grant));
    }

    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finishSession("notification stop");
            return START_NOT_STICKY;
        }
        if (active != null || ended) return START_NOT_STICKY;
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL,"SplitScreenX",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop = PendingIntent.getService(this,1,new Intent(this,MapShare.class).setAction(STOP),
                    PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
            Notification notice = new Notification.Builder(this,CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_share)
                    .setContentTitle("SplitScreenX")
                    .setContentText(lang(this,"Sharing to the head unit","Paparan dikongsi ke skrin kereta"))
                    .setOngoing(true).addAction(new Notification.Action.Builder(null,lang(this,"Stop","Henti"),stop).build()).build();
            startForeground(310,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            Intent grant = intent.getParcelableExtra("grant");
            if (grant == null || !SplitLayout.carReady()) {
                finishSession("no active car session");
                return START_NOT_STICKY;
            }
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,grant);
            if (projection == null) throw new IllegalStateException();
            projection.registerCallback(events,main);
            owner = SplitLayout.current();
            active = this;
            main.postDelayed(watchdog,15000);
            owner.showShare(this);
        } catch (RuntimeException e) { finishSession("start " + e.getClass().getSimpleName()); }
        return START_NOT_STICKY;
    }

    void output(Surface target,int w,int h) {
        if (ended || projection == null || target == null || !target.isValid() || w<2 || h<2) return;
        try {
            int density = getResources().getConfiguration().densityDpi;
            if (display == null) {
                display = projection.createVirtualDisplay("SplitScreenX map",w,h,density,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,target,null,main);
                if (display == null) throw new IllegalStateException();
                main.removeCallbacks(watchdog);
            } else {
                if (w != width || h != height) display.resize(w,h,density);
                display.setSurface(target);
            }
            main.removeCallbacks(watchdog);
            width=w; height=h;
            L.i("Map share output " + w + "x" + h);
        } catch (RuntimeException e) {
            main.post(() -> finishSession("display " + e.getClass().getSimpleName()));
        }
    }

    void detach() {
        if (ended || display == null) return;
        try { display.setSurface(null); } catch (RuntimeException ignored) {}
        main.removeCallbacks(watchdog);
        main.postDelayed(watchdog,8000);
    }

    private void finishSession(String why) {
        if (ended) return;
        ended = true;
        main.removeCallbacksAndMessages(null);
        if (active == this) active=null;
        L.i("Map share ended: " + why);
        if (display != null) try { display.release(); } catch (RuntimeException ignored) {}
        if (projection != null) {
            try { projection.unregisterCallback(events); } catch (RuntimeException ignored) {}
            try { projection.stop(); } catch (RuntimeException ignored) {}
        }
        projection=null;
        display=null;
        if (owner != null) owner.shareEnded();
        owner=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() { finishSession("service closed"); super.onDestroy(); }
}
