package local.musicdl.player;

import android.content.Context;
import android.content.SharedPreferences;

/** User-facing names only: the original title and URI still identify the source track. */
final class SongTitles {
    static final int MAX_LENGTH = 120;
    private static final java.util.regex.Pattern LIST_PREFIX =
        java.util.regex.Pattern.compile("^\\s*[0-9]{2,3}\\s+[-–—]\\s+(?=\\S)");
    private SongTitles() {}

    static String withoutPlaylistPrefix(String title) {
        return LIST_PREFIX.matcher(title).replaceFirst("");
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("track-display-titles", Context.MODE_PRIVATE);
    }

    static String display(Context context, PlaybackService.Item item) {
        if (item.uri.isEmpty()) return item.title;
        return prefs(context).getString(item.uri, item.title);
    }

    static void save(Context context, PlaybackService.Item item, String input) {
        if (item.uri.isEmpty()) return;
        String title = input.trim().replace('\r', ' ').replace('\n', ' ').trim();
        SharedPreferences.Editor editor = prefs(context).edit();
        if (title.isEmpty() || title.equals(item.title)) editor.remove(item.uri);
        else editor.putString(item.uri, title);
        editor.apply();
    }
}
