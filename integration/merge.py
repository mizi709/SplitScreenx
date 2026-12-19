"""Compose a clean pinned Vela checkout and SplitScreenX in one application module."""
from pathlib import Path
import xml.etree.ElementTree as ET
import shutil, sys, re
root=Path(__file__).resolve().parents[1]
src=root/'app/src'
dst=Path(sys.argv[1]).resolve()/'app'
main=dst/'src/main'
java=main/'java'
def patch(path, old, new):
    s=path.read_text()
    if s.count(old)!=1: raise RuntimeError(f'{path}: expected one {old}')
    path.write_text(s.replace(old,new))
def block(path,start,end,value):
    s=path.read_text()
    a=s.index(start)
    b=s.index(end,a)
    path.write_text(s[:a]+value+s[b:])
# Vela owns Hilt, location, voice and the shared NavSession. No second Application.
out=java/'com/splitscreenx/auto'
shutil.copytree(src/'standalone/java/com/splitscreenx/auto',out)
for path in out.rglob('*.java'):
    s=path.read_text().replace('com.splitscreenx.auto.R.', 'app.vela.R.').replace('import com.splitscreenx.auto.R;', 'import app.vela.R;')
    s=s.replace('BuildConfig.', 'app.vela.BuildConfig.')
    path.write_text(s)
patch(java/'app/vela/VelaApp.kt','        super.onCreate()', '''        super.onCreate()
        com.splitscreenx.auto.App.init(this)''')
app=out/'App.java'
patch(app,'extends Application','')
patch(app,'static App instance','static Application instance')
patch(app,'static App get()', 'static Application get()')
block(app,'    @Override public void onCreate()', '        L.i(','''    public static void init(Application context) {
        instance = context;
        L.init(context);
''')
layout=out/'ui/SplitLayout.java'
phone=out/'MainActivity.java'
patch(phone,'package com.splitscreenx.auto;', 'package com.splitscreenx.auto;\nimport app.vela.R;')
pane=out/'ui/CarSurfacePane.java'
patch(layout,'VELA="app.vela"','VELA=app.vela.BuildConfig.APPLICATION_ID')
for p in (layout,phone):
    patch(p,'getBoolean("vela33",false)','getBoolean("embedded40",true)')
patch(layout,'flipped = prefs.getBoolean("flip", false);','boolean builtIn=prefs.getBoolean("embedded40",true);\n        flipped = !builtIn && prefs.getBoolean("flip", false);')
patch(layout,'third = prefs.', 'third = !builtIn && prefs.')
patch(layout,'ratio = RenderPolicy.', 'ratio = builtIn ? 1f/3f : RenderPolicy.')
patch(layout,'split=Math.round(axis*ratio);','split=vela ? PanelGeometry.mapPixels(axis) : Math.round(axis*ratio);')
for sig in ['onDividerDragStart()', 'onDividerDrag(float position)', 'onDividerDragEnd()']:
    patch(layout,sig+' {',sig+' { if(vela) return;')
patch(layout,'if (video != null) stopVideo();\n        else {','if (video != null) stopVideo();\n        else if (!vela) {')
patch(layout,'vela=next;', 'guide.setVisibility(INVISIBLE);\n            vela=next;')
shutil.copy(root/'integration/PanelGeometry.java',out/'ui')
patch(pane,'app.vela.R.string.nav_unavailable','R.string.nav_unavailable')
patch(pane,'package com.splitscreenx.auto.ui;', 'package com.splitscreenx.auto.ui;\nimport app.vela.R;')
patch(pane,'android.content.pm.ResolveInfo r =', '''boolean local=SplitLayout.VELA.equals(pkg);
            if(local) intent.setClassName(app, "app.vela.car.VelaCarAppService");
            android.content.pm.ResolveInfo r =''')
