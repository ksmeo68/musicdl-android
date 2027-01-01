package local.musicdl.probe;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.audiofx.*;
import android.os.*;

/** Run only with TapSend. Refuses analysis unless routed to the remote submix.
 * Measures synthetic tones without retaining, playing or transmitting the input. */
public final class TapReceive extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle r = new Bundle();
        try {
            Context ctx=getTargetContext();
            if(ctx.getSystemService(AudioManager.class).getMode()!=0) throw new AssertionError("busy");
            Activity a=startActivitySync(new Intent().setClassName(ctx,"local.musicdl.player.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            AudioRecord rec=new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                    .setBufferSizeInBytes(19200).build();
            AcousticEchoCanceler ec=AcousticEchoCanceler.create(rec.getAudioSessionId());
            NoiseSuppressor ns=NoiseSuppressor.create(rec.getAudioSessionId());
            try {
                rec.startRecording();
                short[] samples=new short[480];
                for(int phase=0;phase<2;phase++) {
                    if (ec!=null) ec.setEnabled(phase==1);
                    if (ns!=null) ns.setEnabled(phase==1);
                    double[] levels=new double[3];
                    int[] hz={300,1800,5400};
                    int gaps=0;
                    for(int i=0;i<160;i++) {
                        AudioDeviceInfo input=rec.getRoutedDevice();
                        if(input==null || input.getType()!=AudioDeviceInfo.TYPE_REMOTE_SUBMIX)
                            throw new AssertionError("virtual input unavailable");
                        if(rec.read(samples,0,480)!=480) throw new AssertionError("read");
                        if(i<40) continue;
                        double power=0;
                        for(short v:samples) power+=v*v;
                        if(power<480*25) gaps++;
                        for(int k=0;k<hz.length;k++){
                            double coeff=2*Math.cos(2*Math.PI*hz[k]/48000),x=0,y=0;
                            for(short sample:samples){
                                double next=sample+coeff*x-y;
                                y=x; x=next;
                            }
                            levels[k]+=2*Math.sqrt(Math.max(0,x*x+y*y-coeff*x*y))/480/120;
                        }
                    }
                    r.putString("phase"+phase,String.format(java.util.Locale.ROOT,
                            "echo=%s noise=%s empty=%d levels=%.1f/%.1f/%.1f",
                            ec!=null&&ec.getEnabled(),ns!=null&&ns.getEnabled(),gaps,levels[0],levels[1],levels[2]));
                }
            } finally {
                if (ec!=null) ec.release();
                if (ns!=null) ns.release();
                rec.release();
            }
            runOnMainSync(a::finish);
        } catch(Throwable e){r.putString("error",LogString(e));}
        finish(-1,r);
    }
    private String LogString(Throwable e){return android.util.Log.getStackTraceString(e);}
}
