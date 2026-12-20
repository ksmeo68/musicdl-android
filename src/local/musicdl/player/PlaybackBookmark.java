package local.musicdl.player;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Saves only device-local playback so widgets can start without a running activity. */
final class PlaybackBookmark {
    final List<PlaybackService.Item> items;
    final int index, position, duration;

    final String playlistId;

    PlaybackBookmark(List<PlaybackService.Item> items, int index, int position, int duration, String playlistId) {
        this.playlistId = playlistId;
        this.items = items;
        this.index = index;
        this.position = Math.max(0, position);
        this.duration = Math.max(0, duration);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("widget-playback", Context.MODE_PRIVATE);
    }

    static PlaybackBookmark read(Context context) {
        SharedPreferences p = prefs(context);
        try {
            JSONArray saved = new JSONArray(p.getString("items", "[]"));
            List<PlaybackService.Item> items = new ArrayList<>();
            for (int i = 0; i < saved.length(); i++) {
                JSONObject item = saved.getJSONObject(i);
                String uri = item.getString("uri");
                if (!"content".equals(Uri.parse(uri).getScheme())) throw new JSONException("not a content URI");
                items.add(new PlaybackService.Item(uri, item.getString("title"), item.optString("subtitle"),
                    item.optString("speed", "local:" + uri)));
            }
            int index = p.getInt("index", -1);
            if (index >= 0 && index < items.size())
                return new PlaybackBookmark(items, index, p.getInt("position", 0), p.getInt("duration", 0), p.getString("playlist", ""));
        } catch (JSONException | RuntimeException ignored) {}
        return new PlaybackBookmark(Collections.emptyList(), -1, 0, 0, "");
    }

    static void clear(Context context) { prefs(context).edit().clear().apply(); }

    static void save(Context context, List<PlaybackService.Item> items, int index, int position, int duration, String playlistId) {
        if (index < 0 || index >= items.size()) return;
        try {
            JSONArray saved = new JSONArray();
            for (PlaybackService.Item item : items) {
                if (!"content".equals(Uri.parse(item.uri).getScheme())) return;
                saved.put(new JSONObject().put("uri", item.uri).put("title", item.title)
                    .put("subtitle", item.subtitle).put("speed", item.speedKey));
            }
            prefs(context).edit().putString("items", saved.toString()).putInt("index", index).putString("playlist", playlistId)
                .putInt("position", position).putInt("duration", duration).apply();
        } catch (JSONException ignored) {}
    }

    static void updatePosition(Context context, int position, int duration) {
        prefs(context).edit().putInt("position", position).putInt("duration", duration).apply();
    }

    PlaybackWidget.Snapshot snapshot() {
        return new PlaybackWidget.Snapshot(index < 0 ? "" : items.get(index).title, "", position, duration, false);
    }
}