patch(pane,'!r.serviceInfo.exported ||','(!local && !r.serviceInfo.exported) ||')
patch(phone,'Try Vela · 60/40','Built-in Vela · 33/67')
patch(phone,'Cuba Vela · 60/40','Vela terbina dalam · 33/67')
block(phone,'            SharedPreferences.Editor e=prefs.edit().putBoolean("vela33"', '            if(SplitLayout.current()', '''            prefs.edit().putBoolean("embedded40",!vela).apply();
''')
block(phone,'            put(c,Ui.text(this,t("Install Vela', '        } else {\n        put(c,Ui.button(this,t("Check Waze', '''            put(c,Ui.text(this,t("Map left · Media right. While parked, allow location and start a route in Maps.",
                "Peta kiri · Media kanan. Ketika parkir, benarkan lokasi dan mulakan laluan dalam Peta."),14,Ui.TEXT_DIM),10);
            put(c,Ui.accentButton(this,t("Maps · Choose route","Peta · Pilih laluan"),v->
                startActivity(new Intent().setClassName(this,"app.vela.MainActivity"))),10);
''')
patch(phone,'        toggle(c,"flip"', '        if(!vela) {\n        toggle(c,"flip"')
patch(phone,'        put(root,Ui.button(this,t("Session log"', '        }\n        put(root,Ui.button(this,t("Session log"')
patch(phone,'private String check(String pkg) {','''private String check(String pkg) {
        if(SplitLayout.VELA.equals(pkg)) return t("Built in","Terbina dalam");''')
# Keep Vela's alias components for internal icon settings, but only one launcher entry.
ns='http://schemas.android.com/apk/res/android'
ET.register_namespace('android',ns)
A='{'+ns+'}'
N=A+'name'
m=ET.parse(main/'AndroidManifest.xml')
r=m.getroot()
a=r.find('application')
a.set(A+'allowBackup','false')
a.set(A+'label','SplitScreenX')
for alias in a.findall('activity-alias'):
    for cat in alias.findall('intent-filter/category'):
        if cat.get(N)=='android.intent.category.LAUNCHER': cat.set(N,'android.intent.category.DEFAULT')
service=next(x for x in a.findall('service') if x.get(N)=='.car.VelaCarAppService')
service.set(A+'exported','false')
for f in service.findall('intent-filter'): service.remove(f)
old=ET.parse(src/'main/AndroidManifest.xml').getroot()
for x in old.findall('uses-permission'):
    if x.get(N) not in [y.get(N) for y in r.findall('uses-permission')]: r.insert(0,x)
for x in old.find('queries'):
    if x.get(N)!='app.vela' and x.get(N) not in [q.get(N) for q in r.find('queries')]: r.find('queries').append(x)
for x in old.find('application'):
    name=x.get(N)
    if name=='com.google.android.gms.car.application': continue
    if name.startswith('.'): x.set(N,'com.splitscreenx.auto'+name)
    if name=='.MainActivity': x.set(A+'theme','@style/Theme.SplitX')
    if name=='.car.SplitCarService': x.set(A+'label','SplitScreenX')
    if name=='com.google.android.gms.car.notification.SmallIcon': x.set(A+'resource','@mipmap/ic_launcher')
    a.append(x)
ET.indent(m)
m.write(main/'AndroidManifest.xml',encoding='utf-8',xml_declaration=True)
res=main/'res'
for sub in ['values','xml']: (res/sub).mkdir(exist_ok=True,parents=True)
shutil.copy(src/'main/res/xml/automotive_app_desc.xml',res/'xml')
styles=(src/'main/res/values/styles.xml').read_text().replace('@color/bg','#FF0B1220').replace('@color/accent','#FF4FC3F7')
(res/'values/split_styles.xml').write_text(styles)
strings=ET.parse(src/'main/res/values/strings.xml')
for item in list(strings.getroot()):
    if item.get('name') not in ['divider_description','nav_unavailable']: strings.getroot().remove(item)
