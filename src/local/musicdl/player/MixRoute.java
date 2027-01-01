package local.musicdl.player;

import android.content.Context;
import android.media.*;
import java.lang.reflect.Method;

/**
 * Only loaded inside the user-authorized Shizuku service. The OS still checks
 * MODIFY_AUDIO_ROUTING. Unsupported ROMs fail closed, with no speaker fallback.
 */
final class MixRoute implements AutoCloseable {
    private static final String BASE = "android.media.audiopolicy.";
    private static final int RATE = 48000, PCM = AudioFormat.ENCODING_PCM_16BIT;
    private final Context shell;
    private final AudioManager manager;
    private Object policy;
    private AudioRecord mic, music;
    private AudioTrack feed;
    String stage = "音频策略";
    private final short[] voice = new short[480], backing = new short[960], output = new short[960];
    private final VoiceMix mixer = new VoiceMix();

    MixRoute(Context context) throws Exception {
        // A UserService has shell UID but its base context can carry the host package.
        Context base = context.createPackageContext("com.android.shell", 0);
        shell = new android.content.ContextWrapper(base) {
            @Override public String getOpPackageName() { return "com.android.shell"; }
            @Override public android.content.AttributionSource getAttributionSource() {
                return new android.content.AttributionSource.Builder(android.os.Process.myUid())
                        .setPackageName(getOpPackageName()).build();
            }
        };
        manager = shell.getSystemService(AudioManager.class);
    }

    private static Class<?> type(String name) throws Exception { return Class.forName(BASE + name); }

    private static AudioFormat format(int mask) {
        return new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(mask).setEncoding(PCM).build();
    }

    private static Object mix(int uid, boolean input) throws Exception {
        Class<?> rule = type("AudioMixingRule"), builder = type("AudioMixingRule$Builder");
        Object spec = builder.getConstructor().newInstance();
        int role = rule.getField(input ? "MIX_ROLE_INJECTOR" : "MIX_ROLE_PLAYERS").getInt(null);
        builder.getMethod("setTargetMixRole", int.class).invoke(spec, role);
        builder.getMethod("addMixRule", int.class, Object.class)
                .invoke(spec, rule.getField("RULE_MATCH_UID").getInt(null), Integer.valueOf(uid));
        Class<?> mix = type("AudioMix"), mb = type("AudioMix$Builder");
        Object b = mb.getConstructor(rule).newInstance(builder.getMethod("build").invoke(spec));
        int flags = mix.getField("ROUTE_FLAG_LOOP_BACK").getInt(null);
        if (!input) flags |= mix.getField("ROUTE_FLAG_RENDER").getInt(null);
        mb.getMethod("setRouteFlags", int.class).invoke(b, flags);
        mb.getMethod("setFormat", AudioFormat.class).invoke(b, format(AudioFormat.CHANNEL_OUT_STEREO));
        return mb.getMethod("build").invoke(b);
    }

    void open(int owner, int target) throws Exception {
        stage = "真实麦克风";
        mic = new AudioRecord.Builder().setContext(shell)
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setPrivacySensitive(false)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
                .setBufferSizeInBytes(Math.max(4800, AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, PCM)))
                .build();
        mic.startRecording();
        readVoice();
        stage = "应用音频路由";
        Object source = mix(owner, false), destination = mix(target, true);
        Class<?> pb = type("AudioPolicy$Builder"), ap = type("AudioPolicy"), am = type("AudioMix");
        Object b = pb.getConstructor(Context.class).newInstance(shell);
        Method add = pb.getMethod("addMix", am);
        add.invoke(b, source);
        add.invoke(b, destination);
        Object candidate = pb.getMethod("build").invoke(b);
        int result = (int)AudioManager.class.getMethod("registerAudioPolicy", ap).invoke(manager, candidate);
        if (result != 0) throw new IllegalStateException("register " + result);
        policy = candidate;
        stage = "播放器音频输入";
        music = (AudioRecord)ap.getMethod("createAudioRecordSink", am).invoke(policy, source);
        music.startRecording();
        if (music.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
        stage = "目标应用麦克风";
        feed = (AudioTrack)ap.getMethod("createAudioTrackSource", am).invoke(policy, destination);
        feed.play();
        stage = "音频传输";
    }

    private void readVoice() {
        if (mic.read(voice, 0, voice.length) != voice.length) throw new IllegalStateException("mic read");
    }

    int pump(int gain, boolean check) {
        readVoice();
        if (check) {
            AudioRecordingConfiguration c = mic.getActiveRecordingConfiguration();
            if (c != null && c.isClientSilenced()) {
                stage = "麦克风被系统静音";
                throw new IllegalStateException(stage);
            }
        }
        // A paused player must never block live speech or replay the previous block.
        int n = music.read(backing, 0, backing.length, AudioRecord.READ_NON_BLOCKING);
        if (n < 0) throw new IllegalStateException("music read " + n);
        int peaks = mixer.process(voice, backing, n, output, gain);
        if (feed.write(output, 0, output.length) != output.length) throw new IllegalStateException("track write");
        return peaks;
    }

    @Override public void close() {
        if (policy != null) {
            try {
                AudioManager.class.getMethod("unregisterAudioPolicy", type("AudioPolicy")).invoke(manager, policy);
            } catch (Exception ignored) {}
            policy = null;
        }
        if (feed != null) feed.release();
        if (music != null) music.release();
        if (mic != null) mic.release();
    }
}
