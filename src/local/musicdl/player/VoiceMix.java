package local.musicdl.player;

/** A mono microphone and a stereo music bus at 48 kHz. Never scale the microphone. */
final class VoiceMix {
    private float gain;
    private int hold, voicedBlocks;

    void resetMusic() { gain = 0; }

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
        int musicPeak = 0;
        for (int i = 0; i < mic.length; i++) {
            int voice = mic[i], j = i * 2;
            int mono = j + 1 < samples ? (music[j] + music[j + 1]) / 2 : 0;
            gain += ramp;
            // Reduce just the backing signal near a full-scale voice peak.
            int room = Math.max(0, 32767 - Math.abs(voice));
            int added = Math.max(-room, Math.min(room, Math.round(gain * mono)));
            output[j] = output[j + 1] = (short)(voice + added);
            musicPeak = Math.max(musicPeak, Math.abs(added));
        }
        gain = end;
        return peak << 16 | musicPeak;
    }
}
