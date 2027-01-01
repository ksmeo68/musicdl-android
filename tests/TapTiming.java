package local.musicdl.player;

import android.content.Context;
import android.media.*;
import android.os.Looper;
import java.lang.reflect.Field;
import java.util.Locale;

/** Device-only bench. Synthetic multitone, no target application, no network, no audio saved.
 * Use an idle device. The mic supplies the real read clock and is never routed or monitored. */
public final class TapTiming {
    private static Object field(Object instance, String name) throws Exception {
        Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(instance);
    }
    private static final int FRAMES = 480;
    private static final int[] FREQ = {300, 1800, 5400};
    private static final int RATE = 48000;
    private static final int RUN = 240;
    private static final int START = 40;

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object at = thread.getMethod("systemMain").invoke(null);
        Context context = (Context)thread.getMethod("getSystemContext").invoke(at);
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            try (MixRoute route = new MixRoute(context)) {
                Context owner = (Context)field(route, "shell");
                AudioManager manager = owner.getSystemService(AudioManager.class);
                if (manager.getMode()!=AudioManager.MODE_NORMAL || manager.isMusicActive())
                    throw new IllegalStateException("audio busy");
                route.select(android.os.Process.myUid(), MixMode.PLAYER);
                AudioRecord tap = (AudioRecord)field(route, "music");
                AudioRecord clock = new AudioRecord.Builder().setContext(owner)
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                        .setPrivacySensitive(false)
                        .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
                        .setBufferSizeInBytes(Math.max(4800,AudioRecord.getMinBufferSize(RATE,16,2))).build();
                AudioTrack.Builder builder = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                        .setAudioFormat(format(AudioFormat.CHANNEL_OUT_STEREO))
                        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(FRAMES*4*10);
                AudioTrack.Builder.class.getMethod("setContext",Context.class).invoke(builder,owner);
                AudioTrack tone = builder.build();
                try {
                    short[] pulses = new short[FRAMES*20];
                    for (int i=0;i<pulses.length/2;i++) {
                        double v=0;
                        for(int hz:FREQ) v+=240*Math.sin(2*Math.PI*hz*i/RATE);
                        pulses[2*i]=pulses[2*i+1]=(short)Math.round(v);
                    }
                    if(tone.write(pulses,0,pulses.length)!=pulses.length ||
                            tone.setLoopPoints(0,pulses.length/2,-1)!=0) throw new AssertionError("source");
                    clock.startRecording();
                    tone.play();
                    if(args.length > 0 && args[0].equals("old")) measure(manager,clock,tap,false);
                    else measure(manager,clock,tap,true);
                } finally {
                    tone.release();
                    clock.release();
                }
            }
        } catch(Throwable t) { t.printStackTrace(System.out); System.exit(1); }
        System.exit(0);
    }

    private static AudioFormat format(int mask) {
        return new AudioFormat.Builder().setChannelMask(mask).setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build();
    }

    private static void measure(AudioManager manager,AudioRecord clock,AudioRecord tap,boolean buffered) {
        short[] scratch = new short[FRAMES], voice = new short[FRAMES];
        short[] block = new short[2*FRAMES], input = new short[8*FRAMES], out = new short[2*FRAMES];
        MusicBuffer fifo = new MusicBuffer();
        VoiceMix mix = new VoiceMix();
        int shortReads=0, missing=0, clipped=0, quiet=0, max=0;
        double[] band=new double[3];
        for(int frame=0;frame<RUN+START;frame++){
            if(frame%20==0 && manager.getMode()!=AudioManager.MODE_NORMAL) throw new IllegalStateException("call");
            if(clock.read(scratch,0,FRAMES)!=FRAMES) throw new AssertionError("clock");
            int n=tap.read(input,0,buffered?input.length:block.length,AudioRecord.READ_NON_BLOCKING);
            if(n<0) throw new AssertionError("tap "+n);
            if(buffered) n=fifo.pull(input,n,block);
            else System.arraycopy(input,0,block,0,n);
            mix.process(voice,block,n,out,20);
            if(frame<START) continue;
            if(n<block.length) shortReads++;
            missing+=FRAMES-n/2;
            double power=0;
            for(int i=0;i<FRAMES;i++){
                int val=out[2*i];
                power+=val*val;
                max=Math.max(max,Math.abs(val));
                if(Math.abs(val)>=32767) clipped++;
            }
            if(power<FRAMES*4) quiet++;
            for(int k=0;k<FREQ.length;k++){
                double coeff=2*Math.cos(2*Math.PI*FREQ[k]/RATE),a=0,b=0;
                for(int i=0;i<FRAMES;i++){
                    double next=out[2*i]+coeff*a-b;
                    b=a; a=next;
                }
                band[k]+=2*Math.sqrt(Math.max(0,a*a+b*b-coeff*a*b))/FRAMES/RUN;
            }
        }
        System.out.printf(Locale.ROOT,"buffered=%b blocks=%d incomplete=%d missingFrames=%d quietBlocks=%d clipped=%d peak=%d levels=%.1f/%.1f/%.1f%n",
                buffered,RUN,shortReads,missing,quiet,clipped,max,band[0],band[1],band[2]);
    }
}
