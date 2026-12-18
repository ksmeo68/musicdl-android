package local.musicdl.player;

import android.content.Context;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Main-thread state. Only display data and local playlist ids go to disk. */
final class DownloadHistory {
    private static final int LIMIT = 30;
    private static final String PREFS = "recent-song-downloads";
    private static final List<Entry> recent = new ArrayList<>();
    private static boolean loaded;
    static final class Entry {
        final String title, source, status, reason;
        final Set<String> destinations = new LinkedHashSet<>();
        final long time;
        // Expiring links and the repair job are available only for an in-process retry.
        MusicSources.Track retry;
        PlaylistDownloadService.Job repair;
        int index;

        Entry(SongDownloadService.Task task, String status, String reason) {
            title = task.track.title;
            source = task.track.label;
            this.status = status;
            this.reason = reason;
            destinations.addAll(task.destinations);
            time = System.currentTimeMillis();
            if (canRetry()) {
                retry = task.track;
                repair = task.repair;
                index = task.index;
            }
        }
        boolean canRetry() { return status.equals("失败") || status.equals("已中断") || status.equals("已取消"); }

        Entry(JSONObject o) throws org.json.JSONException {
            title = o.getString("title");
            source = o.optString("source");
            status = o.getString("status");
            reason = o.optString("reason");
            time = o.getLong("time");
            JSONArray a = o.getJSONArray("destinations");
            for (int j = 0; j < a.length(); j++) destinations.add(a.getString(j));
        }
        JSONObject json() throws org.json.JSONException {
            return new JSONObject().put("title", title).put("source", source).put("status", status)
                .put("reason", reason).put("time", time).put("destinations", new JSONArray(destinations));
        }
    }

    static List<Entry> get(Context context) {
        if (!loaded) {
            loaded = true;
            try {
                JSONArray list = new JSONArray(context.getSharedPreferences(PREFS, 0).getString("items", "[]"));
                for (int i = 0; i < list.length() && i < LIMIT; i++) recent.add(new Entry(list.getJSONObject(i)));
            } catch (org.json.JSONException ignored) {}
        }
        return recent;
    }

    static void add(Context context, SongDownloadService.Task task, String status, String reason) {
        get(context);
        recent.removeIf(entry -> entry.retry != null && entry.retry.key().equals(task.track.key()));
        recent.add(0, new Entry(task, status, reason));
        if (recent.size() > LIMIT) recent.remove(recent.size()-1);
    }

    static void save(Context context) {
        get(context);
        JSONArray data = new JSONArray();
        try {
            // If this process disappears, show unfinished singles with a way to search again.
            for (SongDownloadService.Task task : SongDownloadService.queue()) {
                if (data.length() >= LIMIT) break;
                data.put(new Entry(task, task.cancel ? "已取消" : "已中断", "").json());
            }
            for (Entry item : recent) {
                if (data.length() >= LIMIT) break;
                data.put(item.json());
            }
            context.getSharedPreferences(PREFS, 0).edit().putString("items", data.toString()).apply();
        } catch (org.json.JSONException ignored) {}
    }

    static void clear(Context context) {
        get(context).clear();
        save(context);
    }
}
