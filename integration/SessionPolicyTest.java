package com.splitscreenx.auto.ui;
final class SessionPolicyTest {
    static void check(boolean ok) { if(!ok) throw new AssertionError(); }
    public static void main(String[] args){
        for(String reason:new String[]{"binding died","disconnected","surface timeout","create timeout"}){
            SessionPolicy p=new SessionPolicy();
            check(p.nextDelay(reason)==1500);
            check(p.nextDelay(reason)==4000);
            for(int i=0;i<100;i++) check(p.nextDelay(reason)==0);
            p.reset();
            check(p.nextDelay(reason)==1500);
        }
        for(String reason:new String[]{"handshake security rejected","null binding","service unavailable","session ended","bind refused"})
            check(new SessionPolicy().nextDelay(reason)==0);
        for(int i=0;i<100;i++){
            RenderPolicy p=new RenderPolicy();
            p.beginVideo(false);
            p.update(2);
            check(p.scale(false)==1f && !p.stopped());
            p.endVideo();
            check(p.scale(false)==.75f);
            p.update(3);
            check(p.stopped() && !p.restart(2) && p.restart(1));
            check(!SessionPolicy.mayStart(false,false,0,false));
            check(!SessionPolicy.mayStart(true,true,0,false));
            check(!SessionPolicy.mayStart(true,false,3,false));
            check(!SessionPolicy.mayStart(true,false,2,true));
            check(SessionPolicy.mayStart(true,false,2,false));
        }
        check(SessionPolicy.allowed("https","m.youtube.com"));
        for(String host:new String[]{"youtube.com.evil","notyoutube.com","localhost",null})
            check(!SessionPolicy.allowed("https",host));
        for(String scheme:new String[]{"file","intent","http","javascript",null})
            check(!SessionPolicy.allowed(scheme,"youtube.com"));
        System.out.println("RC4 retry, consent state, thermal scale and Web origin checks passed");
    }
}
