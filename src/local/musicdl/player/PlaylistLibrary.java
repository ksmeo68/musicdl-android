package local.musicdl.player;

import android.content.Context;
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
        List<PlaybackService.Item> songs() { return new ArrayList<>(songs.values()); }
    }

    private static final String KEY = "playlists";
    private static PlaylistLibrary instance;
    private final SharedPreferences preferences;
    private final List<Playlist> playlists = new ArrayList<>();

    static PlaylistLibrary get(Context context) {
        if (instance == null) instance = new PlaylistLibrary(context.getSharedPreferences("music-playlists", Context.MODE_PRIVATE));
        return instance;
    }

    private PlaylistLibrary(SharedPreferences preferences) {
        this.preferences = preferences;
        try {
            JSONArray entries = new JSONArray(preferences.getString(KEY, "[]"));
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
                playlists.add(new Playlist(id, name, songs));
            }
        } catch (JSONException ignored) {}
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

    private void save() {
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
        preferences.edit().putString(KEY, entries.toString()).apply();
    }
}
