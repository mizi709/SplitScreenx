#!/bin/bash
set -eu
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -d "$d" integration/*.java
java -cp "$d" com.splitscreenx.auto.ui.GeometryTest

if [[ -f vela/app/src/main/java/com/splitscreenx/auto/ui/SplitLayout.java ]]; then
python3 - "$d" <<'PYTHON'
from pathlib import Path
s=Path("vela/app/src/main/java/com/splitscreenx/auto/ui/SplitLayout.java").read_text()
Path(__import__("sys").argv[1], "LayoutHarness.java").write_text("""package com.splitscreenx.auto.ui;
class LayoutHarness {
 static class View {
  int w,h,x,y; float sx=1,sy=1;
  void measure(int a,int b){w=a;h=b;}
  void setStacked(boolean b){}
  void setScaleX(float a){sx=a;} void setScaleY(float a){sy=a;}
  void setPivotX(int a){} void setPivotY(int a){}
  int getMeasuredWidth(){return w;} int getMeasuredHeight(){return h;}
  void layout(int l,int t,int r,int b){x=l;y=t;if(r-l!=w||b-t!=h)throw new AssertionError();}
 }
 static class MeasureSpec {
  static int EXACTLY=1;
  static int getSize(int n){return n;}
  static int makeMeasureSpec(int n,int mode){return n;}
 }
 int width,height;float density;
 void setMeasuredDimension(int w,int h){width=w;height=h;}
 int getWidth(){return width;} int getHeight(){return height;}
 int getContext(){return 0;} int dp(int c,int n){return Math.round(n*density);}
 boolean vela=true,stacked,third,companion,eco,flipped;
 float ratio=.6f;
 RenderPolicy policy=new RenderPolicy();
 View mapBox=new View(),videoBox=new View(),clockBox=new View(),divider=new View(),guide=new View(),stop=new View(),video=new View();
"""+s[s.index('    private void size('):s.index('    public void onDividerDragStart')].replace('@Override','')+"""
 public static void main(String[] args) {
  int count=0;
  for(int[] dims:new int[][]{{800,480},{960,540},{1024,600},{1280,720},{1920,720},{1920,1080},{2560,1080}})
   for(float scale:new float[]{1,1.5f,2,2.625f,3})
    for(boolean eco:new boolean[]{true,false})
     for(int heat:new int[]{0,2}){
      var t=new LayoutHarness();t.eco=eco;t.density=scale;t.policy.update(heat);
      int w=dims[0],h=dims[1];t.onMeasure(w,h);t.onLayout(true,0,0,w,h);
      View m=t.mapBox,v=t.videoBox,d=t.divider;
      if(m.x!=0||m.y!=0||v.y!=0||m.h!=h||d.x!=m.w||d.x+d.w!=v.x||
        Math.round(v.w*v.sx)+v.x!=w||Math.round(v.h*v.sy)!=h||Math.abs(2*m.w-(w-v.x))>1)
       throw new AssertionError(w+" x "+h);
      count++;
     }
  System.out.println(count+" onMeasure/onLayout checks passed with simulated Views");
 }
}
""")
PYTHON
java -m jdk.compiler/com.sun.tools.javac.Main -cp "$d" -d "$d" "$d/LayoutHarness.java" vela/app/src/main/java/com/splitscreenx/auto/ui/RenderPolicy.java
java -cp "$d" com.splitscreenx.auto.ui.LayoutHarness
else
    echo "Prepared Vela tree missing; only panel arithmetic was tested"
fi

# Optionally verify the final manifest after AGP has resolved namespace and placeholders.
if [[ "${1:-}" == "--merged" ]]; then
python3 - <<'PYTHON'
import xml.etree.ElementTree as ET
from pathlib import Path
p=Path("vela/app/build/intermediates/packaged_manifests/debug/processDebugManifestForPackage/AndroidManifest.xml")
root=ET.parse(p).getroot()
a="{http://schemas.android.com/apk/res/android}"
name=a+"name"
app=root.find("application")
assert root.get("package")=="com.splitscreenx.auto"
assert app.get(name)=="app.vela.VelaApp"
launchers=[item.get(name) for item in app if any(c.get(name)=="android.intent.category.LAUNCHER" for c in item.findall("intent-filter/category"))]
assert launchers==["com.splitscreenx.auto.MainActivity"],launchers
services={s.get(name):s for s in app.findall("service")}
assert services["app.vela.car.VelaCarAppService"].get(a+"exported")=="false"
assert services["com.splitscreenx.auto.car.SplitCarService"].get(a+"exported")=="true"
assert not any(q.get(name)=="app.vela" for q in root.findall("queries/package"))
print("Merged application ID, launcher, internal navigation and projection services verified")
PYTHON
fi
