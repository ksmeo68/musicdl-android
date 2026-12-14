package local.musicdl.player;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

// A portable list of recordings. Never serialize media URLs, headers, local URIs or bridge tokens.
final class SharedPlaylist {
    static final int LIMIT = 1024 * 1024;
    static final int MAX_TRACKS = 1000;
    final String name;
    final List<Song> songs = new ArrayList<>();

    SharedPlaylist(String name) { this.name = clean(name, 80); }

    static final class Song {
        final String title, artist, key, label;
        final int seconds;
        Song(String title, String artist, String key, String label, int seconds) {
            this.key = validKey(key) ? key : "";
            this.title = this.key.isEmpty() ? trackTitle(clean(title, 350)) : clean(title, 350);
            this.artist = "<unknown>".equalsIgnoreCase(artist) ? "" : clean(artist, 180);
            this.label = clean(label, 80);
            this.seconds = seconds > 0 && seconds <= 86400 ? seconds : 0;
        }

        // Apply to incoming v1 files too. Keep numeric titles and version markers.
        static String trackTitle(String text) {
            String name = text.replaceFirst("(?i)\\.(mp3|m4a|flac|aac|wav|ogg|opus|wma|mp4)$", "").trim();
            String stripped = name.replaceFirst("^\\d{1,3}(?:\\s*[-._、]\\s+|、\\s*|\\s+[-_]\\s*)(?=\\S)", "");
            return stripped.isEmpty() ? text : stripped;
        }

        String query() {
            if (artist.isEmpty() || normalize(title).contains(normalize(artist))) return title;
            return title + " " + artist;
        }

        String description() {
            return title + (artist.isEmpty() ? "" : " · " + artist)
                + (label.isEmpty() ? "" : " · " + label)
                + (seconds == 0 ? "" : " · " + MusicSources.clock(seconds));
        }

        MusicSources.Track direct() {
            if (key.isEmpty() || key.startsWith("PHONE:") || key.startsWith("DESKTOP:")) return null;
            String[] pieces = key.split(":");
            MusicSources.Source source = MusicSources.Source.valueOf(pieces[0]);
            int part = pieces.length == 3 ? Integer.parseInt(pieces[2].substring(1)) : 1;
            return new MusicSources.Track(source, pieces[1], title, artist, seconds, "", source.label, "", part, 0);
        }

        boolean matches(MusicSources.Track t) {
            if (!key.isEmpty() && key.equals(t.key())) return true;
            if (seconds > 0 && t.seconds > 0 && Math.abs(seconds - t.seconds) > 4) return false;
            String a = normalize(artist), b = normalize(t.artist);
            String wanted = normalize(title), found = normalize(key.isEmpty() ? trackTitle(t.title) : t.title);
            if (wanted.isEmpty() || found.isEmpty()) return false;
            if (!a.isEmpty() && !a.equals(b)) return false;
            return wanted.equals(found) || (!b.isEmpty() && (wanted.equals(b + found) || wanted.equals(found + b)
                || found.equals(b + wanted) || found.equals(wanted + b)));
        }

