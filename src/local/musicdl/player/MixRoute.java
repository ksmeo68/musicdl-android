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
    private Object policy, tapPolicy;
    private int mode = -1;
    private AudioRecord mic, music;
    private AudioTrack feed;
    String stage = "音频策略";
    private final short[] voice = new short[480], backing = new short[960], output = new short[960];
    private final VoiceMix mixer;
    private final MusicBuffer fifo = new MusicBuffer();
    private final short[] incoming = new short[MusicBuffer.BLOCK * 4];

    MixRoute(Context context) throws Exception {
        this(context, "");
    }

    MixRoute(Context context, String targetApp) throws Exception {
        mixer = new VoiceMix(targetApp);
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

    private static Object mix(int uid, boolean input, int mode) throws Exception {
        Class<?> rule = type("AudioMixingRule"), builder = type("AudioMixingRule$Builder");
        Object spec = builder.getConstructor().newInstance();
        int role = rule.getField(input ? "MIX_ROLE_INJECTOR" : "MIX_ROLE_PLAYERS").getInt(null);
        builder.getMethod("setTargetMixRole", int.class).invoke(spec, role);
        Method add = builder.getMethod("addMixRule", int.class, Object.class);
        if (input || mode == MixMode.PLAYER) {
            add.invoke(spec, rule.getField("RULE_MATCH_UID").getInt(null), Integer.valueOf(uid));
        } else {
            // Explicit playback usages. Never tap the virtual microphone itself.
            int usage = rule.getField("RULE_MATCH_ATTRIBUTE_USAGE").getInt(null);
            int[] common = {AudioAttributes.USAGE_UNKNOWN, AudioAttributes.USAGE_MEDIA,
                    AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_ALARM, AudioAttributes.USAGE_NOTIFICATION,
                    AudioAttributes.USAGE_NOTIFICATION_EVENT, AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
                    AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE, AudioAttributes.USAGE_ASSISTANCE_SONIFICATION,
                    AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY, AudioAttributes.USAGE_ASSISTANT};
            for (int u : common) add.invoke(spec, usage, new AudioAttributes.Builder().setUsage(u).build());
            if (mode == MixMode.ALL) {
                for (int u : new int[]{AudioAttributes.USAGE_VOICE_COMMUNICATION,
                        AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING})
                    add.invoke(spec, usage, new AudioAttributes.Builder().setUsage(u).build());
            }
        }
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
        Object destination = mix(target, true, MixMode.PLAYER);
        policy = register(destination);
        stage = "目标应用麦克风";
        // AudioPolicy's factory methods fall back to the process application. In a
        // Shizuku UserService this is not the context that registered the policy.
        AudioTrack.Builder stream = new AudioTrack.Builder().setAudioFormat(format(AudioFormat.CHANNEL_OUT_STEREO))
                .setBufferSizeInBytes(Math.max(7680, AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_STEREO, PCM)))
                .setAudioAttributes(attributes(destination, true));
        AudioTrack.Builder.class.getMethod("setContext", Context.class).invoke(stream, shell);
        feed = stream.build();
        feed.play();
    }

    private static AudioAttributes attributes(Object mix, boolean inject) throws Exception {
        String address = (String)type("AudioMix").getMethod("getRegistration").invoke(mix);
        if (address == null || address.isEmpty()) throw new IllegalStateException("Unregistered mix");
        AudioAttributes.Builder attrs = new AudioAttributes.Builder();
        if (inject) attrs.setUsage(AudioAttributes.class.getField("USAGE_VIRTUAL_SOURCE").getInt(null));
        else AudioAttributes.Builder.class.getMethod("setInternalCapturePreset", int.class)
                .invoke(attrs, MediaRecorder.AudioSource.REMOTE_SUBMIX);
        AudioAttributes.Builder.class.getMethod("addTag", String.class)
                .invoke(attrs, address.startsWith("addr=") ? address : "addr=" + address);
        return attrs.build();
    }

    private Object register(Object mix) throws Exception {
        Class<?> pb = type("AudioPolicy$Builder"), ap = type("AudioPolicy");
        Object b = pb.getConstructor(Context.class).newInstance(shell);
        pb.getMethod("addMix", type("AudioMix")).invoke(b, mix);
        Object candidate = pb.getMethod("build").invoke(b);
        int result = (int)AudioManager.class.getMethod("registerAudioPolicy", ap).invoke(manager, candidate);
        if (result != 0) throw new IllegalStateException("register " + result);
        return candidate;
    }

    // Changing the playback tap leaves the live mic and the destination's recording session intact.
    void select(int owner, int requested) throws Exception {
        if (mode == requested) return;
        stage = "切换声音来源";
        releaseTap();
        fifo.reset();
        mixer.resetMusic(requested == MixMode.PLAYER);
        Object source = mix(owner, false, requested);
        tapPolicy = register(source);
        stage = "播放声音采集";
        AudioRecord.Builder tap = new AudioRecord.Builder().setContext(shell)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_STEREO))
                .setBufferSizeInBytes(Math.max(15360, AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, PCM)));
        AudioRecord.Builder.class.getMethod("setAudioAttributes", AudioAttributes.class)
                .invoke(tap, attributes(source, false));
        music = tap.build();
        music.startRecording();
        if (music.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException();
        mode = requested;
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
        int count = music.read(incoming, 0, incoming.length, AudioRecord.READ_NON_BLOCKING);
        if (count < 0) throw new IllegalStateException("music read " + count);
        if (gain == 0) fifo.reset();
        int n = gain == 0 ? 0 : fifo.pull(incoming, count, backing);
        int peaks = mixer.process(voice, backing, n, output, gain);
        if (feed.write(output, 0, output.length) != output.length) throw new IllegalStateException("track write");
        return peaks;
    }

    private void unregister(Object p) {
        if (p == null) return;
        try {
            AudioManager.class.getMethod("unregisterAudioPolicy", type("AudioPolicy")).invoke(manager, p);
        } catch (Exception ignored) {}
    }

    private void releaseTap() {
        if (music != null) music.release();
        music = null;
        unregister(tapPolicy);
        tapPolicy = null;
        mode = -1;
    }

    @Override public void close() {
        unregister(policy);
        policy = null;
        if (feed != null) feed.release();
        releaseTap();
        if (mic != null) mic.release();
    }
}
