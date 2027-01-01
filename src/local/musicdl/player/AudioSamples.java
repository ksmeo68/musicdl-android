package local.musicdl.player;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.SystemClock;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** Decode only the selected file into bounded mono 16 kHz windows. */
final class AudioSamples {
    interface Sink { void receive(short[] samples, int offsetMs) throws Exception; }
    private static final int RATE = 16000;
    private final short[] block;
    private int used, emitted, phase;
    private double sum;
    private int count;

    private AudioSamples(int seconds) { block = new short[seconds * RATE]; }

    static short[] fingerprint(Context app, String uri, int duration, BooleanSupplier cancel) throws Exception {
        short[][] result = {null};
        int start = Math.min(45000, Math.max(0, (duration - 10000) / 3));
        new AudioSamples(9).decode(app, uri, start, true, cancel, (data, offset) -> result[0] = data);
        if (result[0] == null || result[0].length < 3 * RATE) throw new IOException("采样时间太短");
        return result[0];
    }

    static void transcribe(Context app, String uri, BooleanSupplier cancel, Sink sink) throws Exception {
        new AudioSamples(9).decode(app, uri, 0, false, cancel, sink);
    }

    private void flush(Sink sink) throws Exception {
        sink.receive(Arrays.copyOf(block, used), (int)(emitted * 1000L / RATE));
        emitted += used;
        used = 0;
    }

    private boolean convert(ByteBuffer input, MediaFormat format, int discard, boolean single, Sink sink) throws Exception {
        int hz = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
        int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        int encoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
        boolean floating = encoding == AudioFormat.ENCODING_PCM_FLOAT;
        if ((!floating && encoding != AudioFormat.ENCODING_PCM_16BIT) || hz <= 0 || channels <= 0)
            throw new IOException("不支持此音频采样格式");
        input.order(ByteOrder.LITTLE_ENDIAN);
        int frame = channels * (floating ? 4 : 2);
        input.position(input.position() + Math.min(discard, input.remaining() / frame) * frame);
        while (input.remaining() >= frame) {
            double value = 0;
            for (int ch = 0; ch < channels; ch++)
                value += floating ? input.getFloat() * 32767.0 : input.getShort();
            sum += value / channels;
            count++;
            phase += RATE;
            if (phase < hz) continue;
            short sample = (short)Math.max(-32768, Math.min(32767, Math.round(sum / count)));
            count = 0;
            sum = 0;
            while (phase >= hz) {
                phase -= hz;
                block[used++] = sample;
                if (used == block.length) {
                    flush(sink);
                    if (single) return true;
                }
            }
        }
        return false;
    }

    private void decode(Context context, String uri, int startMs, boolean single,
                        BooleanSupplier cancel, Sink sink) throws Exception {
        decodePcm(context, uri, startMs, cancel,
            (buffer, format, time) -> convert(buffer, format, discard(format, time, startMs * 1000L), single, sink));
        if (used > 0) flush(sink);
    }

    interface PcmSink {
        boolean accept(ByteBuffer pcm, MediaFormat format, long timeUs) throws Exception;
    }

    static void decodePcm(Context context, String uri, int startMs, BooleanSupplier cancel, PcmSink sink)
            throws Exception {
        if (!uri.startsWith("content://")) throw new IOException("请先下载歌曲");
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(context, Uri.parse(uri), null);
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat candidate = extractor.getTrackFormat(i);
                String mime = candidate.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    extractor.selectTrack(i);
                    format = candidate;
                    break;
                }
            }
            if (format == null) throw new IOException("没有可读取的音轨");
            long start = startMs * 1000L;
            if (start > 0) extractor.seekTo(start, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            boolean raw = "audio/raw".equals(format.getString(MediaFormat.KEY_MIME));
            if (!raw) {
                codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
                codec.configure(format, null, null, 0);
                codec.start();
            }
            ByteBuffer pcm = raw ? ByteBuffer.allocateDirect(1024 * 1024) : null;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean done = false;
            long last = SystemClock.elapsedRealtime();
            while (true) {
                if (cancel.getAsBoolean()) throw new InterruptedIOException("已取消");
                if (raw) {
                    pcm.clear();
                    long time = extractor.getSampleTime();
                    int size = extractor.readSampleData(pcm, 0);
                    if (size < 0) break;
                    pcm.position(0).limit(size);
                    if (sink.accept(pcm, format, time)) return;
                    if (!extractor.advance()) break;
                    continue;
                }
                if (SystemClock.elapsedRealtime() - last > 15000) throw new IOException("音频解码超时");
                int index = done ? -1 : codec.dequeueInputBuffer(5000);
                if (index >= 0) {
                    ByteBuffer input = codec.getInputBuffer(index);
                    input.clear();
                    int size = extractor.readSampleData(input, 0);
                    if (size < 0) {
                        done = true;
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    } else {
                        codec.queueInputBuffer(index, 0, size, extractor.getSampleTime(), 0);
                        extractor.advance();
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 5000);
                if (out < 0) continue;
                try {
                    if (info.size > 0) {
                        ByteBuffer buffer = codec.getOutputBuffer(out);
                        MediaFormat decoded = codec.getOutputFormat(out);
                        if (sink.accept(buffer, decoded, info.presentationTimeUs)) return;
                    }
                } finally { codec.releaseOutputBuffer(out, false); }
                last = SystemClock.elapsedRealtime();
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        } finally {
            if (codec != null) codec.release();
            extractor.release();
        }
    }

    private static int discard(MediaFormat format, long time, long start) {
        return (int)(Math.max(0, start - time) * format.getInteger(MediaFormat.KEY_SAMPLE_RATE) / 1000000L);
    }
}
