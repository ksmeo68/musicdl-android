package local.musicdl.player;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class SongDownloads {
    private static final Uri AUDIO = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    private static final String FOLDER = "Music/musicdl/";

    static PlaybackService.Item existing(Context context, MusicSources.Track track) {
        return existingKey(context, track.key(), track.title, track.byline());
    }

    static PlaybackService.Item existingKey(Context context, String key, String title, String subtitle) {
        String saved = context.getSharedPreferences("downloads", Context.MODE_PRIVATE).getString(key, "");
        if (saved.isEmpty()) return null;
        Uri uri = Uri.parse(saved);
        try (ParcelFileDescriptor handle = context.getContentResolver().openFileDescriptor(uri, "r")) {
            return handle == null ? null : new PlaybackService.Item(
                ContentUris.withAppendedId(AUDIO, ContentUris.parseId(uri)).toString(), title, subtitle);
        } catch (IOException | RuntimeException ignored) { return null; }
    }

    static synchronized PlaybackService.Item save(Context context, MusicSources.Track track, PreviewAudio audio) throws IOException {
        if (!audio.canSave()) throw new IOException("在线试听不能保存，请使用平台提供的完整下载。");
        PlaybackService.Item alreadySaved = existing(context, track);
        if (alreadySaved != null) return alreadySaved;
        ContentResolver resolver = context.getContentResolver();
        String title = track.title.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").trim();
        String filename = (title.isEmpty() ? "歌曲" : title.substring(0, Math.min(title.length(), 95))) + audio.media.extension;
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(MediaStore.MediaColumns.MIME_TYPE, audio.media.mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = resolver.insert(AUDIO, values);
        if (uri == null) throw new IOException("手机存储无法创建文件。");
        try {
            try (OutputStream output = resolver.openOutputStream(uri, "w");
                 InputStream input = new FileInputStream(audio.file)) {
                if (output == null) throw new IOException("手机存储无法写入文件。");
                byte[] bytes = new byte[128 * 1024];
                int count;
                while ((count = input.read(bytes)) != -1) output.write(bytes, 0, count);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(uri, ready, null, null) != 1) throw new IOException("手机存储无法保存文件。");
        } catch (IOException | RuntimeException error) {
            try { resolver.delete(uri, null, null); }
            catch (RuntimeException cleanup) { error.addSuppressed(cleanup); }
            throw error;
        }
        PlaybackService.Item item = libraryItem(track, uri);
        context.getSharedPreferences("downloads", Context.MODE_PRIVATE).edit().putString(track.key(), uri.toString()).apply();
        context.getSharedPreferences("download-labels", Context.MODE_PRIVATE).edit().putString(track.key(), track.label).apply();
        SharedPreferences volumes = context.getSharedPreferences("track-volume", Context.MODE_PRIVATE);
        if (volumes.contains(track.key())) volumes.edit().putInt(item.speedKey, volumes.getInt(track.key(), 100)).apply();
        SharedPreferences speeds = context.getSharedPreferences("track-speeds", Context.MODE_PRIVATE);
        if (speeds.contains(track.key())) speeds.edit().putFloat(item.speedKey, speeds.getFloat(track.key(), 1f)).apply();
        return item;
    }

    private static PlaybackService.Item libraryItem(MusicSources.Track track, Uri uri) {
        Uri audio = ContentUris.withAppendedId(AUDIO, ContentUris.parseId(uri));
        return new PlaybackService.Item(audio.toString(), track.title, track.byline());
    }
}
