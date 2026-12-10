package local.musicdl.player;

import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import java.io.File;
import java.io.IOException;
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

    static PreviewAudio load(MusicSources.Media media, File directory, BooleanSupplier cancelled) throws IOException {
        File file = File.createTempFile("musicdl-preview-", media.extension, directory);
        boolean retained = false;
        try {
            AudioTransfer.fetch(media, file, cancelled, () -> validate(file, media));
            retained = true;
            return new PreviewAudio(file, media);
        } finally { if (!retained) file.delete(); }
    }

    private static void validate(File file, MusicSources.Media media) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        long durationMillis = 0;
        boolean hasSamples = false;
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
                if (hasSamples) break;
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
    }
}

