package local.musicdl.player;

import android.content.Context;
import android.os.SystemClock;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Optional SenseVoice Small data, verified before any native code sees it. */
final class VoiceDraft {
    private static final String[] FILES = {"tokens.txt", "model.int8.onnx"};
    private static final int[] LENGTHS = {315894, 239233841};
    private static final String[] SHA = {
        "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"};
    private static final String[] HOSTS = {"https://hf-mirror.com", "https://huggingface.co"};
    private static final String PATH = "/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/";
    private final File folder;
    VoiceDraft(Context context) { folder = new File(context.getNoBackupFilesDir(), "sensevoice-20240717"); }
    private File file(int i) { return new File(folder, FILES[i]); }
    private File partial(int i) { return new File(folder, FILES[i] + ".part"); }
    boolean ready() { return file(0).length() == LENGTHS[0] && file(1).length() == LENGTHS[1]; }
    boolean clear() {
        boolean ok = true;
        for (int i = 0; i < 2; i++) {
            if (file(i).exists()) ok &= file(i).delete();
            if (partial(i).exists()) ok &= partial(i).delete();
        }
        return ok;
    }
    private static void check(BooleanSupplier stopped) throws InterruptedIOException {
        if (stopped.getAsBoolean()) throw new InterruptedIOException("已取消");
    }
    private static boolean verified(File path, int i, BooleanSupplier stopped) throws Exception {
        if (path.length() != LENGTHS[i]) return false;
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(path)) {
            byte[] bytes = new byte[131072];
            for (int n; (n = input.read(bytes)) > 0;) { check(stopped); digest.update(bytes, 0, n); }
        }
        StringBuilder value = new StringBuilder();
        for (byte b : digest.digest()) value.append(String.format(Locale.ROOT, "%02x", b & 255));
        return SHA[i].contentEquals(value);
    }
    void install(BooleanSupplier stopped, Consumer<String> progress, TransferProgress transfer) throws Exception {
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("无法创建模型目录");
        if (folder.getUsableSpace() < LENGTHS[1] - partial(1).length() + 16000000L)
            throw new IOException("手机空间不足，请预留 260 MB");
        for (int i = 0; i < FILES.length; i++) {
            if (verified(file(i), i, stopped)) continue;
            File temp = partial(i);
            for (int tries = 0; tries < 4; tries++) {
                check(stopped);
                try {
                    if (temp.length() < LENGTHS[i])
                        download(HOSTS[tries % HOSTS.length] + PATH + FILES[i], temp, i, stopped, progress, transfer);
                    transfer.stage("正在校验…");
                    progress.accept(i == 0 ? "正在校验词表…" : "正在校验模型…");
                    if (!verified(temp, i, stopped)) {
                        if (temp.length() >= LENGTHS[i]) temp.delete();
                        throw new IOException("模型校验失败");
                    }
                    if (!temp.renameTo(file(i))) throw new IOException("无法保存模型");
                    break;
                } catch (IOException error) {
                    check(stopped);
                    if (tries == 3) throw new IOException("模型下载未完成，可稍后继续", error);
                    transfer.stage("正在重新连接…");
                    progress.accept("连接中断，正在切换下载来源…");
                }
            }
        }
    }
    private void download(String source, File temp, int i, BooleanSupplier stopped,
                          Consumer<String> progress, TransferProgress transfer) throws Exception {
        long base = i == 0 ? 0 : LENGTHS[0];
        long fullSize = (long)LENGTHS[0] + LENGTHS[1];
        transfer.bytes(base + temp.length(), fullSize);
        progress.accept(i == 0 ? "正在下载词表…" : "正在下载离线模型…");
        HttpURLConnection http = (HttpURLConnection)new URL(source).openConnection();
        http.setConnectTimeout(10000);
        http.setReadTimeout(20000);
        http.setRequestProperty("Accept-Encoding", "identity");
        long offset = temp.length();
        if (offset > 0) http.setRequestProperty("Range", "bytes=" + offset + "-");
        try {
            int code = http.getResponseCode();
            if (!"https".equals(http.getURL().getProtocol()) || (code != 200 && code != 206)) throw new IOException("下载服务不可用");
            boolean resume = code == 206;
            if (resume && !String.valueOf(http.getHeaderField("Content-Range")).startsWith("bytes " + offset + "-"))
                throw new IOException("续传位置错误");
            long total = resume ? offset : 0;
            transfer.bytes(base + total, fullSize);
            try (InputStream input = http.getInputStream(); FileOutputStream out = new FileOutputStream(temp, resume)) {
                byte[] bytes = new byte[65536];
                for (int n; (n = input.read(bytes)) != -1;) {
                    check(stopped);
                    total += n;
                    if (total > LENGTHS[i]) throw new IOException("文件长度不符");
                    out.write(bytes, 0, n);
                    transfer.bytes(base + total, fullSize);
                }
            }
        } finally { http.disconnect(); }
    }

    Lyrics run(Context context, PlaybackService.Item item, int duration, BooleanSupplier stopped,
               Consumer<String> progress) throws Exception {
        check(stopped);
        progress.accept("正在加载 SenseVoice Small…");
        if (!verified(file(0), 0, stopped) || !verified(file(1), 1, stopped))
            throw new IOException("模型不完整，请重新下载");
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.getModelConfig().getSenseVoice().setModel(file(1).getAbsolutePath());
        config.getModelConfig().getSenseVoice().setLanguage("auto");
        config.getModelConfig().getSenseVoice().setUseInverseTextNormalization(true);
        config.getModelConfig().setTokens(file(0).getAbsolutePath());
        config.getModelConfig().setNumThreads(2);
        OfflineRecognizer recognizer = new OfflineRecognizer(null, config);
        StringBuilder text = new StringBuilder();
        try {
            AudioSamples.transcribe(context, item.uri, stopped, (samples, offset) -> {
                check(stopped);
                progress.accept("正在本机听写 · " + MusicSources.clock(offset / 1000) + " / " + MusicSources.clock(duration / 1000));
                if (samples.length < 4000) return;
                float[] data = new float[samples.length];
                double energy = 0;
                for (int i = 0; i < data.length; i++) {
                    data[i] = samples[i] / 32768f;
                    energy += data[i] * data[i];
                }
                if (energy / samples.length < 0.000001) return;
                OfflineStream stream = recognizer.createStream();
                try {
                    stream.acceptWaveform(data, 16000);
                    recognizer.decode(stream);
                    OfflineRecognizerResult result = recognizer.getResult(stream);
                    String words = result.getText().replaceAll("<\\|[^>]*\\|>", "").replaceAll("[\\r\\n\\[\\]]", " ").trim();
                    if (words.isEmpty()) return;
                    float[] times = result.getTimestamps();
                    int at = offset;
                    if (times != null && times.length > 0 && times[0] > 0 && times[0] < samples.length / 16000f)
                        at += Math.round(times[0] * 1000);
                    text.append(String.format(Locale.ROOT, "[%02d:%02d.%03d]", at / 60000, at / 1000 % 60, at % 1000))
                        .append(words).append('\n');
                    if (text.length() > 80000) throw new IOException("听写内容过长");
                } finally { stream.release(); }
            });
        } finally { recognizer.release(); }
        check(stopped);
        if (text.length() == 0) throw new IOException("未识别到清晰人声");
        return Lyrics.saveDraft(context, item, text.toString());
    }
}
