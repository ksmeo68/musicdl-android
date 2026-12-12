package local.musicdl.player;

import android.content.ContentResolver;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/** Two alternating snapshots: a failed write never overwrites the most recent valid copy. */
final class PlaylistBackup {
    private static final String[] NAMES = {"musicdl-playlists-a.json", "musicdl-playlists-b.json"};
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final String FORMAT = "musicdl-playlists";

    private static final class Slot {
        Uri uri;
        long generation = -1L;
        JSONArray playlists;
    }

    private final ContentResolver resolver;
    private final Uri tree;

    PlaylistBackup(ContentResolver resolver, Uri tree) {
        this.resolver = resolver;
        this.tree = tree;
    }

    JSONArray readLatest() throws Exception {
        Slot[] slots = findSlots();
        Slot latest = slots[0].generation >= slots[1].generation ? slots[0] : slots[1];
        if (latest.playlists == null && (slots[0].uri != null || slots[1].uri != null)) {
            throw new IOException("备份文件无效，未覆盖原文件");
        }
        return latest.playlists;
    }

    void write(JSONArray playlists) throws Exception {
        Slot[] slots = findSlots();
        long highest = Math.max(slots[0].generation, slots[1].generation);
        if (highest < 0 && (slots[0].uri != null || slots[1].uri != null)) {
            throw new IOException("现有备份无效，未覆盖原文件");
        }
        int target = slots[0].generation <= slots[1].generation ? 0 : 1;
        byte[] data = new JSONObject().put("format", FORMAT).put("schema", 1)
            .put("generation", highest + 1).put("playlists", playlists)
            .toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > MAX_BYTES) throw new IOException("歌单备份超过 8 MB");
        Uri uri = slots[target].uri;
        if (uri == null) {
            Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            uri = DocumentsContract.createDocument(resolver, folder, "application/json", NAMES[target]);
        }
        if (uri == null) throw new IOException("无法创建备份文件");
        try (OutputStream stream = resolver.openOutputStream(uri, "wt")) {
            if (stream == null) throw new IOException("无法写入备份文件");
            stream.write(data);
        }
        Slot verified = readSlot(uri);
        if (verified.generation != highest + 1 || verified.playlists == null) {
            throw new IOException("备份写入未通过校验");
        }
    }

    private Slot[] findSlots() throws Exception {
        Slot[] slots = {new Slot(), new Slot()};
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        String[] projection = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME};
        try (android.database.Cursor rows = resolver.query(children, projection, null, null, null)) {
            if (rows == null) throw new IOException("无法读取备份文件夹");
            while (rows.moveToNext()) {
                for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(rows.getString(1))) {
                    if (slots[i].uri != null) throw new IOException("文件夹存在同名备份，请另选文件夹");
                    Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0));
                    slots[i] = readSlot(uri);
                }
            }
        }
        return slots;
    }

    private Slot readSlot(Uri uri) throws IOException {
        Slot slot = new Slot();
        slot.uri = uri;
        try (InputStream stream = resolver.openInputStream(uri)) {
            if (stream == null) throw new IOException("无法读取备份文件");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int size; (size = stream.read(buffer)) != -1;) {
                if (bytes.size() + size > MAX_BYTES) return slot;
                bytes.write(buffer, 0, size);
            }
            JSONObject snapshot = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            if (FORMAT.equals(snapshot.optString("format")) && snapshot.optInt("schema") == 1
                    && snapshot.optLong("generation", -1L) >= 0) {
                JSONArray entries = snapshot.optJSONArray("playlists");
                if (entries != null) {
                    slot.playlists = entries;
                    slot.generation = snapshot.optLong("generation");
                }
            }
        } catch (org.json.JSONException badSnapshot) {
            // A truncated slot can be ignored if the other slot is valid.
        }
        return slot;
    }
}