        private static String normalize(String text) {
            return java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{Z}\\s]+", "")
                .replaceFirst("(dj|remix|现场|live)版$", "$1");
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("title", title).put("artist", artist).put("key", key)
                .put("label", label).put("seconds", seconds);
        }
    }

    static boolean validKey(String key) {
        return key != null && key.matches("BILI:BV[A-Za-z0-9]{10}(?::p[1-9][0-9]{0,7})?|KUWO:[0-9]{1,20}|KUGOU:[0-9a-fA-F]{32}|(?:PHONE|DESKTOP):[0-9a-f]{24}");
    }

    static String clean(String text, int max) {
        String s = text.replaceAll("[\\p{Cntrl}\\p{Cf}]", " ").trim();
        return s.substring(0, Math.min(s.length(), max));
    }

    static SharedPlaylist export(Context context, String name, List<PlaybackService.Item> items) throws Exception {
        SharedPlaylist list = new SharedPlaylist(name);
        Map<Long, String> keys = new HashMap<>();
        for (Map.Entry<String, ?> entry : context.getSharedPreferences("downloads", 0).getAll().entrySet()) {
            if (!validKey(entry.getKey()) || !(entry.getValue() instanceof String)) continue;
            try { keys.put(ContentUris.parseId(Uri.parse((String) entry.getValue())), entry.getKey()); }
            catch (RuntimeException ignored) {}
        }
        List<DesktopSources.Option> options;
        try (InputStream in = context.getAssets().open("sources.json")) { options = DesktopSources.options(in); }
        for (PlaybackService.Item item : items) {
            String key = "", title = item.title, artist = "", label = "";
            int seconds = 0;
            Uri uri = Uri.parse(item.uri);
            if ("media".equals(uri.getAuthority())) {
                try { key = keys.getOrDefault(ContentUris.parseId(uri), ""); } catch (RuntimeException ignored) {}
                String[] columns = {MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.TITLE};
                try (Cursor row = context.getContentResolver().query(uri, columns, null, null, null)) {
                    if (row != null && row.moveToFirst()) {
                        artist = row.getString(0);
                        seconds = (int) (row.getLong(1) / 1000);
                        if (key.isEmpty() && row.getString(2) != null && !row.getString(2).trim().isEmpty())
                            title = row.getString(2);
                    }
                } catch (RuntimeException ignored) {}
            }
            if (artist == null || artist.equals("<unknown>") || artist.contains("/") || artist.contains("\\")) artist = "";
            String[] parts = item.subtitle.split(" · ");
            if (parts.length > 0) {
                for (MusicSources.Source source : MusicSources.Source.values())
                    if (source.label.equals(parts[0])) label = parts[0];
                for (DesktopSources.Option source : options) if (source.label.equals(parts[0])) label = parts[0];
            }
            if (!label.isEmpty() && parts.length > 1 && !parts[1].matches("P\\d+|\\d+:\\d+|电脑|酷狗标注付费"))
                artist = parts[1].replaceFirst("^UP 主 ", "");
            if (label.isEmpty() && !key.isEmpty()) {
                label = context.getSharedPreferences("download-labels", 0).getString(key, "");
                if (label.isEmpty() && !key.startsWith("PHONE:") && !key.startsWith("DESKTOP:"))
                    label = MusicSources.Source.valueOf(key.split(":")[0]).label;
            }
            list.songs.add(new Song(title, artist, key, label, seconds));
        }
        return list;
    }

    byte[] encode() throws Exception {
        JSONArray rows = new JSONArray();
        for (Song song : songs) rows.put(song.json());
        byte[] data = new JSONObject().put("format", "musicdl-share").put("version", 1)
            .put("name", name).put("songs", rows).toString().getBytes(StandardCharsets.UTF_8);
        if (data.length > LIMIT || songs.size() > MAX_TRACKS) throw new IOException("歌单太大，请分成几个歌单分享。");
        return data;
    }

    static SharedPlaylist read(InputStream in) throws Exception {
        if (in == null) throw new IOException("无法读取歌单。");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) != -1;) {
            if (out.size() + n > LIMIT) throw new IOException("分享文件超过 1 MB。");
            out.write(buffer, 0, n);
        }
        try (android.util.JsonReader json = new android.util.JsonReader(new java.io.StringReader(out.toString("UTF-8")))) {
            String format = "", name = "";
            int version = 0;
            List<Song> parsed = new ArrayList<>();
            java.util.Set<String> fields = new java.util.HashSet<>();
            json.beginObject();
            while (json.hasNext()) {
                String field = json.nextName();
                if (!fields.add(field)) throw invalid();
                switch (field) {
                    case "format": format = json.nextString(); break;
                    case "version": version = json.nextInt(); break;
                    case "name": name = clean(json.nextString(), 80); break;
                    case "songs":
                        json.beginArray();
                        while (json.hasNext()) {
                            if (parsed.size() >= MAX_TRACKS) throw invalid();
                            parsed.add(readSong(json));
                        }
                        json.endArray();
                        break;
                    default: throw invalid();
                }
            }
            json.endObject();
            if (json.peek() != android.util.JsonToken.END_DOCUMENT || !format.equals("musicdl-share")
                    || version != 1 || name.isEmpty() || parsed.isEmpty()) throw invalid();
            SharedPlaylist result = new SharedPlaylist(name);
            result.songs.addAll(parsed);
            return result;
        }
    }

    private static Song readSong(android.util.JsonReader json) throws IOException {
        String title = "", artist = "", key = "", label = "";
        int seconds = 0;
        java.util.Set<String> fields = new java.util.HashSet<>();
        json.beginObject();
        while (json.hasNext()) {
            String field = json.nextName();
            if (!fields.add(field)) throw invalid();
            switch (field) {
                case "title": title = json.nextString(); break;
                case "artist": artist = json.nextString(); break;
                case "key": key = json.nextString(); break;
                case "label": label = json.nextString(); break;
                case "seconds": seconds = json.nextInt(); break;
                default: throw invalid();
            }
        }
        json.endObject();
        if (!key.isEmpty() && !validKey(key)) throw invalid();
        Song song = new Song(title, artist, key, label, seconds);
        if (song.title.isEmpty() || song.title.contains("://") || song.artist.contains("://")) throw invalid();
        return song;
    }

    private static IOException invalid() { return new IOException("请选择 musicdl 分享的歌单文件。"); }
}