strings.write(res/'values/split_strings.xml',encoding='utf-8')
shutil.copy(root/'app/aauto.gradle',dst)
build=dst/'build.gradle.kts'
patch(build,'minSdk = 26','minSdk = 29')
patch(build,'?: "app.vela"', '?: "com.splitscreenx.auto"')
with build.open('a') as f:
    f.write("""
apply(from = "aauto.gradle")
dependencies {
    implementation(files("libs/aauto.aar"))
    implementation("androidx.fragment:fragment:1.8.9")
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.cardview:cardview:1.0.0")
}
""")
assert 'app.vela' not in [x.get(N) for x in r.find('queries')]
assert len([x for x in a.iter('category') if x.get(N)=='android.intent.category.LAUNCHER'])==1
assert 'getLaunchIntentForPackage(SplitLayout.VELA)' not in phone.read_text()
print('Integrated service, launcher and source checks passed')
# Guard against regressions in the generated source, including upgrades with old preferences.
assert service.get(A+'exported')=='false' and not service.findall('intent-filter')
assert 'intent.setClassName(app, "app.vela.car.VelaCarAppService")' in pane.read_text()
assert 'VELA=app.vela.BuildConfig.APPLICATION_ID' in layout.read_text()
assert 'getBoolean("embedded40",true)' in phone.read_text()
assert 'flipped = !builtIn &&' in layout.read_text()
assert 'third = !builtIn &&' in layout.read_text()
assert 'split=vela ? PanelGeometry.mapPixels(axis)' in layout.read_text()
assert 'companion=!vela &&' in layout.read_text()
assert 'putBoolean("embedded40",!vela)' in phone.read_text()
assert 'startActivity(new Intent().setClassName(this,"app.vela.MainActivity"))' in phone.read_text()
print('Local binding and legacy preference guards passed')
# Local Binder calls can hand Vela the very same Surface instance. Vela releases it
# in onSurfaceDestroyed, so give it a distinct handle for each renderer attachment.
patch(pane,'    private Surface output;', '''    private Surface output;
    private Surface localHandle;
    private int frames;
    private long lastFrameAt;

    String checkFrame() {
        if (closed || !shown || !resumed || attached == null || !texture.isAvailable() || !firstFrame)
            return "no active frame";
        android.graphics.Bitmap sample = null;
        try {
            sample = texture.getBitmap(32, 20);
            if (sample == null) return "readback unavailable";
            int[] pixels = new int[640];
            sample.getPixels(pixels,0,32,0,0,32,20);
            int edges = 0;
            for(int i=1;i<pixels.length;i++) {
                if(i%32==0) continue;
                int x=pixels[i-1], y=pixels[i];
                int diff=Math.abs((x&255)-(y&255))+Math.abs(((x>>8)&255)-((y>>8)&255))
                        +Math.abs(((x>>16)&255)-((y>>16)&255));
                if(diff>32) edges++;
            }
            return (edges<8 ? "flat or protected" : "detail detected") + " / frames " + frames
                + " / last " + (SystemClock.elapsedRealtime()-lastFrameAt) + " ms";
        } catch (RuntimeException e) { return "readback unavailable"; }
        finally { if(sample!=null) sample.recycle(); }
    }
''')
patch(pane,'            attached = Bundleable.create(new SurfaceContainer(output, w, h, dpi()));','''            Surface active = output;
            if (SplitLayout.VELA.equals(pkg)) {
                SurfaceTexture target=texture.getSurfaceTexture();
                if(target==null || target.isReleased()) return;
                localHandle = new Surface(target);
                active = localHandle;
            }
            frames=0;
            firstFrame=false;
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, 20000);
            attached = Bundleable.create(new SurfaceContainer(active, w, h, dpi()));''')
patch(pane,'        attached = null;','''        attached = null;
        firstFrame=false;
        ensureTimeout();
        if(localHandle!=null) {
            localHandle.release();
            localHandle=null;
        }''')
patch(pane,'        if (!closed && !firstFrame && attached != null) {','''        if(closed || attached==null || st!=texture.getSurfaceTexture()) return;
        frames++;
        lastFrameAt=SystemClock.elapsedRealtime();
        if (!firstFrame) {''')
patch(layout,'    public void stopVideo() {','''    public String screenReport() {
        if(released || !resumed || !projected || !vela || stacked || !isShown())
            return "Open SplitScreenX with built-in Vela on Android Auto.";
        int m=mapBox.getWidth(), v=Math.round(videoBox.getWidth()*videoBox.getScaleX());
        boolean valid=m>0 && v>m && Math.abs(v-2*m)<=1 && mapBox.getLeft()==0
                && divider.getLeft()==m && videoBox.getLeft()==divider.getRight()
                && videoBox.getLeft()+v==getWidth() && mapBox.getHeight()==getHeight()
                && Math.round(videoBox.getHeight()*videoBox.getScaleY())==getHeight();
        return "Android Auto " + getWidth()+" × "+getHeight()+" px"
            + " / " + (valid?"1:2":"check layout") + "\\nMap "+m+" px · "
            + (map==null?status(false):map.checkFrame()) + "\\nMedia "+v+" px · "
            + (video==null?status(true):video.checkFrame());
    }

    public void stopVideo() {''')
