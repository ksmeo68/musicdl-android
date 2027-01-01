package local.musicdl.player;

import android.content.Context;
import android.media.*;
import android.os.Looper;
import java.lang.reflect.Field;

/** Isolated virtual-mic test. Feed only generated tones to the local test receiver. */
public final class TapSend {
    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object at = thread.getMethod("systemMain").invoke(null);
        Context context = (Context)thread.getMethod("getSystemContext").invoke(at);
        try (MixRoute route = new MixRoute(context)) {
            AudioManager am=context.getSystemService(AudioManager.class);
            if (am.getMode()!=0 || am.isMusicActive()) throw new IllegalStateException("busy");
            int receiver=context.getPackageManager().getApplicationInfo("local.musicdl.player",0).uid;
            route.open(android.os.Process.myUid(), receiver);
            Field field=MixRoute.class.getDeclaredField("feed");
            field.setAccessible(true);
            AudioTrack feed=(AudioTrack)field.get(route);
            short[] signal=new short[960];
            for(int i=0;i<480;i++) {
                double t=2*Math.PI*i/48000;
                signal[i*2]=signal[i*2+1]=(short)Math.round(900*(Math.sin(300*t)+Math.sin(1800*t)+Math.sin(5400*t)));
            }
            long start=android.os.SystemClock.elapsedRealtime();
            System.out.println("Ready for local receiver");
            for(int n=0;android.os.SystemClock.elapsedRealtime()-start<8000;n++) {
                if(n%20==0 && am.getMode()!=0) break;
                if(feed.write(signal,0,signal.length)!=signal.length) throw new AssertionError("write");
            }
        } catch(Throwable t) { t.printStackTrace(System.out); System.exit(1); }
        System.exit(0);
    }
}
