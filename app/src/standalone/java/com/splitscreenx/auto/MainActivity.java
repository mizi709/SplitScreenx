package com.splitscreenx.auto;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.splitscreenx.auto.ui.SplitLayout;
import com.splitscreenx.auto.ui.Ui;
import com.splitscreenx.auto.ui.MapShare;
import android.media.projection.MediaProjectionManager;
import static com.splitscreenx.auto.ui.Ui.dp;

public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private TextView status, waze, yt;
    private EditText destination;
    private Button preview, send, share;
    private static final int SHARE=310;
    private void askShare() {
        if (MapShare.running()) { MapShare.end(); return; }
        if (!SplitLayout.carReady()) {
            toast(t("Open SplitScreenX on Android Auto first.","Buka SplitScreenX pada Android Auto dahulu."));
            return;
        }
        new AlertDialog.Builder(this).setTitle(t("Share Waze only","Kongsi Waze sahaja"))
                .setMessage(t("While parked, select A single app, then Waze. Never select Entire screen. Android can show everything you select on the car display, including personal messages. If single-app sharing is missing, cancel. Control Waze on the phone. Locking the phone may end sharing.",
                        "Ketika parkir, pilih Satu app, kemudian Waze. Jangan pilih Seluruh skrin. Semua kandungan yang dipilih boleh dipaparkan di kereta, termasuk mesej peribadi. Batal jika tiada pilihan satu app. Kawal Waze pada telefon. Mengunci telefon boleh menghentikan perkongsian."))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.ok,(d,w)->{
                    try {
                        startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(),SHARE);
                    } catch(RuntimeException e) { toast(t("Sharing unavailable","Perkongsian tidak tersedia")); }
                }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=SHARE || result!=RESULT_OK || data==null) return;
        if(!SplitLayout.carReady()) { toast(t("Car session ended","Sesi kereta tamat")); return; }
        try { MapShare.begin(this,data); }
        catch(RuntimeException e) { L.w("Share start: "+e.getClass().getSimpleName()); toast(t("Could not start sharing","Tidak dapat memulakan perkongsian")); }
    }
    private void ratio(float f) {
        prefs.edit().putFloat("carRatio31",f).apply();
        if(SplitLayout.current()!=null) SplitLayout.current().configure();
    }
    private LinearLayout root;
    private final Runnable update = this::refresh;
    private String t(String en,String ms) { return App.lang(this,en,ms); }
    private void put(LinearLayout box, View v, int gap) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(this,gap);
        box.addView(v,p);
    }
    private LinearLayout card(String name) {
        LinearLayout c=new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int d=dp(this,16);
        c.setPadding(d,d,d,d);
        put(root,Ui.card(this,c),14);
        put(c,Ui.title(this,name,18),0);
        return c;
    }
    private void toggle(LinearLayout box,String key,String label) {
        Switch sw=new Switch(this);
        sw.setMinHeight(dp(this,48));
        sw.setText(label);
        sw.setTextColor(Ui.TEXT);
        sw.setChecked(prefs.getBoolean(key,false));
        sw.setOnCheckedChangeListener((b,on)->{
            prefs.edit().putBoolean(key,on).apply();
            if (SplitLayout.current()!=null) SplitLayout.current().configure();
        });
        put(box,sw,3);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs=getSharedPreferences("standalone",MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad=dp(this,18);
        root.setPadding(pad,pad,pad,2*pad);
        scroll.addView(root);
        setContentView(scroll);
        put(root,Ui.text(this,"STANDALONE    /    "+BuildConfig.VERSION_NAME+"    BETA",13,Ui.ACCENT),4);
        put(root,Ui.title(this,"SplitScreenX",31),3);
        status=Ui.text(this,"",15,Ui.TEXT_DIM);
        put(root,status,6);
        LinearLayout c=card("Waze  +  YT Auto");
        waze=Ui.text(this,"",15,Ui.TEXT);
        yt=Ui.text(this,"",15,Ui.TEXT);
        put(c,waze,12); put(c,yt,8);
        preview=Ui.accentButton(this,t("Test on phone","Uji pada telefon"),v->startActivity(new Intent(this,PreviewActivity.class)));
        put(c,preview,16);
        share=Ui.accentButton(this,t("Share Waze to car","Kongsi Waze ke kereta"),v->askShare());
        if(android.os.Build.VERSION.SDK_INT>=34) put(c,share,10);
        put(c,Ui.text(this,t("Car mode needs Android single-app sharing. Select Waze only. The map follows the phone display and is view-only here.",
                "Mod kereta memerlukan perkongsian satu app Android. Pilih Waze sahaja. Panel peta memaparkan paparan telefon tanpa kawalan sentuh."),14,Ui.TEXT_DIM),8);
        put(c,Ui.text(this,t("In Android Auto, open SplitScreenX. Start video only when parked. Tap the divider to stop video.",
                "Buka SplitScreenX dalam Android Auto. Mulakan video ketika parkir sahaja. Ketik pembahagi untuk hentikan video."),14,Ui.WARN),10);
        put(c,Ui.button(this,t("Stop YT Auto panel","Hentikan panel YT Auto"),v->{
            if(SplitLayout.current()!=null) SplitLayout.current().stopVideo();
        }),10);
        c=card(t("Waze destination","Destinasi Waze"));
        destination=new EditText(this);
        destination.setSingleLine(true);
        destination.setTextColor(Ui.TEXT);
        destination.setHintTextColor(Ui.TEXT_DIM);
        destination.setHint(t("Place or latitude, longitude","Lokasi atau latitud, longitud"));
        put(c,destination,8);
        send=Ui.accentButton(this,t("Send to Waze panel","Hantar ke panel Waze"),v->route(true));
        put(c,send,10);
        put(c,Ui.button(this,t("Open Waze separately","Buka Waze secara berasingan"),v->route(false)),8);
        put(c,Ui.text(this,t("Opening Waze separately may replace the split view.","Waze berasingan boleh menggantikan paparan dua panel."),13,Ui.TEXT_DIM),8);
        c=card(t("Display and power","Paparan dan kuasa"));
        toggle(c,"eco",t("Eco · video at 75% scale","Jimat · skala video 75%"));
        toggle(c,"flip",t("Swap panel positions","Tukar sisi panel"));
        toggle(c,"third",t("Third panel · clock and thermal status","Panel ketiga · jam dan status haba"));
        put(c,Ui.text(this,t("Drag the divider and release to resize. At severe thermal status, the video session closes.",
                "Seret dan lepaskan pembahagi untuk ubah saiz. Sesi video ditutup apabila status haba mencapai Severe."),14,Ui.TEXT_DIM),8);
        put(c,Ui.title(this,t("Head unit · Map / video","Skrin kereta · Peta / video"),15),12);
        LinearLayout presets=new LinearLayout(this);
        for (float fraction:new float[]{.30f,1f/3f,.40f,.50f}) {
            int n=Math.round(fraction*100);
            Button button=Ui.button(this,n+"/"+(100-n),v->ratio(fraction));
            button.setPadding(0,0,0,0);
            button.setTextSize(14);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(this,46),1);
            lp.setMargins(3,0,3,0);
            presets.addView(button,lp);
        }
        put(c,presets,8);
        put(c,Ui.text(this,t("On the phone, drag the Android split bar if your device allows it. These presets only affect the car.",
                "Pada telefon, seret pembahagi Android jika disokong. Nisbah ini hanya untuk kereta."),13,Ui.TEXT_DIM),8);
        put(root,Ui.button(this,t("Session log","Log sesi"),v->logs()),16);
    }
    private void route(boolean panel) {
        String value=destination.getText().toString().trim();
        String pair=MapCenter.parse(value);
        if(value.isEmpty()||value.length()>256||pair==null&&value.matches("[0-9.,+ -]+")){
            destination.setError(destination.getHint());return;
        }
        if(panel) {
            SplitLayout s=SplitLayout.current();
            String geo=pair!=null?"geo:"+pair:"geo:0,0?q="+Uri.encode(value).replace("%20","+");
            if(s==null||!s.navigate(geo)) toast(getString(R.string.nav_unavailable));
            else toast(t("Request sent. Confirm the route in Waze.","Permintaan dihantar. Sahkan laluan dalam Waze."));
            return;
        }
        Uri uri=Uri.parse("https://www.waze.com/ul").buildUpon()
                .appendQueryParameter(pair==null?"q":"ll",pair==null?value:pair)
                .appendQueryParameter("navigate","yes").appendQueryParameter("utm_source",getPackageName()).build();
        try { startActivity(new Intent(Intent.ACTION_VIEW,uri).setPackage(SplitLayout.MAP)); }
        catch(RuntimeException e){toast(getString(R.string.nav_unavailable));}
    }
    private void logs() {
        String log=L.dump();
        new AlertDialog.Builder(this).setTitle(t("Session log","Log sesi")).setMessage(log)
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(android.R.string.copy,(d,w)->getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("SplitScreenX",log)))
                .setNeutralButton(t("Clear","Padam"),(d,w)->L.clear()).show();
    }
    private void toast(String msg){ Toast.makeText(this,msg,Toast.LENGTH_LONG).show(); }
    private String check(String pkg) {
        try {getPackageManager().getPackageInfo(pkg,0);}
        catch(Exception e){return t("Not installed","Belum dipasang");}
        return getPackageManager().resolveService(new Intent("androidx.car.app.CarAppService").setPackage(pkg),0)!=null
                ?t("Service found","Service ditemui"):t("Service unavailable","Service tidak tersedia");
    }
    private String mapReady, videoReady;
    private void refresh(){
        SplitLayout s=SplitLayout.current();
        status.setText(s==null?t("Waiting for a session","Menunggu sesi"):SplitLayout.inCar()?"Android Auto":t("Phone preview","Pratonton telefon"));
        waze.setText("Waze   ·   "+(s==null?mapReady:s.status(false)));
        yt.setText("YT Auto   ·   "+(s==null?videoReady:s.status(true)));
        preview.setVisibility(s==null?View.VISIBLE:View.GONE);
        send.setVisibility(SplitLayout.inCar()?View.GONE:View.VISIBLE);
        share.setText(MapShare.running()?t("Stop sharing","Henti perkongsian"):t("Share Waze to car","Kongsi Waze ke kereta"));
        send.setEnabled(s!=null);
        send.setAlpha(s==null?.45f:1f);
    }
    @Override protected void onResume(){
        super.onResume();
        mapReady=check(SplitLayout.MAP);videoReady=check(SplitLayout.VIDEO);
        SplitLayout.listener=update;refresh();
    }
    @Override protected void onPause(){
        if(SplitLayout.listener==update) SplitLayout.listener=null;
        super.onPause();
    }
}
