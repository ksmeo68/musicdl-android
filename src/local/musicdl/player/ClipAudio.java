package local.musicdl.player;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaFormat;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Edits use original-file times. Only app-created temporary files are writable. */
final class ClipAudio {
    static final class Edit {
        final int from, to;
        final boolean quiet;
        Edit(int from, int to, boolean quiet) {
            this.from = from;
            this.to = to;
            this.quiet = quiet;
        }
    }

    final File source, result;
    final List<Edit> edits = new ArrayList<>();
    private int rate, channels;
    private long frames;
    private int[] peaks = new int[1024];
    int duration;

    ClipAudio(File cache) throws IOException {
        source = File.createTempFile("clip-", ".wav", cache);
        result = new File(source.getPath() + ".preview.wav");
    }

    void dispose() { source.delete(); result.delete(); }

    private static void check(BooleanSupplier cancel) throws IOException {
        if (cancel.getAsBoolean()) throw new InterruptedIOException("已取消");
    }

    private void header(RandomAccessFile file) throws IOException {
        int bytes = (int)(file.length() - 44);
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(0x46464952).putInt(bytes + 36).putInt(0x45564157).putInt(0x20746d66)
            .putInt(16).putShort((short)1).putShort((short)channels).putInt(rate)
            .putInt(rate * channels * 2).putShort((short)(channels * 2)).putShort((short)16)
            .putInt(0x61746164).putInt(bytes);
        file.seek(0);
        file.write(h.array());
    }

    void load(Context context, String uri, BooleanSupplier cancel) throws Exception {
        try (RandomAccessFile file = new RandomAccessFile(source, "rw")) {
            file.seek(44);
            ByteBuffer block = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
            AudioSamples.decodePcm(context, uri, 0, cancel, (pcm, fmt, time) -> {
                int hz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                int ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                int enc = fmt.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
                boolean fp = enc == AudioFormat.ENCODING_PCM_FLOAT;
                if (hz < 8000 || ch < 1 || ch > 2 || (!fp && enc != AudioFormat.ENCODING_PCM_16BIT)
                        || (rate != 0 && (rate != hz || channels != ch)))
                    throw new IOException("暂不支持这种采样格式，请选择单声道或立体声音频");
                rate = hz;
                channels = ch;
                pcm.order(ByteOrder.LITTLE_ENDIAN);
                int step = Math.max(1, rate / 20);
                while (pcm.remaining() >= ch * (fp ? 4 : 2)) {
                    int bin = (int)(frames / step);
                    if (bin >= peaks.length) peaks = Arrays.copyOf(peaks, peaks.length * 2);
                    for (int i = 0; i < ch; i++) {
                        short v = fp ? (short)Math.round(32767 * Math.max(-1, Math.min(1, pcm.getFloat()))) : pcm.getShort();
                        peaks[bin] = Math.max(peaks[bin], Math.abs((int)v));
                        block.putShort(v);
                    }
                    frames++;
                    if (!block.hasRemaining()) {
                        file.write(block.array());
                        block.clear();
                        if (file.length() > 1500000000L) throw new IOException("文件太长，请选择较短的音频");
                        if (file.length() % 4194304L == 44 && source.getUsableSpace() < 33554432L)
                            throw new IOException("手机剩余空间不足");
                    }
                }
                return false;
            });
            if (frames < rate / 4 || rate == 0) throw new IOException("没有足够的音频可供剪辑");
            file.write(block.array(), 0, block.position());
            duration = (int)Math.round(frames * 1000.0 / rate);
            header(file);
        }
    }

    float[] waveform(int bars) {
        float[] wave = new float[bars];
        int n = (int)((frames - 1) / (rate / 20)) + 1;
        for (int i = 0; i < bars; i++) {
            int peak = 0;
            for (int j = i*n/bars; j < Math.max(i*n/bars + 1, (i+1)*n/bars); j++)
                peak = Math.max(peak, peaks[j]);
            wave[i] = (float)Math.sqrt(peak / 32768.0);
        }
        return wave;
    }

    int timeline(int ms) {
        int t = ms;
        for (Edit e : edits) if (!e.quiet) t -= Math.max(0, Math.min(ms, e.to) - e.from);
        return t;
    }

