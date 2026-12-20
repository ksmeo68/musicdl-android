package local.musicdl.player;

import android.content.Context;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

/** On-device search terms only. Never retain pasted URLs or their query parameters. */
final class SearchHistory {
    private static final int LIMIT = 30;
    private static final String STORE = "search-history";

    static List<String> read(Context context) {
        List<String> terms = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(context.getSharedPreferences(STORE, 0).getString("terms", "[]"));
            for (int i = 0; i < saved.length() && i < LIMIT; i++) {
                String term = saved.getString(i);
                if (!term.isEmpty()) terms.add(term);
            }
        } catch (JSONException ignored) {}
        return terms;
    }

    static void remember(Context context, String text) {
        String term = text.trim();
        if (term.isEmpty() || term.length() > 330 || term.contains("://")
                || term.matches("(?is).*(?:www\\.|b23\\.tv/|bilibili\\.com/|[?&]\\w+=).*")) return;
        List<String> terms = read(context);
        terms.removeIf(t -> t.equalsIgnoreCase(term));
        terms.add(0, term);
        if (terms.size() > LIMIT) terms.remove(LIMIT);
        save(context, terms);
    }

    static void save(Context context, List<String> terms) {
        context.getSharedPreferences(STORE, 0).edit()
            .putString("terms", new JSONArray(terms).toString()).apply();
    }
}
