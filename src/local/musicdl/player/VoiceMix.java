package local.musicdl.player;

/** A mono microphone and a stereo music bus at 48 kHz. Never scale the microphone. */
final class VoiceMix {
    private float gain;
    private int hold, voicedBlocks;

    private final boolean weChat;
    private boolean shapeMusic;
    private double bass, z1, z2;

    VoiceMix() { this(""); }
    VoiceMix(String targetApp) { weChat = "com.tencent.mm".equals(targetApp); }

    void resetMusic(boolean playerOnly) {
        shapeMusic = weChat && playerOnly;
        gain = 0;
        clearFilter();
    }

    private void clearFilter() { bass = z1 = z2 = 0; }

    // 48 kHz. A gentle bass cut and a broad +3 dB peak around 2.7 kHz.
    // Shape only the music stem, before summing in the unmodified voice.
    private static final double LOW = 1 - Math.exp(-2 * Math.PI * 220 / 48000);
    private static final double W = 2 * Math.PI * 2700 / 48000;
    private static final double ALPHA = Math.sin(W) / (2 * .72);
    private static final double B = ALPHA / (1 + ALPHA);
    private static final double A1 = -2 * Math.cos(W) / (1 + ALPHA);
    private static final double A2 = (1 - ALPHA) / (1 + ALPHA);

    private int musicSample(int mono) {
        bass += LOW * (mono - bass);
        double band = B * mono + z1;
        z1 = z2 - A1 * band;
        z2 = -B * mono - A2 * band;
        double value = gain * (mono - .16 * bass + .41 * band);
        // Reserve headroom for unusually loud transients at high slider levels.
        double over = Math.abs(value) - 28000;
        if (over > 0) value = Math.copySign(28000 + over / (1 + over / 4767), value);
        return (int)Math.round(value);
    }

    int process(short[] mic, short[] music, int samples, short[] output, int volume) {
        int peak = 0;
        long energy = 0;
        for (short v : mic) {
            peak = Math.max(peak, Math.abs((int)v));
            energy += v * v;
        }
        // One click or a brief breath used to duck 280 ms of music. Require
        // two consecutive 10 ms blocks with sustained energy, without touching the mic.
        if (peak >= 1800 && energy >= 420L * 420 * mic.length)
            voicedBlocks = Math.min(2, voicedBlocks + 1);
        else voicedBlocks = 0;
        if (voicedBlocks == 2) hold = 20;
        else if (hold > 0) hold--;
        float target = Math.max(0, Math.min(volume, 100)) * (hold > 0 ? .003f : .01f);
        if (target == 0) gain = 0;
        float end = gain + (target - gain) * (gain > target ? .42f : .08f);
        float ramp = (end - gain) / mic.length;
        boolean filter = shapeMusic && target > 0 && samples > 0;
        if (!filter) clearFilter();
        int musicPeak = 0;
        for (int i = 0; i < mic.length; i++) {
            int voice = mic[i], j = i * 2;
            int mono = j + 1 < samples ? (music[j] + music[j + 1]) / 2 : 0;
            gain += ramp;
            // Reduce just the backing signal near a full-scale voice peak.
            int room = Math.max(0, 32767 - Math.abs(voice));
            int sample = filter && j + 1 < samples ? musicSample(mono) : Math.round(gain * mono);
            int added = Math.max(-room, Math.min(room, sample));
            output[j] = output[j + 1] = (short)(voice + added);
            musicPeak = Math.max(musicPeak, Math.abs(added));
        }
        gain = end;
        return peak << 16 | musicPeak;
    }
}
