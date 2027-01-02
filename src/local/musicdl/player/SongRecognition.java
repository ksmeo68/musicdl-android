package local.musicdl.player;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.projection.MediaProjection;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

final class SongRecognition {
    static final int SECONDS = 9;
    private static final int SAMPLE_RATE = AudioFingerprint.SAMPLE_RATE;

    static final class Match {
        final String title, artist;
        Match(String title, String artist) { this.title = title; this.artist = artist; }
    }

    static AudioDeviceInfo wiredInput(Context context) {
        AudioManager audio = context.getSystemService(AudioManager.class);
        for (AudioDeviceInfo device : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_USB_DEVICE:
                case AudioDeviceInfo.TYPE_USB_ACCESSORY:
                case AudioDeviceInfo.TYPE_AUX_LINE:
                case AudioDeviceInfo.TYPE_LINE_ANALOG:
                case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                    return device;
            }
        }
        return null;
    }

    static short[] capture(MediaProjection projection, AudioDeviceInfo wired,
                           BooleanSupplier cancelled) throws IOException {
        checkCancelled(cancelled);
        boolean internal = projection != null;
        String source = internal ? "手机内录" : wired == null ? "麦克风" : "有线输入";
        int channel = AudioFormat.CHANNEL_IN_MONO;
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, channel, format);
        if (minimum <= 0) throw new IOException("设备不支持当前录音格式。");
        AudioRecord recorder = null;
        try {
            AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioFormat(new AudioFormat.Builder().setEncoding(format).setChannelMask(channel)
                    .setSampleRate(SAMPLE_RATE).build())
                .setBufferSizeInBytes(Math.max(minimum, 16384));
            if (internal) {
                builder.setAudioPlaybackCaptureConfig(new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build());
            } else {
                builder.setAudioSource(MediaRecorder.AudioSource.MIC);
            }
            recorder = builder.build();
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("无法打开" + source + "。");
            if (!internal && wired != null && !recorder.setPreferredDevice(wired))
                throw new IOException("无法启用有线输入，请检查接线。");
            checkCancelled(cancelled);
            recorder.startRecording();
            if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                throw new IOException(source + "启动失败，请重试。");
            short[] samples = new short[SECONDS * SAMPLE_RATE];
            long deadline = SystemClock.elapsedRealtime() + (SECONDS + 3) * 1000L;
            int offset = 0;
            while (offset < samples.length && SystemClock.elapsedRealtime() < deadline) {
                checkCancelled(cancelled);
                int count = recorder.read(samples, offset, Math.min(1024, samples.length - offset), AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IOException("读取" + source + "失败，请重试。");
                if (count > 0 && !internal && wired != null) {
                    AudioDeviceInfo route = recorder.getRoutedDevice();
                    if (route == null || route.getId() != wired.getId())
                        throw new IOException("有线输入未接通或已断开，请检查接线。");
                }
                offset += count;
                if (count == 0) SystemClock.sleep(30);
            }
            if (offset < samples.length) throw new IOException(source + "没有录到足够的声音，请重试。");
            checkCancelled(cancelled);
            for (short sample : samples) if (Math.abs((int)sample) > 3) return samples;
            throw new IOException(internal ? "没有录到手机声音。请确认正在播放，部分应用禁止内录。"
                : source + "没有录到声音，请检查音源。");
        } catch (IllegalStateException | SecurityException | UnsupportedOperationException | IllegalArgumentException error) {
            throw new IOException("无法启动" + source + "，请检查录音授权和设备状态。", error);
        } finally {
            if (recorder != null) {
                try {
                    if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) recorder.stop();
                } finally { recorder.release(); }
            }
        }
    }

    static Match recognize(short[] samples, BooleanSupplier cancelled) throws Exception {
        AudioFingerprint.Signature signature = new AudioFingerprint().create(samples, cancelled);
        checkCancelled(cancelled);
        if (signature == null) return null;
        return lookup(signature.uri, signature.milliseconds, cancelled);
    }

    static Match lookup(String uri, int milliseconds, BooleanSupplier cancelled) throws Exception {
        checkCancelled(cancelled);
        String address = "https://amp.shazam.com/discovery/v5/en/US/iphone/-/tag/" + UUID.randomUUID()
            + "/" + UUID.randomUUID() + "?sync=true&webv3=true&sampling=true&shazamapiversion=v3";
        JSONObject fingerprint = new JSONObject().put("uri", uri).put("samplems", milliseconds);
        byte[] request = new JSONObject().put("signature", fingerprint).put("timezone", "UTC")
            .put("timestamp", System.currentTimeMillis()).put("context", new JSONObject()).put("geolocation", new JSONObject())
            .toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(13000);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "Shazam/14.46.0 (iPhone; iOS 16.3; Scale/3.00)");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(request.length);
            try (OutputStream output = connection.getOutputStream()) { output.write(request); }
            int status = connection.getResponseCode();
            if (status == 204) return null;
            if (status != 200) throw new IOException("识曲服务暂时不可用（HTTP " + status + "）。");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream response = new ByteArrayOutputStream()) {
                byte[] bytes = new byte[4096];
                int count;
                while ((count = input.read(bytes)) != -1) {
                    checkCancelled(cancelled);
                    if (response.size() + count > 256 * 1024) throw new IOException("识曲结果异常，请重试。");
                    response.write(bytes, 0, count);
                }
                JSONObject track = new JSONObject(new String(response.toByteArray(), StandardCharsets.UTF_8)).optJSONObject("track");
                if (track == null || track.optString("title").trim().isEmpty()) return null;
                return new Match(track.optString("title").trim(), track.optString("subtitle").trim());
            }
        } finally { connection.disconnect(); }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("已取消识曲。");
    }
}
