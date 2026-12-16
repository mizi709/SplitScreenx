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
    if x.get(N)!='app.vela': r.find('queries').append(x)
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
