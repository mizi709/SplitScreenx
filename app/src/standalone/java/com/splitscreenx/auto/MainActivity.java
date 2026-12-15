package com.splitscreenx.auto;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import com.splitscreenx.auto.ui.SplitLayout;
import com.splitscreenx.auto.ui.Ui;
import static com.splitscreenx.auto.ui.Ui.dp;

public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private TextView status, waze, yt;
    private EditText destination;
    private Button preview, send;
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
        put(c,Ui.button(this,t("Reset map to 36%","Tetapkan semula peta ke 36%"),v->{
            prefs.edit().putFloat("ratio",.36f).apply();
            if(SplitLayout.current()!=null) SplitLayout.current().configure();
        }),10);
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