patch(phone,'        put(root,Ui.button(this,t("Session log"', '''        if(vela) put(root,Ui.button(this,t("Check car panels · parked only","Semak panel kereta · ketika parkir"),v->{
            SplitLayout current=SplitLayout.current();
            String result=current==null?t("No session","Tiada sesi"):current.screenReport();
            new AlertDialog.Builder(this).setTitle("SplitScreenX · Android Auto")
                .setMessage(result+"\\n\\n"+t("Check the actual map and playback visually. No images saved.",
                    "Pastikan peta dan media kelihatan pada skrin kereta. Tiada imej disimpan."))
                .setPositiveButton(android.R.string.ok,null).show();
        }),12);
        put(root,Ui.button(this,t("Session log"''')
# SplitScreenX owns app updates. Keep Vela's offline data updates.
for perm in r.findall('uses-permission'):
    if perm.get(N)=='android.permission.REQUEST_INSTALL_PACKAGES': r.remove(perm)
updater=java/'app/vela/update/SelfUpdater.kt'
patch(updater, '): UpdateInfo? = withContext(Dispatchers.IO) {', '''): UpdateInfo? = withContext(Dispatchers.IO) {
        if (context.packageName != "app.vela") return@withContext null''')
# Preserve the SplitScreenX launcher, including the Android Auto service icon.
shutil.copy(src/'main/res/drawable/ic_launcher_foreground.xml',res/'drawable/split_foreground.xml')
(res/'values/split_colors.xml').write_text('<resources><color name="split_icon_bg">#FF0B1220</color></resources>')
(res/'mipmap-anydpi-v26/split_launcher.xml').write_text((src/'main/res/mipmap-anydpi-v26/ic_launcher.xml').read_text().replace('@color/icon_bg','@color/split_icon_bg').replace('ic_launcher_foreground','split_foreground'))
for item in a.iter():
    if item.get(A+'icon')=='@mipmap/ic_launcher': item.set(A+'icon','@mipmap/split_launcher')
m.write(main/'AndroidManifest.xml',encoding='utf-8',xml_declaration=True)
patch(phone,'    BETA"','"')
with (dst/'proguard-rules.pro').open('a') as f:
    f.write("""
-keep class com.splitscreenx.auto.** { *; }
-keep class com.google.android.apps.auto.sdk.** { *; }
-keep class app.vela.car.VelaCarAppService { *; }
-keep class app.vela.MainActivity { *; }
-keep class androidx.car.app.** { *; }
-keep interface androidx.car.app.** { *; }
""")

# A change of display metrics makes YT Auto v1.11 destroy its WebView.
# Let Android scale the existing children for transient system-bar insets.
patch(layout,'    private int bar, split;', '''    private int bar, split;
    private int renderWidth, renderHeight;
    private int stableHeight(int w, int h) {
        if (!vela || stacked || companion || w < 2 || h < 2) {
            renderWidth=renderHeight=0;
            return h;
        }
        if (renderWidth!=w || Math.abs(renderHeight-h)>Math.min(dp(getContext(),64),renderHeight/8)) {
            renderWidth=w;
            renderHeight=h;
        }
        return renderHeight;
    }''')
patch(layout,'        size(mapBox,stacked?w:split,stacked?split:h);','''        int renderH=stableHeight(w,h);
        mapBox.setPivotY(0);
        mapBox.setScaleY(renderH>0 ? (float)h/renderH : 1f);
        size(mapBox,stacked?w:split,stacked?split:renderH);''')
