package local.musicdl.player;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.util.Log;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.util.function.BooleanSupplier;

final class PreviewAudio {
    final File file;
    final MusicSources.Media media;
    private int references = 1;

    private PreviewAudio(File file, MusicSources.Media media) {
        this.file = file;
        this.media = media;
    }

    synchronized void retain() {
        if (references == 0) throw new IllegalStateException("Audio cache was released");
        references++;
    }

    synchronized void release() {
        if (--references == 0) file.delete();
    }

    static PreviewAudio load(MusicSources.Track track, File directory, BooleanSupplier cancelled, String desktopToken) throws Exception {
        return load(track, directory, cancelled, desktopToken, true, new TransferProgress());
    }

    static PreviewAudio loadFull(MusicSources.Track track, File directory, BooleanSupplier cancelled,
                                 String desktopToken, TransferProgress progress) throws Exception {
        progress.stage("正在准备下载…");
        return load(track, directory, cancelled, desktopToken, false, progress);
    }

    private static PreviewAudio load(MusicSources.Track track, File directory, BooleanSupplier cancelled, String desktopToken,
                                     boolean allowPreview, TransferProgress progress) throws Exception {
        if (track.source == MusicSources.Source.KUGOU) {
            IOException direct;
            try {
                return load(MusicSources.resolve(track), directory, cancelled, false, progress);
            } catch (IOException error) {
                direct = error;
            }
            checkCancelled(cancelled);
            if (DesktopSources.available(desktopToken)) {
                try {
                    return load(DesktopSources.resolveKugou(track, desktopToken), directory, cancelled, false, progress);
                } catch (IOException desktop) {
                    direct.addSuppressed(desktop);
                }
            }
            checkCancelled(cancelled);
            if (allowPreview) {
                try {
                    return load(MusicSources.kugouPreview(track), directory, cancelled, false, progress);
                } catch (IOException preview) {
                    direct.addSuppressed(preview);
                }
            }
            if (!track.kugouPaid) throw direct;
            throw new IOException("酷狗手机直连没有完整音频。连接电脑后可用上游 musicdl 再试。", direct);
        }
        if (track.source != MusicSources.Source.BILI)
            return load(MusicSources.resolve(track), directory, cancelled, false, progress);

        MusicSources.Track part = MusicSources.biliPart(track);
        IOException directFailure;
        try {
            return load(MusicSources.resolve(part), directory, cancelled, false, progress);
        } catch (IOException error) {
            directFailure = error;
        }
        checkCancelled(cancelled);
        Log.i("MusicdlAudio", "Bilibili audio-only transfer failed; trying web video audio.");
        IOException webFailure;
        try {
            return load(MusicSources.resolveBiliVideo(part, false), directory, cancelled, true, progress);
        } catch (IOException error) {
            webFailure = error;
        }
        checkCancelled(cancelled);
        try {
            return load(MusicSources.resolveBiliVideo(part, true), directory, cancelled, true, progress);
        } catch (IOException error) {
            checkCancelled(cancelled);
            IOException failure = new IOException("B 站音频和网页播放线路都失败了。可点「来源」检查原视频。", error);
            failure.addSuppressed(directFailure);
            failure.addSuppressed(webFailure);
            throw failure;
        }
    }

    private static PreviewAudio load(MusicSources.Media media, File directory, BooleanSupplier cancelled,
                                     boolean extractAudio, TransferProgress progress)
            throws IOException {
        checkCancelled(cancelled);
        if (media.hls) return loadHls(media, directory, cancelled, progress);
        File file = File.createTempFile("musicdl-preview-", media.extension, directory);
        File incoming = file;
        boolean retained = false;
        try {
            if (extractAudio) incoming = File.createTempFile("musicdl-stream-", ".mp4", directory);
            File transfer = incoming;
            AudioTransfer.fetch(media, transfer, cancelled, progress, () -> {
                if (extractAudio) copyAacTrack(transfer, file, cancelled);
                validate(file, media);
            });
            retained = true;
            return new PreviewAudio(file, media);
        } finally {
            if (incoming != file) incoming.delete();
            if (!retained) file.delete();
        }
    }

    private static PreviewAudio loadHls(MusicSources.Media media, File directory, BooleanSupplier cancelled,
                                        TransferProgress progress) throws IOException {
        File stream = File.createTempFile("musicdl-stream-", ".hls", directory);
        File audio = null;
        File kept = null;
        try {
            PhoneSources.fetchHls(media, stream, cancelled, progress);
            progress.stage("正在校验…");
            checkCancelled(cancelled);
            byte[] signature = new byte[8];
            try (DataInputStream input = new DataInputStream(new FileInputStream(stream))) { input.readFully(signature); }
            String prefix = new String(signature, java.nio.charset.StandardCharsets.US_ASCII);
            String mime = validate(stream, media);
            String extension = null;
            if (prefix.startsWith("fLaC") && mime.equals("audio/flac")) extension = ".flac";
            else if (prefix.startsWith("OggS")) { extension = ".ogg"; mime = "audio/ogg"; }
            else if (mime.equals("audio/mpeg") && (prefix.startsWith("ID3") || (signature[0] & 0xff) == 0xff))
                extension = ".mp3";
            else if (mime.equals("audio/flac") && prefix.endsWith("ftyp")) { extension = ".m4a"; mime = "audio/mp4"; }
            if (extension != null) {
                kept = stream;
                return new PreviewAudio(stream, new MusicSources.Media(media.urls, media.headers, mime, extension, media.seconds));
            }
            boolean mp3 = mime.equals("audio/mpeg");
            MusicSources.Media output = mp3
                ? new MusicSources.Media(media.urls, media.headers, "audio/mpeg", ".mp3", media.seconds) : media;
            audio = File.createTempFile("musicdl-preview-", output.extension, directory);
            if (mp3) copyMp3Track(stream, audio, cancelled);
            else copyAacTrack(stream, audio, cancelled);
            validate(audio, output);
            kept = audio;
            return new PreviewAudio(audio, output);
        } finally {
            if (kept != stream) stream.delete();
            if (audio != null && kept != audio) audio.delete();
        }
    }

