package local.musicdl.player;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Device-local listening history and hearts, separate from editable playlists. */
final class ListeningLibrary {
    private static ListeningLibrary instance;
    private final SharedPreferences prefs;
    private final LinkedHashMap<String, PlaybackService.Item> favorites = new LinkedHashMap<>();
    private final LinkedHashMap<String, PlaybackService.Item> recent = new LinkedHashMap<>();
    static ListeningLibrary get(Context context) {
        if (instance == null) instance = new ListeningLibrary(context.getApplicationContext());
        return instance;
    }
    private ListeningLibrary(Context context) {
        prefs = context.getSharedPreferences("listening", Context.MODE_PRIVATE);
        read("likes", favorites);
        read("recent", recent);
    }
    private void read(String key, LinkedHashMap<String, PlaybackService.Item> items) {
        try {
            JSONArray saved = new JSONArray(prefs.getString(key, "[]"));
            for (int i = 0; i < saved.length(); i++) {
                JSONObject row = saved.getJSONObject(i);
                String uri = row.getString("uri");
                if (uri.startsWith("content://media/"))
                    items.put(uri, new PlaybackService.Item(uri, row.getString("title"), row.optString("subtitle")));
            }
        } catch (JSONException ignored) {}
    }
    private void save(String key, LinkedHashMap<String, PlaybackService.Item> items) {
        JSONArray records = new JSONArray();
        try {
            for (PlaybackService.Item item : items.values())
                records.put(new JSONObject().put("uri", item.uri).put("title", item.title).put("subtitle", item.subtitle));
            prefs.edit().putString(key, records.toString()).apply();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }
    boolean liked(PlaybackService.Item song) { return song != null && favorites.containsKey(song.uri); }
    boolean toggle(PlaybackService.Item song) {
        if (song == null || !song.uri.startsWith("content://media/")) return false;
        if (favorites.remove(song.uri) == null) favorites.put(song.uri, song);
        save("likes", favorites);
        return liked(song);
    }
    void remember(PlaybackService.Item song) {
        if (song == null || !song.uri.startsWith("content://media/")) return;
        recent.remove(song.uri);
        recent.put(song.uri, song);
        if (recent.size() > 100) recent.remove(recent.keySet().iterator().next());
        save("recent", recent);
    }
    List<PlaybackService.Item> songs(boolean likes) {
        List<PlaybackService.Item> songs = new ArrayList<>((likes ? favorites : recent).values());
        java.util.Collections.reverse(songs);
        return songs;
    }
    void clearHistory() { recent.clear(); save("recent", recent); }
    void remove(Set<String> uris) {
        if (favorites.keySet().removeAll(uris)) save("likes", favorites);
        if (recent.keySet().removeAll(uris)) save("recent", recent);
    }
}
