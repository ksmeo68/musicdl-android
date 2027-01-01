package local.musicdl.player;
import android.content.Context;
import android.os.Looper;
import android.media.*;

/** Headless, audio-disabled emulator only. Synthetic pulses into the test receiver. */
public final class RouteProbe {
    public static void main(String[] args) throws Exception {
        if (!android.os.Build.PRODUCT.startsWith("sdk_"))
            throw new IllegalArgumentException("emulator only");
        Looper.prepareMainLooper();
        Class<?> thread = Class.forName("android.app.ActivityThread");
        Object at = thread.getMethod("systemMain").invoke(null);
        Context context = (Context)thread.getMethod("getSystemContext").invoke(at);
        try (MixRoute route = new MixRoute(context)) {
            int receiver = context.getPackageManager().getApplicationInfo("local.musicdl.player", 0).uid;
            route.open(android.os.Process.myUid(), receiver);
            AudioTrack track = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                    .setAudioFormat(new AudioFormat.Builder().setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(48000).build();
            short[] pulses = new short[48000];
            for (int i=0; i<pulses.length; i++) pulses[i] = (short)((i / 80) % 2 == 0 ? 8000 : -8000);
            track.play();
            new Thread(() -> {
                for (int i=0; i<20; i++) track.write(pulses, 0, pulses.length);
            }).start();
            int peak = 0;
            for (int i = 0; i < 480; i++) {
                route.select(android.os.Process.myUid(), i / 160);
                int level = route.pump(i < 400 ? 50 : 0, i % 20 == 0) & 65535;
                peak = Math.max(level, peak);
                if (i >= 400 && level != 0) throw new AssertionError("not muted");
            }
            System.out.println("Peak added " + peak);
            if (peak == 0) throw new AssertionError("silent playback tap");
            System.out.println("PASS: audio policy + mic + playback tap + injection");
        } catch (Throwable e) { e.printStackTrace(System.out); System.exit(1); }
        System.exit(0);
    }
}
