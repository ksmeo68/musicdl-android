package local.musicdl.check;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;


/** Run only on the muted test AVD with RouteProbe. No audio is saved. */
public final class MixCheck extends Instrumentation {
    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            if (!Build.PRODUCT.startsWith("sdk_")) throw new AssertionError("emulator only");
            Context context = getTargetContext();
            Activity a = startActivitySync(new Intent().setClassName(context,"local.musicdl.player.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            AudioRecord mic = new AudioRecord.Builder()
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION).build();
            int peak = 0, nonzero = 0;
            short[] frames = new short[480];
            try {
                mic.startRecording();
                for (int i=0;i<380;i++) {
                    if (mic.read(frames,0,480) != 480) throw new AssertionError("read");
                    for (short v : frames) {
                        peak = Math.max(peak, Math.abs((int)v));
                        if (v != 0) nonzero++;
                    }
                }
            } finally { mic.release(); }
            result.putString("receiver","peak=" + peak + " samples=" + nonzero);
            if (nonzero < 1000) throw new AssertionError("no music at receiver");
            finish(-1,result);
        } catch (Throwable t) {
            result.putString("error",android.util.Log.getStackTraceString(t));
            finish(0,result);
        }
    }
}