    private static void copyMp3Track(File stream, File audio, BooleanSupplier cancelled) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(stream.getAbsolutePath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                if (!"audio/mpeg".equals(extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME))) continue;
                extractor.selectTrack(i);
                ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
                try (FileOutputStream out = new FileOutputStream(audio)) {
                    while (extractor.getSampleTime() >= 0) {
                        checkCancelled(cancelled);
                        long size = extractor.getSampleSize();
                        if (size <= 0 || size > buffer.capacity()
                                || (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                            throw new IOException("来源提供了无法保存的 MP3 音轨。");
                        buffer.clear();
                        int written = extractor.readSampleData(buffer, 0);
                        if (written != size) throw new IOException("MP3 音频没有传输完整。");
                        out.write(buffer.array(), 0, written);
                        if (!extractor.advance()) break;
                    }
                }
                return;
            }
            throw new IOException("来源没有可保存的 MP3 音轨。");
        } catch (RuntimeException error) {
            throw new IOException("无法读取来源的 MP3 音轨。", error);
        } finally { extractor.release(); }
    }

    private static void copyAacTrack(File video, File audio, BooleanSupplier cancelled) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(video.getAbsolutePath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                if (!"audio/mp4a-latm".equals(format.getString(MediaFormat.KEY_MIME))) continue;
                extractor.selectTrack(i);
                if (extractor.getSampleTime() >= 0) {
                    writeAacSamples(extractor, format, audio, cancelled);
                    return;
                }
                extractor.unselectTrack(i);
            }
            throw new IOException("来源没有可保存的 AAC 音轨。");
        } catch (RuntimeException error) {
            throw new IOException("无法读取来源的 AAC 音轨。", error);
        } finally { extractor.release(); }
    }

    private static void writeAacSamples(MediaExtractor extractor, MediaFormat format, File audio, BooleanSupplier cancelled)
            throws IOException {
        MediaMuxer muxer = new MediaMuxer(audio.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        try {
            int track = muxer.addTrack(format);
            muxer.start();
            ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            do {
                checkCancelled(cancelled);
                long size = extractor.getSampleSize();
                if (size <= 0 || size > buffer.capacity()) throw new IOException("B 站音轨包含无法读取的音频帧。");
                buffer.clear();
                int written = extractor.readSampleData(buffer, 0);
                if (written != size) throw new IOException("B 站音轨传输不完整。");
                int flags = extractor.getSampleFlags();
                if ((flags & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                    throw new IOException("这条音轨受保护，无法保存。");
                info.set(0, written, extractor.getSampleTime(), flags & MediaExtractor.SAMPLE_FLAG_SYNC);
                muxer.writeSampleData(track, buffer, info);
            } while (extractor.advance());
            muxer.stop();
        } finally { muxer.release(); }
    }

    private static void checkCancelled(BooleanSupplier cancelled) throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("已取消试听。");
    }

    private static String validate(File file, MusicSources.Media media) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        long durationMillis = 0;
        boolean hasSamples = false;
        String detectedMime = "";
        try {
            extractor.setDataSource(file.getAbsolutePath());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (mime == null || !mime.startsWith("audio/")) continue;
                extractor.selectTrack(i);
                hasSamples = extractor.getSampleTrackIndex() == i && extractor.getSampleTime() >= 0;
                if (format.containsKey(MediaFormat.KEY_DURATION))
                    durationMillis = format.getLong(MediaFormat.KEY_DURATION) / 1000;
                if (hasSamples) { detectedMime = mime; break; }
                extractor.unselectTrack(i);
            }
        } catch (RuntimeException error) {
            throw new IOException("手机无法读取这条音轨。", error);
        } finally { extractor.release(); }
        if (!hasSamples) throw new IOException("来源没有返回可播放的音轨。");
        if (durationMillis <= 0) {
            try (MediaMetadataRetriever metadata = new MediaMetadataRetriever()) {
                metadata.setDataSource(file.getAbsolutePath());
                durationMillis = Long.parseLong(metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            } catch (Exception ignored) {}
        }
        if (durationMillis > 0 && media.seconds > 0 && durationMillis + 4000 < media.seconds * 850L)
            throw new IOException("音频长度对不上，可能是试听片段或传输中断。");
        return detectedMime;
    }
}

