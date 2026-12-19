"""Run generated pane lifecycle code against a deterministic Handler clock."""
from pathlib import Path
import subprocess, sys, tempfile

path = 'vela/app/src/main/java/com/splitscreenx/auto/ui/CarSurfacePane.java'
s = Path(sys.argv[1] if len(sys.argv)>1 else path).read_text()
def part(a,b):
    start=s.index(a)
    return s[start:s.index(b,start)]

code="""class DeadlineTest {
    static class SplitLayout { static final String VIDEO="yt"; }
    String phase, pkg="yt";
    boolean shown=true, bound=true, firstFrame, closed, resumed, started;
    Object output, attached, renderer, localHandle;
    int attachedWidth, attachedHeight;
    static class SurfaceTexture {}
    SurfaceTexture st=new SurfaceTexture();
    DeadlineTest texture=this, main=this;
    SurfaceTexture getSurfaceTexture(){return st;}
    Object timeout=new Object(), resize=new Object();
    int now, deadline=-1;
    boolean hasCallbacks(Object r){return r==timeout && deadline>=0;}
    void removeCallbacks(Object r){if(r==timeout) deadline=-1;}
    void postDelayed(Object r,int delay){
        if(r!=timeout)return;
        if(deadline>=0)throw new AssertionError("duplicate timer");
        deadline=now+delay;
    }
    void expect(int n){
        if(deadline!=n)throw new AssertionError(phase+" expected "+n+" got "+deadline);
    }
    void create(){
""" + part('        phase = "create";','        Configuration cfg') + """
    }
    void start(){
""" + part('            phase = "start";','            client.onAppStart') + """
    }
    void surface(){
""" + part('                phase = "surface";','                sync();') + """
    }
    void detachSurface(){
""" + part('        attached = null;', '        if(localHandle!=null)') + """
    }
""" + part('    public void onSurfaceTextureSizeChanged','    public boolean onSurfaceTextureDestroyed') + (
    part('    private void ensureTimeout()', '    private void sync()') if 'private void ensureTimeout()' in s else ''
) + """
    void sync(){
""" + part('        if (closed) return;\n        if (!shown)', '            if (resumed) attempt') + """
            return;
        }
""" + part('        if (output != null && !bound) connect();','        if (started && !resumed)').replace('if (output != null && !bound) connect();','') + """
    }
    void test(){
        create(); expect(45000);
        for(now=1;now<45000;now+=100){
            onSurfaceTextureSizeChanged(st,600,492);
            expect(45000);
            detachSurface(); sync(); expect(45000);
        }
        now=0; create(); shown=false; sync(); expect(-1);
        now=5000; shown=true; sync(); expect(50000);
        now=49000; start(); expect(69000);
        now=54000; surface(); sync(); expect(74000);
        firstFrame=true; removeCallbacks(timeout); sync(); expect(-1);
        now=55000; detachSurface(); expect(75000);
        closed=true; removeCallbacks(timeout); detachSurface(); expect(-1);
        closed=false; pkg="map"; create(); expect(75000);
        bound=false; removeCallbacks(timeout); detachSurface(); expect(-1);
    }
    public static void main(String[] args){
        new DeadlineTest().test();
        System.out.println("450 resize cycles and lifecycle deadline checks passed");
    }
}
"""
with tempfile.TemporaryDirectory() as d:
    f=Path(d)/'DeadlineTest.java'
    f.write_text(code)
    subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(f)],check=True)
    subprocess.run(['java','-cp',d,'DeadlineTest'],check=True)