patch(layout,'Math.round(vh*factor)', 'Math.round((renderH==h ? vh : renderH)*factor)')
patch(layout,'mapBox.getHeight()==getHeight()', 'Math.round(mapBox.getHeight()*mapBox.getScaleY())==getHeight()')
# Give each successful handshake its own creation window. Don't extend it on invalidation.
# Keep the active deadline across resize and renderer churn. Only lifecycle
# transitions, resume after a pause and a new producer need fresh budgets.
patch(pane,'    private void sync() {', '''    private void ensureTimeout() {
        if (!closed && shown && bound && !firstFrame && !main.hasCallbacks(timeout)) {
            boolean videoCreate = "create".equals(phase) && SplitLayout.VIDEO.equals(pkg);
            main.postDelayed(timeout, videoCreate ? 45000 : 20000);
        }
    }

    private void resetTimeout() {
        main.removeCallbacks(timeout);
        ensureTimeout();
    }

    private void sync() {''')
patch(pane,'''        if (!firstFrame && bound) {
            main.removeCallbacks(timeout);
            main.postDelayed(timeout, 20000);
        }''', '        ensureTimeout();')
patch(pane,'''        main.removeCallbacks(timeout);
        if (shown && !closed) main.postDelayed(timeout, 20000);''', '        ensureTimeout();')
patch(pane,'            phase = "start";', '''            phase = "start";
            resetTimeout();''')
patch(pane,'                phase = "surface";', '''                phase = "surface";
                resetTimeout();''')
patch(pane,'        phase = "create";','''        phase = "create";
        resetTimeout();''')
patch(pane,'                detachSurface();\n                renderer = cb;', '''                if (renderer != null && cb != null && renderer.asBinder() == cb.asBinder()) {
                    attachSurface();
                    return;
                }
                detachSurface();
                renderer = cb;''')
patch(pane,'            frames=0;', '''            attachedWidth=w;
            attachedHeight=h;
            frames=0;''')
patch(pane,'    private int frames;', '    private int frames, attachedWidth, attachedHeight;')
patch(pane,'        main.removeCallbacks(resize);\n        detachSurface();\n        firstFrame = false;', '''        if (closed || st != texture.getSurfaceTexture()) return;
        if (attached != null && w == attachedWidth && h == attachedHeight) return;
        main.removeCallbacks(resize);
        detachSurface();
        firstFrame = false;''')
# A file-backed car style must not reach out for missing font ranges. Keep
# road geometry and fills even when the optional glyph pack is absent.
offline=java/'app/vela/offline/OfflineStyleJson.kt'
patch(offline,'            if (s.isEmpty() || s == BASEMAP_SRC) kept.put(l)', '''            if (glyphs == null && l.optString("type") == "symbol" &&
                l.optJSONObject("layout")?.has("text-field") == true) {
                val layout = l.getJSONObject("layout")
                if (!layout.has("icon-image")) continue
                layout.remove("text-field")
                layout.remove("text-font")
            }
            if (s.isEmpty() || s == BASEMAP_SRC) kept.put(l)''')
patch(offline,'            for (i in 0 until kept.length()) kept.getJSONObject(i).optJSONObject("layout")?.remove("text-field")','            root.remove("glyphs")')
renderer=java/'app/vela/car/CarMapRenderer.kt'
patch(renderer,'    @Volatile private var fromFiles = false','''    @Volatile private var fromFiles = false
    internal fun allowShieldText(): Boolean =
        !fromFiles || app.vela.offline.GlyphPackStore.installed(carContext)''')
live=java/'app/vela/car/CarLiveMap.kt'
patch(live,'PropertyFactory.textField(Expression.get("text")),','if (r.allowShieldText()) PropertyFactory.textField(Expression.get("text")) else PropertyFactory.textField(""),')
# Keep debug emulator builds available. Release jobs opt in with -PcompactArm64.
patch(build,'    defaultConfig {','''    defaultConfig {
        if (project.hasProperty("compactArm64")) ndk.abiFilters.add("arm64-v8a")''')
patch(build,'        jniLibs {','''        jniLibs {
            if (project.hasProperty("compactArm64")) useLegacyPackaging = true''')

offlineTest=dst/'src/test/java/app/vela/offline/OfflineStyleJsonTest.kt'
patch(offlineTest,'        assertFalse(o.has("sprite"))','''        assertFalse(o.has("glyphs"))
        assertFalse(o.has("sprite"))''')
