package local.musicdl.player;

import android.media.AudioFormat;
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

    static Match listen(BooleanSupplier cancelled, Runnable recordingFinished) throws Exception {
        short[] audio = record(cancelled);
        recordingFinished.run();
        return recognize(audio, cancelled);
    }

    private static short[] record(BooleanSupplier cancelled) throws IOException {
        int channel = AudioFormat.CHANNEL_IN_MONO;
        int format = AudioFormat.ENCODING_PCM_16BIT;
        int minimum = AudioRecord.getMinBufferSize(SAMPLE_RATE, channel, format);
        if (minimum <= 0) throw new IOException("这台手机暂时无法读取麦克风音频。");
        AudioRecord recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, channel, format,
            Math.max(minimum, 4096));
        try {
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("无法打开麦克风。");
            checkCancelled(cancelled);
            recorder.startRecording();
            short[] samples = new short[SECONDS * SAMPLE_RATE];
            long deadline = SystemClock.elapsedRealtime() + (SECONDS + 3) * 1000L;
            int offset = 0;
            while (offset < samples.length && SystemClock.elapsedRealtime() < deadline) {
                checkCancelled(cancelled);
                int count = recorder.read(samples, offset, Math.min(1024, samples.length - offset), AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IOException("读取麦克风失败，请重试。");
                offset += count;
                if (count == 0) SystemClock.sleep(30);
            }
            if (offset < samples.length) throw new IOException("麦克风没有录到足够的声音，请重试。");
            return samples;
        } catch (IllegalStateException | SecurityException error) {
            throw new IOException("无法打开麦克风，请检查麦克风权限。", error);
        } finally {
            try {
                if (recorder.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) recorder.stop();
            } finally { recorder.release(); }
        }
    }

    static Match recognize(short[] samples, BooleanSupplier cancelled) throws Exception {
        AudioFingerprint.Signature signature = new AudioFingerprint().create(samples, cancelled);
        checkCancelled(cancelled);
        if (signature == null) return null;
        String address = "https://amp.shazam.com/discovery/v5/en/US/iphone/-/tag/" + UUID.randomUUID()
            + "/" + UUID.randomUUID() + "?sync=true&webv3=true&sampling=true&shazamapiversion=v3";
        JSONObject fingerprint = new JSONObject().put("uri", signature.uri).put("samplems", signature.milliseconds);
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
