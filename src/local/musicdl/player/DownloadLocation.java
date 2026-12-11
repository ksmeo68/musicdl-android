package local.musicdl.player;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

final class DownloadLocation {
    private static final String OPTIONS = "download-location";
    private static final Uri AUDIO = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
    static final DownloadLocation MUSIC = new DownloadLocation("music", "Music/musicdl/", AUDIO, null);
    static final DownloadLocation DOWNLOADS = new DownloadLocation("downloads", Environment.DIRECTORY_DOWNLOADS + "/",
        MediaStore.Downloads.EXTERNAL_CONTENT_URI, null);

    private final String id;
    final String name;
    private final Uri collection;
    final Uri folder;

    private DownloadLocation(String id, String name, Uri collection, Uri folder) {
        this.id = id;
        this.name = name;
        this.collection = collection;
        this.folder = folder;
    }

    static boolean chosen(Context context) {
        return context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE).contains("id");
    }

    static DownloadLocation current(Context context) {
        SharedPreferences options = context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE);
        String saved = options.getString("id", MUSIC.id);
        if (DOWNLOADS.id.equals(saved)) return DOWNLOADS;
        Uri tree = Uri.parse(saved);
        if (DocumentsContract.isTreeUri(tree))
            return new DownloadLocation(saved, options.getString("name", "自选文件夹"), null, tree);
        return MUSIC;
    }

    static DownloadLocation custom(ContentResolver resolver, Uri tree) {
        Uri directory = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        return new DownloadLocation(tree.toString(), displayName(resolver, directory, "自选文件夹"), null, tree);
    }

    void remember(Context context) {
        context.getSharedPreferences(OPTIONS, Context.MODE_PRIVATE).edit().putString("id", id).putString("name", name).apply();
    }

    private String downloadKey(MusicSources.Track track) {
        return this == MUSIC ? track.key() : id + "\n" + track.key();
    }

    boolean alreadySaved(Context context, MusicSources.Track track) {
        String known = context.getSharedPreferences("downloads", Context.MODE_PRIVATE).getString(downloadKey(track), "");
        if (known.isEmpty()) return false;
        try (ParcelFileDescriptor handle = context.getContentResolver().openFileDescriptor(Uri.parse(known), "r")) {
            return handle != null;
        } catch (IOException | SecurityException ignored) { return false; }
    }

    String save(Context context, MusicSources.Track track, PreviewAudio audio) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        String title = track.title.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").trim();
        String filename = (title.isEmpty() ? "歌曲" : title.substring(0, Math.min(title.length(), 95))) + audio.media.extension;
        Uri uri = null;
        try {
            uri = create(resolver, filename, audio.media.mime);
            if (uri == null) throw new IOException("手机存储无法创建文件。");
            try (OutputStream output = resolver.openOutputStream(uri, "w");
                 InputStream input = new FileInputStream(audio.file)) {
                if (output == null) throw new IOException("手机存储无法写入文件。");
                byte[] bytes = new byte[128 * 1024];
                int count;
                while ((count = input.read(bytes)) != -1) output.write(bytes, 0, count);
            }
            if (folder == null) {
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(uri, ready, null, null) != 1) throw new IOException("手机存储无法保存文件。");
            }
        } catch (IOException | RuntimeException error) {
            if (uri != null) {
                try {
                    if (folder == null) resolver.delete(uri, null, null);
                    else DocumentsContract.deleteDocument(resolver, uri);
                } catch (IOException | RuntimeException cleanup) { error.addSuppressed(cleanup); }
            }
            if (folder != null) throw new IOException("无法写入选中的文件夹，请重新选择下载位置。", error);
            throw error;
        }
        context.getSharedPreferences("downloads", Context.MODE_PRIVATE).edit().putString(downloadKey(track), uri.toString()).apply();
        rememberSpeed(context, track, uri);
        return displayName(resolver, uri, filename);
    }

    private Uri create(ContentResolver resolver, String filename, String mime) throws IOException {
        if (folder != null) {
            Uri directory = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder));
            return DocumentsContract.createDocument(resolver, directory, mime, filename);
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, name);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        return resolver.insert(collection, values);
    }

    private void rememberSpeed(Context context, MusicSources.Track track, Uri uri) {
        SharedPreferences speeds = context.getSharedPreferences("track-speeds", Context.MODE_PRIVATE);
        if (!speeds.contains(track.key())) return;
        try {
            Uri mediaUri = folder == null ? uri : MediaStore.getMediaUri(context, uri);
            if (mediaUri != null) {
                Uri local = ContentUris.withAppendedId(AUDIO, ContentUris.parseId(mediaUri));
                speeds.edit().putFloat("local:" + local, speeds.getFloat(track.key(), 1f)).apply();
            }
        } catch (RuntimeException ignored) {
            // A documents provider may store files outside the local media library.
        }
    }

    private static String displayName(ContentResolver resolver, Uri uri, String fallback) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) return cursor.getString(0);
        } catch (RuntimeException ignored) {}
        return fallback;
    }
}
