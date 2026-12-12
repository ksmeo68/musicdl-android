package local.musicdl.player;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.UUID;

// Read-only, one grant per randomly named share. Never serves music or other cache files.
public final class PlaylistProvider extends ContentProvider {
    static final String AUTHORITY = "local.musicdl.player.playlists";
    static final String MIME = "application/json";

    static Uri publish(Context context, SharedPlaylist list) throws Exception {
        byte[] data = list.encode();
        File folder = new File(context.getCacheDir(), "playlist-shares");
        if (!folder.mkdirs() && !folder.isDirectory()) throw new IOException("暂时无法生成分享文件。");
        File[] previous = folder.listFiles();
        if (previous != null) for (File file : previous)
            if (System.currentTimeMillis() - file.lastModified() > 86400000L) file.delete();
        String id = UUID.randomUUID().toString();
        try (FileOutputStream stream = new FileOutputStream(new File(folder, id))) { stream.write(data); }
        String display = list.name.replaceAll("[^\\p{L}\\p{N} _-]", "_");
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(id)
            .appendPath(display + ".musicdl.json").build();
    }

    private File file(Uri uri) {
        if (uri.getPathSegments().size() != 2 || !uri.getPathSegments().get(0).matches("[a-f0-9-]{36}"))
            throw new IllegalArgumentException("分享链接无效");
        return new File(new File(getContext().getCacheDir(), "playlist-shares"), uri.getPathSegments().get(0));
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return MIME; }
    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("只读");
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String sort) {
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(cols);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String col : cols) {
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row.add(uri.getLastPathSegment());
            else if (OpenableColumns.SIZE.equals(col)) row.add(file(uri).length());
            else row.add(null);
        }
        return cursor;
    }
    @Override public int delete(Uri u, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
}
