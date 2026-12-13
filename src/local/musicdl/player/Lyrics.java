package local.musicdl.player;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

final class Lyrics {
    static final class Line {
        final int time;
        final String text;
        Line(int time, String text) { this.time = time; this.text = text; }
    }
    final List<Line> lines = new ArrayList<>();
    boolean timed;
    private static final Pattern TIME = Pattern.compile("\\[(\\d{1,3}):([0-5]?\\d)(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("(?i)\\[offset:\\s*([+-]?\\d{1,7})\\s*\\]");
    private static final int MAX = 256 * 1024;
    private static long nextRequest;

    static Lyrics parse(String content) throws IOException {
        Lyrics result = new Lyrics();
        List<Line> plain = new ArrayList<>();
        Matcher shift = OFFSET.matcher(content);
        int offset = shift.find() ? Integer.parseInt(shift.group(1)) : 0;
        for (String raw : content.replace("\ufeff", "").split("\\r\\n?|\\n")) {
            if (raw.length() > 3000 || result.lines.size() + plain.size() > 1500 || raw.indexOf('\0') >= 0)
                throw new IOException("歌词内容过长或格式不正确");
            String text = TIME.matcher(raw).replaceAll("").trim();
            if (text.isEmpty() || text.matches("(?i)^\\[(ar|ti|by|al|offset|length|re|ve|au):.*\\]$")) continue;
            Matcher tag = TIME.matcher(raw);
            boolean found = false;
            while (tag.find()) {
                String fraction = tag.group(3) == null ? "" : tag.group(3);
                int ms = (Integer.parseInt(tag.group(1)) * 60 + Integer.parseInt(tag.group(2))) * 1000
                    + Integer.parseInt((fraction + "000").substring(0, 3));
                result.lines.add(new Line(Math.max(0, ms - offset), text));
                found = true;
            }
            if (!found) plain.add(new Line(-1, text));
        }
        result.timed = !result.lines.isEmpty();
        if (!result.timed) result.lines.addAll(plain);
        else {
            result.lines.sort(Comparator.comparingInt(line -> line.time));
            List<Line> merged = new ArrayList<>();
            for (Line line : result.lines) {
                int last = merged.size() - 1;
                if (last < 0 || merged.get(last).time != line.time) merged.add(line);
                else {
                    Line previous = merged.get(last);
                    if (!previous.text.equals(line.text) && previous.text.length() < 1500)
                        merged.set(last, new Line(line.time, previous.text + "\n" + line.text));
                }
            }
            result.lines.clear();
            result.lines.addAll(merged);
        }
        if (result.lines.isEmpty()) throw new IOException("未找到可显示的歌词");
        return result;
    }

    int at(int ms) {
        if (!timed) return -1;
        int lo = 0, hi = lines.size();
        while (lo < hi) {
            int m = (lo + hi) >>> 1;
            if (lines.get(m).time <= ms) lo = m + 1;
            else hi = m;
        }
        return lo - 1;
    }

    private static String read(InputStream in, int limit) throws IOException {
        if (in == null) throw new IOException("无法打开歌词文件");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) >= 0;) {
            if (out.size() + n > limit) throw new IOException("歌词文件太大");
            out.write(buffer, 0, n);
        }
        byte[] bytes = out.toByteArray();
        if (bytes.length > 1 && ((bytes[0] == -1 && bytes[1] == -2) || (bytes[0] == -2 && bytes[1] == -1)))
            return new String(bytes, StandardCharsets.UTF_16);
        String s = new String(bytes, StandardCharsets.UTF_8);
        return s.contains("\ufffd") ? new String(bytes, Charset.forName("GB18030")) : s;
    }

    private static File storage(Context context, PlaybackService.Item item, boolean local) {
        File root = local ? context.getFilesDir() : context.getCacheDir();
        String key = item.speedKey + "\n" + item.title;
        return new File(new File(root, "lyrics"), UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)) + ".lrc");
    }

    private static void write(File file, String text) throws IOException {
        AtomicFile target = new AtomicFile(file);
        FileOutputStream stream = target.startWrite();
        try {
            stream.write(text.getBytes(StandardCharsets.UTF_8));
            target.finishWrite(stream);
        } catch (IOException e) { target.failWrite(stream); throw e; }
    }

    static Lyrics importFile(Context context, PlaybackService.Item item, Uri file) throws IOException {
        try (InputStream input = context.getContentResolver().openInputStream(file)) {
            String text = read(input, MAX);
            Lyrics result = parse(text);
            if (text.getBytes(StandardCharsets.UTF_8).length > MAX) throw new IOException("歌词文件太大");
            write(storage(context, item, true), text);
            return result;
        }
    }

    private static File transcript(Context context, PlaybackService.Item item) {
        return new File(storage(context, item, true).getPath() + ".speech");
    }

    boolean draft;
    static Lyrics saveDraft(Context context, PlaybackService.Item item, String text) throws IOException {
        Lyrics result = parse(text);
        result.draft = true;
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX) throw new IOException("听写结果太长");
        write(transcript(context, item), text);
        return result;
    }

    static boolean discardDraft(Context context, PlaybackService.Item item) {
        return transcript(context, item).delete();
    }

    static boolean hasDraft(Context context, PlaybackService.Item item) {
        return transcript(context, item).isFile();
    }

    static Lyrics readDraft(Context context, PlaybackService.Item item) throws IOException {
        try (InputStream input = new AtomicFile(transcript(context, item)).openRead()) {
            Lyrics result = parse(read(input, MAX));
            result.draft = true;
            return result;
        }
    }

    static Lyrics load(Context context, PlaybackService.Item item, int seconds, boolean online) throws Exception {
        for (boolean local : new boolean[]{true, false}) {
            File file = storage(context, item, local);
            if (file.isFile()) try (InputStream in = new AtomicFile(file).openRead()) { return parse(read(in, MAX)); }
            catch (IOException ignored) {}
        }
        if (hasDraft(context, item)) try { return readDraft(context, item); } catch (IOException ignored) {}
        if (!online) return null;
        String title = item.title, artist = "";
        String[] fields = item.subtitle.split(" · ");
        if (fields.length > 1 && !fields[1].matches("P\\d+|\\d+:\\d+|电脑|试听片段|酷狗标注付费"))
            artist = fields[1].replaceFirst("^UP 主 ", "");
        else if (fields.length == 1) artist = fields[0];
        if (!item.uri.isEmpty()) try (MediaMetadataRetriever metadata = new MediaMetadataRetriever()) {
            metadata.setDataSource(context, Uri.parse(item.uri));
            String original = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            String singer = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (original != null && !original.trim().isEmpty()) title = original.trim();
            if (singer != null && !singer.trim().isEmpty()) artist = singer.trim();
        } catch (Exception ignored) {}
        if (artist.contains("/") || artist.contains("\\") || artist.startsWith("<") || artist.matches(".*:\\d\\d$")) artist = "";
        String[] names = title.split("\\s+-\\s+", 2);
        if (names.length == 2 && (artist.isEmpty() || normalize(artist).equals(normalize(names[0])))) {
            artist = names[0];
            title = names[1];
        }
        if (title.length() > 160 || title.contains("://") || title.contains("\\")) return null;
        return lookup(context, item, title, artist, seconds);
    }

    static Lyrics byAudio(Context context, PlaybackService.Item item, int seconds,
                          java.util.function.BooleanSupplier cancelled) throws Exception {
        short[] pcm = AudioSamples.fingerprint(context, item.uri, seconds * 1000, cancelled);
        SongRecognition.Match result = SongRecognition.recognize(pcm, cancelled);
        if (result == null || cancelled.getAsBoolean()) return null;
        return lookup(context, item, result.title, result.artist, seconds);
    }

    static synchronized Lyrics lookup(Context context, PlaybackService.Item item, String title, String artist, int seconds) throws Exception {
        String text = find(title, artist, seconds);
        if (text == null) return null;
        Lyrics result = parse(text);
        if (text.getBytes(StandardCharsets.UTF_8).length <= MAX) {
            try { write(storage(context, item, false), text); } catch (IOException ignored) {}
        }
        return result;
    }

    private static String normalize(String name) {
        return java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{Z}\\s]+", "");
    }

    private static synchronized String find(String title, String artist, int seconds) throws Exception {
        long wait = nextRequest - android.os.SystemClock.elapsedRealtime();
        if (wait > 600) throw new IOException("请稍后重试");
        if (wait > 0) Thread.sleep(wait);
        String query = "track_name=" + URLEncoder.encode(title, "UTF-8");
        if (!artist.isEmpty()) query += "&artist_name=" + URLEncoder.encode(artist, "UTF-8");
        HttpURLConnection http = (HttpURLConnection)new URL("https://lrclib.net/api/search?" + query).openConnection();
        http.setConnectTimeout(5500);
        http.setReadTimeout(8000);
        http.setRequestProperty("User-Agent", "musicdl-Android/1.9.0");
        http.setInstanceFollowRedirects(false);
        try {
            int code = http.getResponseCode();
            if (code == 429) {
                int delay = http.getHeaderFieldInt("Retry-After", 60);
                nextRequest = android.os.SystemClock.elapsedRealtime() + Math.max(1, delay) * 1000L;
            }
            if (code != 200) throw new IOException("歌词服务暂时不可用");
            JSONArray matches;
            try (InputStream input = http.getInputStream()) { matches = new JSONArray(read(input, 4 * 1024 * 1024)); }
            String best = null;
            int bestScore = Integer.MAX_VALUE;
            for (int i = 0; i < matches.length(); i++) {
                JSONObject row = matches.getJSONObject(i);
                if (!normalize(title).equals(normalize(row.optString("trackName")))) continue;
                if (!artist.isEmpty() && !normalize(artist).equals(normalize(row.optString("artistName")))) continue;
                int diff = seconds > 0 ? Math.abs(seconds - row.optInt("duration")) : 0;
                if (diff > (artist.isEmpty() ? 3 : 7) || (artist.isEmpty() && seconds <= 0)) continue;
                String text = row.isNull("syncedLyrics") ? "" : row.optString("syncedLyrics");
                int score = diff;
                if (text.trim().isEmpty() && !row.isNull("plainLyrics")) { text = row.optString("plainLyrics"); score += 10; }
                if (!text.trim().isEmpty() && score < bestScore) { best = text; bestScore = score; }
            }
            return best;
        } finally {
            nextRequest = Math.max(nextRequest, android.os.SystemClock.elapsedRealtime() + 300);
            http.disconnect();
        }
    }
}