    String add(int start, int end, boolean quiet) {
        if (start < 0 || end > duration || end - start < 100) return "请至少选择 0.1 秒";
        for (Edit e : edits) if (start < e.to && end > e.from) return "与已有片段重叠，请先移除原标记";
        if (!quiet && timeline(duration) - (end - start) < 250) return "至少保留 0.25 秒音频";
        edits.add(new Edit(start, end, quiet));
        return "";
    }

    private long frame(int ms) {
        return ms == duration ? frames : Math.round(ms * rate / 1000.0);
    }
    long bytes() {
        long keep = frames;
        for (Edit e : edits) if (!e.quiet) keep -= frame(e.to) - frame(e.from);
        return keep * 2 * channels + 44;
    }

    void render(BooleanSupplier cancel) throws IOException {
        // The preview file does not exist yet on first use. Stat its directory.
        if (result.getParentFile().getUsableSpace() + result.length() < bytes() + 8388608L)
            throw new IOException("预览空间不足，请先清理手机存储");
        List<Edit> sorted = new ArrayList<>(edits);
        sorted.sort(Comparator.comparingInt(e -> e.from));
        try (RandomAccessFile in = new RandomAccessFile(source,"r");
             RandomAccessFile out = new RandomAccessFile(result,"rw")) {
            out.setLength(0);
            out.seek(44);
            long at = 0;
            for (Edit e : sorted) {
                copy(in, out, at, frame(e.from), false, cancel);
                if (e.quiet) copy(in, out, frame(e.from), frame(e.to), true, cancel);
                at = frame(e.to);
            }
            copy(in, out, at, frames, false, cancel);
            if (out.length() != bytes()) throw new IOException("剪辑长度校验失败");
            header(out);
        }
    }

    // Smooth cuts over 8 ms. Attenuated passages keep their timing.
    private void copy(RandomAccessFile in, RandomAccessFile out, long start, long end,
                      boolean quiet, BooleanSupplier cancel) throws IOException {
        if (end <= start) return;
        int stride = 2 * channels, fade = rate * 8 / 1000;
        ByteBuffer block = ByteBuffer.allocate(65536).order(ByteOrder.LITTLE_ENDIAN);
        in.seek(44 + start * stride);
        for (long at = start; at < end;) {
            check(cancel);
            int count = (int)Math.min(block.capacity() / stride, end - at);
            in.readFully(block.array(), 0, count * stride);
            if (quiet || at < start + fade || at + count > end - fade) {
                for (int i = 0; i < count; i++) {
                    long frame = at + i;
                    float gain = quiet ? .16f : 1f;
                    if (start > 0 && frame - start < fade) gain *= (frame - start) / (float)fade;
                    if (end < frames && end - 1 - frame < fade) gain *= (end - 1 - frame) / (float)fade;
                    if (gain == 1f) continue;
                    for (int j = 0; j < channels; j++) {
                        int pos = i * stride + j * 2;
                        block.putShort(pos, (short)Math.round(block.getShort(pos) * gain));
                    }
                }
            }
            out.write(block.array(), 0, count * stride);
            at += count;
        }
    }

    PlaybackService.Item export(Context context, String title, BooleanSupplier cancel) throws IOException {
        check(cancel);
        if (result.length() != bytes()) throw new IOException("请重新生成试听");
        if (result.getUsableSpace() < bytes() + 4194304L) throw new IOException("保存空间不足");
        String base = title.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").replaceFirst("(?i)\\.(wav|mp3|m4a|aac|flac|ogg|opus)$","").trim();
        if (base.codePointCount(0,base.length()) > 52) base = base.substring(0,base.offsetByCodePoints(0,52));
        String name = base + "（剪辑版）";
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name + ".wav");
        values.put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav");
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/musicdl/Clips/");
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("无法创建剪辑文件");
        try {
            try (InputStream in = new FileInputStream(result); OutputStream out = resolver.openOutputStream(uri,"w")) {
                if (out == null) throw new IOException("无法写入音乐文件夹");
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) != -1;) {
                    check(cancel);
                    out.write(buffer, 0, n);
                }
            }
            check(cancel);
            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri,values,null,null) != 1) throw new IOException("手机无法保存文件");
            return new PlaybackService.Item(uri.toString(), name, "本地剪辑");
        } catch (IOException | RuntimeException e) {
            try { resolver.delete(uri,null,null); } catch (RuntimeException ignored) {}
            throw e;
        }
    }
}
