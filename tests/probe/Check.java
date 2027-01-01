package local.musicdl.probe;

import android.app.*;
import android.content.*;
import android.os.*;
import java.lang.reflect.*;

/** Opt-in device diagnostic. The only route destination is this permissionless
 * package. No network, recording, or real call. Do not run during playback. */
public final class Check extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    private static Object field(Object o,String key) throws Exception {
        Field f=o.getClass().getDeclaredField(key); f.setAccessible(true); return f.get(o);
    }
    private static Object call(Object o,String name,Object... args) throws Exception {
        for(Method m:(o instanceof Class?(Class)o:o.getClass()).getDeclaredMethods()) {
            if(m.getName().equals(name) && m.getParameterCount()==args.length) {
                m.setAccessible(true);return m.invoke(o instanceof Class?null:o,args);
            }
        }
        throw new NoSuchMethodException(name);
    }
    private String error="";
    private Object mix;
    @Override public void onStart() {
        Bundle result=new Bundle();
        Context c=getTargetContext();
        try {
            if (c.getSystemService(android.media.AudioManager.class).getMode()!=0)
                throw new IllegalStateException("call active");
            Activity a=startActivitySync(new Intent().setClassName(c,"local.musicdl.player.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Thread.sleep(1300);
            Class<?> sh=c.getClassLoader().loadClass("rikka.shizuku.Shizuku");
            result.putString("shizuku", "binder="+call(sh,"pingBinder")+" permission="+call(sh,"checkSelfPermission")
                    +" uid="+call(sh,"getUid")+" version="+call(sh,"getVersion"));
            Object service=field(a,"service");
            mix=field(service,"mix");
            if ((Boolean)call(service,"playing") || (Boolean)call(mix,"active")) throw new IllegalStateException("busy");
            int uid=getContext().getApplicationInfo().uid;
            String pkg=getContext().getPackageName();
            if (!"local.musicdl.probe".equals(pkg) || uid==android.os.Process.myUid()) throw new AssertionError(pkg);
            SharedPreferences prefs=c.getSharedPreferences("mic-mix",0);
            String saved=prefs.getString("target",null);
            int mode=prefs.getInt("mode",0);
            try {
                prefs.edit().putString("target",pkg).putInt("mode",0).commit();
                runOnMainSync(()-> {
                    try {
                        if ((Boolean)call(mix,"allowed") && (Integer)call(sh,"checkSelfPermission")==0) {
                            Class<?> session=c.getClassLoader().loadClass("local.musicdl.player.MicMix$Session");
                            Constructor<?> ctor=session.getDeclaredConstructor(mix.getClass(),String.class,int.class);
                            ctor.setAccessible(true);
                            Object s=ctor.newInstance(mix,"本机自检",uid);
                            Field f=mix.getClass().getDeclaredField("session");
                            f.setAccessible(true);f.set(mix,s);
                            call(s,"notifyUser");
                            call(sh,"bindUserService",field(s,"args"),s);
                        } else error="permissions unavailable";
                    } catch(Throwable t){error=android.util.Log.getStackTraceString(t);}
                });
                for(int i=0;i<40;i++){
                    Thread.sleep(250);
                    if(!(Boolean)call(mix,"active") || (Boolean)call(mix,"routed"))break;
                }
                Thread.sleep(650);
                result.putString("route",field(mix,"status")+" ready="+call(mix,"routed")+" active="+call(mix,"active")+" "+error);
                if ((Boolean)call(mix,"routed")) {
                    for (int n:new int[]{1,2,0}) {
                        runOnMainSync(()->{try {call(mix,"chooseMode",n);} catch(Exception e){error=e.toString();}});
                        Thread.sleep(1200);
                        result.putString("mode"+n,"applied="+field(mix,"applied")+" "+field(mix,"status"));
                    }
                }
            } finally {
                runOnMainSync(()->{try{call(mix,"stop","");}catch(Exception ignored){}});
                prefs.edit().putString("target",saved).putInt("mode",mode).commit();
            }
            runOnMainSync(a::finish);
        } catch(Throwable t){result.putString("error",android.util.Log.getStackTraceString(t));}
        finish(-1,result);
    }
}
