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
    int skipped, repaired;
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
        return key != null && key.matches("(?:SODA|DOUYIN):[1-9][0-9]{14,19}|BILI:BV[A-Za-z0-9]{10}(?::p[1-9][0-9]{0,7})?|KUWO:[0-9]{1,20}|KUGOU:[0-9a-fA-F]{32}|(?:PHONE|DESKTOP):[0-9a-f]{24}");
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

    static final class InvalidPlaylist extends IOException {
        InvalidPlaylist(String reason) { super(reason); }
    }

    static SharedPlaylist read(InputStream in) throws IOException {
        if (in == null) throw new InvalidPlaylist("文件为空或没有读取权限。");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) != -1;) {
            if (out.size() + n > LIMIT) throw new InvalidPlaylist("分享文件超过 1 MB，请分成几个歌单。");
            out.write(buffer, 0, n);
        }
        byte[] bytes = out.toByteArray();
        java.nio.charset.Charset charset = StandardCharsets.UTF_8;
        int start = 0;
        if (bytes.length >= 2 && bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xfe) {
            charset = StandardCharsets.UTF_16LE;
            start = 2;
        } else if (bytes.length >= 2 && bytes[0] == (byte) 0xfe && bytes[1] == (byte) 0xff) {
            charset = StandardCharsets.UTF_16BE;
            start = 2;
        } else if (bytes.length >= 3 && bytes[0] == (byte) 0xef && bytes[1] == (byte) 0xbb
                && bytes[2] == (byte) 0xbf) {
            start = 3;
        }
        String raw;
        try {
            raw = charset.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes, start, bytes.length - start)).toString();
        } catch (java.nio.charset.CharacterCodingException error) {
            throw new InvalidPlaylist("文件编码无法识别，请重新导出分享歌单。");
        }
        return readText(raw);
    }

    static SharedPlaylist readText(String raw) throws IOException {
        if (raw.length() > LIMIT) throw new InvalidPlaylist("分享内容超过 1 MB。");
        String content = raw.trim();
        if (content.startsWith("\ufeff")) content = content.substring(1).trim();
        if (content.isEmpty()) throw new InvalidPlaylist("文件没有内容，请重新保存或分享。");
        if (!content.startsWith("{")) throw new InvalidPlaylist("这不是 musicdl 分享歌单。请选择「分享歌单」导出的文件，而不是音频或备份。");
        try (android.util.JsonReader json = new android.util.JsonReader(new java.io.StringReader(withoutTrailingCommas(content)))) {
            String format = "", name = "";
            int version = 0, seen = 0, skipped = 0, repaired = 0;
            List<Song> parsed = new ArrayList<>();
            java.util.Set<String> fields = new java.util.HashSet<>();
            json.beginObject();
            while (json.hasNext()) {
                String field = json.nextName();
                switch (field) {
                    case "format":
                    case "version":
                    case "name":
                    case "songs":
                        if (!fields.add(field)) throw new InvalidPlaylist("歌单含重复字段，请重新导出。");
                        break;
                    default: skipValue(json, 0); continue;
                }
                switch (field) {
                    case "format": format = scalar(json).trim(); break;
                    case "version": version = number(scalar(json)); break;
                    case "name": name = clean(scalar(json), 80); break;
                    case "songs":
                        if (json.peek() != android.util.JsonToken.BEGIN_ARRAY)
                            throw new InvalidPlaylist("文件里没有可读取的歌曲列表。");
                        json.beginArray();
                        while (json.hasNext()) {
                            if (++seen > MAX_TRACKS)
                                throw new InvalidPlaylist("一次最多导入 1000 首，请分成几个歌单。");
                            String[] values = readFields(json);
                            if (values == null) { skipped++; continue; }
                            String key = values[2].trim(), artist = values[1];
                            if (!key.isEmpty() && !validKey(key)) { key = ""; repaired++; }
                            if (artist.contains("://")) artist = "";
                            Song song = new Song(values[0], artist, key, values[3], number(values[4]));
                            if (song.title.isEmpty() || song.title.contains("://")) skipped++;
                            else parsed.add(song);
                        }
                        json.endArray();
                        break;
                }
            }
            json.endObject();
            if (json.peek() != android.util.JsonToken.END_DOCUMENT)
                throw new InvalidPlaylist("文件末尾还有多余内容，请重新保存原文件。");
            if (!"musicdl-share".equals(format))
                throw new InvalidPlaylist("这不是 musicdl 分享歌单。请从「分享歌单」重新导出。");
            if (version != 1) throw new InvalidPlaylist("不支持这个歌单版本，请用同版或新版 musicdl 打开。");
            if (parsed.isEmpty()) throw new InvalidPlaylist("文件里没有可导入的歌曲。");
            SharedPlaylist result = new SharedPlaylist(name.isEmpty() ? "导入歌单" : name);
            result.songs.addAll(parsed);
            result.skipped = skipped;
            result.repaired = repaired;
            return result;
        } catch (InvalidPlaylist error) {
            throw error;
        } catch (IOException | IllegalStateException error) {
            throw new InvalidPlaylist("歌单内容不完整或格式损坏，请让对方重新导出并发送原文件。");
        }
    }

    private static String withoutTrailingCommas(String input) {
        StringBuilder out = new StringBuilder(input.length());
        boolean quoted = false, escaped = false;
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (!quoted && ch == ',') {
                int j = i + 1;
                while (j < input.length() && " \t\r\n".indexOf(input.charAt(j)) >= 0) j++;
                if (j < input.length() && (input.charAt(j) == ']' || input.charAt(j) == '}')) continue;
            }
            out.append(ch);
            if (quoted && escaped) { escaped = false; continue; }
            if (quoted && ch == '\\') escaped = true;
            else if (ch == '"') quoted = !quoted;
        }
        return out.toString();
    }

    private static String scalar(android.util.JsonReader json) throws IOException {
        android.util.JsonToken type = json.peek();
        if (type == android.util.JsonToken.STRING || type == android.util.JsonToken.NUMBER) return json.nextString();
        skipValue(json, 0);
        return "";
    }

    private static void skipValue(android.util.JsonReader json, int depth) throws IOException {
        if (depth >= 24) throw new InvalidPlaylist("文件里的数据层级太深，无法安全读取。");
        switch (json.peek()) {
            case BEGIN_ARRAY:
                json.beginArray();
                while (json.hasNext()) skipValue(json, depth + 1);
                json.endArray();
                break;
            case BEGIN_OBJECT:
                json.beginObject();
                while (json.hasNext()) { json.nextName(); skipValue(json, depth + 1); }
                json.endObject();
                break;
            default: json.skipValue();
        }
    }

    private static int number(String value) {
        try { return Integer.parseInt(value.trim()); }
        catch (NumberFormatException error) { return 0; }
    }

    private static String[] readFields(android.util.JsonReader json) throws IOException {
        if (json.peek() != android.util.JsonToken.BEGIN_OBJECT) { skipValue(json, 0); return null; }
        String[] row = {"", "", "", "", ""};
        int seen = 0;
        boolean ambiguous = false;
        json.beginObject();
        while (json.hasNext()) {
            int index;
            switch (json.nextName()) {
                case "title": index = 0; break;
                case "artist": index = 1; break;
                case "key": index = 2; break;
                case "label": index = 3; break;
                case "seconds": index = 4; break;
                default: skipValue(json, 0); continue;
            }
            String value = scalar(json);
            if ((seen & (1 << index)) == 0) row[index] = value;
            else if ((index == 0 || index == 1 || index == 2) && !row[index].equals(value)) ambiguous = true;
            seen |= 1 << index;
        }
        json.endObject();
        return ambiguous ? null : row;
    }
}
