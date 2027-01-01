package local.musicdl.player;

import java.util.Arrays;
import java.util.Random;

/** Plain JVM test. Does not use the Android microphone or any media files. */
public final class MusicClarityCheck {
    private static void require(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static void verifyMusic() {
        VoiceMix mixer = new VoiceMix();
        short[] mic = new short[480], music = new short[960], out = new short[960];
        for (int i=0;i<480;i++) {
            short sample=(short)(9000*Math.sin(2*Math.PI*2450*i/48000));
            music[2*i]=music[2*i+1]=sample;
        }
        for(int i=0;i<200;i++) mixer.process(mic,music,960,out,20);
        for(int i=0;i<960;i++) require(Math.abs(out[i]-music[i]*.2f)<1,"tone changed");
    }

    private static void verifyDucking() {
        short[] voice=new short[480], music=new short[960], out=new short[960];
        Arrays.fill(music,(short)10000);
        VoiceMix mix=new VoiceMix();
        for(int i=0;i<150;i++) mix.process(voice,music,960,out,20);
        int before=out[958];
        voice[0]=2200;
        mix.process(voice,music,960,out,20);
        voice[0]=0;
        for(int i=0;i<15;i++) mix.process(voice,music,960,out,20);
        int click=out[958];
        for(int i=0;i<voice.length;i++) voice[i]=(short)(2400*Math.sin(2*Math.PI*i/96));
        for(int i=0;i<18;i++) mix.process(voice,music,960,out,20);
        int speaking=out[958]-voice[479];
        System.out.printf("20%% send: clean=%d after single tick=%d speaking=%d%n",before,click,speaking);
        require(click>=before*.98,"single tick ducked music");
        require(speaking<before*.55 && speaking>before*.25,"voice ducking missing");
    }

    private static double response(VoiceMix mix, boolean player, int hz) {
        mix.resetMusic(player);
        short[] mic = new short[480], music = new short[960], out = new short[960];
        for (int i = 0; i < 480; i++)
            music[2*i] = music[2*i+1] = (short)(10000 * Math.sin(2*Math.PI*hz*i/48000));
        for (int i = 0; i < 200; i++) mix.process(mic, music, music.length, out, 20);
        double input = 0, output = 0;
        for (int i = 0; i < 960; i++) {
            input += music[i] * music[i];
            output += out[i] * out[i];
        }
        return 10 * Math.log10(output / (.04 * input));
    }

    private static void verifyWeChat() {
        VoiceMix mix = new VoiceMix("com.tencent.mm");
        double bass = response(mix, true, 100);
        double detail = response(mix, true, 2700);
        double treble = response(mix, true, 12000);
        System.out.printf("WeChat dB (100, 2700, 12000 Hz): %.2f %.2f %.2f%n", bass, detail, treble);
        require(bass < -1 && bass > -2 && detail > 2.5 && detail < 3.5 && Math.abs(treble) < .5,
                "unexpected WeChat response");
        require(Math.abs(response(mix, false, 2700)) < .01, "effect leaked to mixed phone audio");
        require(Math.abs(response(new VoiceMix("com.tencent.tmgp.sgame"), true, 2700)) < .01,
                "effect leaked to game");
        short[] mic = new short[480], music = new short[960], out = new short[960];
        mix.resetMusic(true);
        Arrays.fill(music, Short.MAX_VALUE);
        for (int i = 0; i < 150; i++) mix.process(mic, music, 960, out, 100);
        for (int i = 0; i < 480; i++) mic[i] = (short)(i * 117);
        mix.process(mic, music, 960, out, 0);
        for (int i = 0; i < 480; i++) require(out[2*i] == mic[i], "mute changed voice");
        Arrays.fill(music, (short)0);
        mix.process(mic, music, 960, out, 100);
        for (int i = 0; i < 480; i++) require(out[2*i] == mic[i], "filter replayed muted music");
    }

    public static void main(String[] args) {
        verifyWeChat();
        MusicBuffer fifo = new MusicBuffer();
        short[] out = new short[960], packet = new short[3840], mic = new short[480];
        int read=0, written=0;
        for (int tick=0;tick<300;tick++) {
            int count = tick%3 == 0 ? 2880 : 0;
            for(int j=0;j<count;j++) packet[j]=(short)written++;
            require(fifo.pull(packet,count,out)==960,"gap in 30ms bursts");
            for(short v:out) require(v==(short)read++,"reordered samples");
        }
        fifo.reset();
        require(fifo.pull(packet,0,out)==0,"old audio after switch");
        VoiceMix mix=new VoiceMix("com.tencent.mm");
        Random r = new Random(481);
        for (int n=0;n<400;n++) {
            for(int i=0;i<mic.length;i++) mic[i]=(short)r.nextInt();
            Arrays.fill(packet,(short)(n%2==0 ? 32767 : -32768));
            int volume=n%3==0 ? 0 : 100;
            int count=n%5==0 ? 0 : 960;
            if (n%20==0) mix.resetMusic(true);
            mix.process(mic,packet,count,out,volume);
            for(int i=0;i<480;i++) {
                int added=out[2*i]-mic[i];
                if(volume==0 || count==0) require(added==0,"mic changed");
                require(Math.abs(added)<=Math.max(0,32767-Math.abs((int)mic[i])),"overflow");
            }
        }
        verifyMusic();
        verifyDucking();
        System.out.println("PASS: burst timing, voice, silence, clipping, music response");
    }
}
