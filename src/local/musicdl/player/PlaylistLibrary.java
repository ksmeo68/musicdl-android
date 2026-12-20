package local.musicdl.player;

import android.content.Context;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class PlaylistLibrary {
    static final class Playlist {
        final String id;
        private String name;
        private final Map<String, PlaybackService.Item> songs = new LinkedHashMap<>();

        Playlist(String id, String name, Collection<PlaybackService.Item> songs) {
            this.id = id;
            this.name = name;
            for (PlaybackService.Item song : songs) this.songs.putIfAbsent(song.uri, song);
        }

        String name() { return name; }
        int size() { return songs.size(); }
        boolean hasSong(String uri) { return songs.containsKey(uri); }
        int numberOf(String uri) {
            int position = 0;
            for (String key : songs.keySet()) {
                position++;
                if (key.equals(uri)) return position;
            }
            return 0;
        }
        List<PlaybackService.Item> songs() { return new ArrayList<>(songs.values()); }
    }

    private static final String KEY = "playlists";
    private static final String BACKUP_TREE = "backup-tree";
    private final ContentResolver resolver;
    private final ExecutorService backups = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Uri backupTree;
    private volatile String backupError;
    private volatile int backupConnection;
    private boolean linkingBackup;
    private static PlaylistLibrary instance;
    private final SharedPreferences preferences;
    private final List<Playlist> playlists = new ArrayList<>();

    static PlaylistLibrary get(Context context) {
        if (instance == null) instance = new PlaylistLibrary(context);
        return instance;
    }

    private PlaylistLibrary(Context context) {
        preferences = context.getSharedPreferences("music-playlists", Context.MODE_PRIVATE);
        resolver = context.getApplicationContext().getContentResolver();
        String tree = preferences.getString(BACKUP_TREE, "");
        backupTree = tree.isEmpty() ? null : Uri.parse(tree);
        try {
            playlists.addAll(decode(new JSONArray(preferences.getString(KEY, "[]"))));
        } catch (JSONException ignored) {}
    }

    private static List<Playlist> decode(JSONArray entries) {
        List<Playlist> decoded = new ArrayList<>();
            for (int i = 0; i < entries.length(); i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                String id = entry.optString("id");
                String name = entry.optString("name");
                if (id.isEmpty() || name.isEmpty()) continue;
                List<PlaybackService.Item> songs = new ArrayList<>();
                JSONArray stored = entry.optJSONArray("songs");
                if (stored != null) for (int j = 0; j < stored.length(); j++) {
                    JSONObject item = stored.optJSONObject(j);
                    if (item == null || item.optString("uri").isEmpty() || item.optString("title").isEmpty()) continue;
                    songs.add(new PlaybackService.Item(item.optString("uri"), item.optString("title"), item.optString("subtitle")));
                }
                decoded.add(new Playlist(id, name, songs));
            }
        return decoded;
    }

    boolean backupEnabled() { return backupTree != null; }

    String backupStatus() {
        if (linkingBackup) return "正在读取备份…";
        if (backupError != null) return "备份未完成：" + backupError;
        return backupEnabled() ? "自动备份已启用。" : "尚未开启自动备份。";
    }

    interface BackupResult { void done(boolean restored, String error); }

    void connectBackup(Uri tree, int flags, BackupResult result) {
        if (linkingBackup) { result.done(false, "正在连接，请稍候"); return; }
        final int mode = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if ((flags & mode) != mode) { result.done(false, "文件夹需要读写权限"); return; }
        try { resolver.takePersistableUriPermission(tree, mode); }
        catch (RuntimeException error) { result.done(false, "无法保留文件夹权限"); return; }
        linkingBackup = true;
        int request = ++backupConnection;
        backups.execute(() -> {
            try {
                JSONArray existing = new PlaylistBackup(resolver, tree).readLatest();
                main.post(() -> {
                    if (request != backupConnection) return;
                    if (existing != null) {
                        for (Playlist imported : decode(existing)) {
                            // Imported playlists can reference shared MediaStore audio only.
                            imported.songs.entrySet().removeIf(e -> {
                                Uri uri = Uri.parse(e.getKey());
                                return !"content".equals(uri.getScheme()) || !"media".equals(uri.getAuthority());
                            });
                            Playlist current = find(imported.id);
                            if (current != null) imported.songs.forEach(current.songs::putIfAbsent);
                            else {
                                String original = imported.name;
                                for (int n = 2; nameInUse(imported.name, null); n++) imported.name = original + "（" + n + "）";
                                playlists.add(imported);
                            }
                        }
                    }
                    JSONArray snapshot = snapshot();
                    preferences.edit().putString(KEY, snapshot.toString()).apply();
                    backups.execute(() -> {
                        try {
                            if (request != backupConnection) return;
                            new PlaylistBackup(resolver, tree).write(snapshot);
                            main.post(() -> {
                                if (request != backupConnection) return;
                                backupTree = tree;
                                backupError = null;
                                linkingBackup = false;
                                preferences.edit().putString(BACKUP_TREE, tree.toString()).apply();
                                if (!snapshot.toString().equals(snapshot().toString())) save();
                                result.done(existing != null, null);
                            });
                        } catch (Exception error) { main.post(() -> failBackupLink(request, result, error)); }
                    });
                });
            } catch (Exception error) { main.post(() -> failBackupLink(request, result, error)); }
        });
    }

    private void failBackupLink(int request, BackupResult result, Exception error) {
        if (request != backupConnection) return;
        linkingBackup = false;
        result.done(false, backupMessage(error));
    }

    void disconnectBackup() {
        ++backupConnection;
        backupTree = null;
        backupError = null;
        linkingBackup = false;
        preferences.edit().remove(BACKUP_TREE).apply();
    }

    private static String backupMessage(Exception error) {
        return error instanceof java.io.IOException && error.getMessage() != null
            ? error.getMessage() : "无法访问备份文件夹，请重新选择";
    }

    List<Playlist> all() { return Collections.unmodifiableList(playlists); }

    Playlist find(String id) {
        for (Playlist playlist : playlists) if (playlist.id.equals(id)) return playlist;
        return null;
    }

    boolean nameInUse(String name, Playlist current) {
        for (Playlist playlist : playlists) {
            if (playlist != current && playlist.name.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    Playlist create(String name, Collection<PlaybackService.Item> songs) {
        Playlist playlist = new Playlist(UUID.randomUUID().toString(), name, songs);
        playlists.add(playlist);
        save();
        return playlist;
    }

    void rename(Playlist playlist, String name) {
        playlist.name = name;
        save();
    }

    void delete(Playlist playlist) {
        if (playlists.remove(playlist)) save();
    }

    int addSongs(Playlist playlist, Collection<PlaybackService.Item> songs) {
        int before = playlist.size();
        for (PlaybackService.Item song : songs) playlist.songs.putIfAbsent(song.uri, song);
        int added = playlist.size() - before;
        if (added > 0) save();
        return added;
    }

    int addDownloadedSong(Collection<String> ids, PlaybackService.Item song) {
        int destinations = 0;
        boolean changed = false;
        for (Playlist playlist : playlists) {
            if (!ids.contains(playlist.id)) continue;
            destinations++;
            if (playlist.songs.putIfAbsent(song.uri, song) == null) changed = true;
        }
        if (changed) save();
        return destinations;
    }

    void removeSong(Playlist playlist, String uri) {
        if (playlist.songs.remove(uri) != null) save();
    }

    // Retrying an earlier failure should fill its position without disturbing unrelated tracks.
    void insertShared(Playlist playlist, PlaybackService.Item song, String before) {
        if (playlist.hasSong(song.uri)) return;
        if (before == null || !playlist.hasSong(before)) {
            playlist.songs.put(song.uri, song);
        } else {
            Map<String, PlaybackService.Item> ordered = new LinkedHashMap<>();
            for (PlaybackService.Item entry : playlist.songs.values()) {
                if (entry.uri.equals(before)) ordered.put(song.uri, song);
                ordered.put(entry.uri, entry);
            }
            playlist.songs.clear();
            playlist.songs.putAll(ordered);
        }
        save();
    }

    void removeDeletedSongs(Collection<String> uris) {
        boolean changed = false;
        for (Playlist playlist : playlists) if (playlist.songs.keySet().removeAll(uris)) changed = true;
        if (changed) save();
    }

    void swapSongs(Playlist playlist, String first, String second) {
        List<String> order = new ArrayList<>(playlist.songs.keySet());
        int left = order.indexOf(first);
        int right = order.indexOf(second);
        if (left >= 0 && right >= 0 && left != right) {
            Collections.swap(order, left, right);
            Map<String, PlaybackService.Item> reordered = new LinkedHashMap<>();
            for (String uri : order) reordered.put(uri, playlist.songs.get(uri));
            playlist.songs.clear();
            playlist.songs.putAll(reordered);
            save();
        }
    }

    private JSONArray snapshot() {
        JSONArray entries = new JSONArray();
        for (Playlist playlist : playlists) {
            try {
                JSONArray songs = new JSONArray();
                for (PlaybackService.Item item : playlist.songs.values()) {
                    songs.put(new JSONObject().put("uri", item.uri).put("title", item.title).put("subtitle", item.subtitle));
                }
                entries.put(new JSONObject().put("id", playlist.id).put("name", playlist.name).put("songs", songs));
            } catch (JSONException error) { throw new IllegalStateException("无法保存歌单。", error); }
        }
        return entries;
    }

    private void save() {
        JSONArray entries = snapshot();
        preferences.edit().putString(KEY, entries.toString()).apply();
        Uri tree = backupTree;
        if (tree == null || linkingBackup) return;
        int request = backupConnection;
        backups.execute(() -> {
            if (request != backupConnection) return;
            try {
                new PlaylistBackup(resolver, tree).write(entries);
                backupError = null;
            } catch (Exception error) {
                backupError = backupMessage(error);
            }
        });
    }
}
