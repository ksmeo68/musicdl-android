package local.musicdl.player;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class MusicSources {
    static final String UA = "Mozilla/5.0";
    enum Source {
        BILI("哔哩哔哩", "https://www.bilibili.com/"),
        KUGOU("酷狗音乐", "https://www.kugou.com/"),
        KUWO("酷我音乐", "https://www.kuwo.cn/"), DESKTOP("电脑来源", "");
        final String label;
        final String referer;
        Source(String label, String referer) { this.label = label; this.referer = referer; }
    }

    static final class Track {
        final Source source;
        final String id;
        final String title;
        final String artist;
        final int seconds;
        final String bridge, label, link;
        Track(Source source, String id, String title, String artist, int seconds) {
            this(source, id, title, artist, seconds, "", source.label, "");
        }
        Track(Source source, String id, String title, String artist, int seconds, String bridge, String label, String link) {
            this.source = source; this.id = id; this.title = title; this.artist = artist; this.seconds = seconds;
            this.bridge = bridge; this.label = label; this.link = link;
        }
        String byline() {
            return label + (artist.isEmpty() ? "" : " · " + (source == Source.BILI ? "UP 主 " : "") + artist)
                + (seconds > 0 ? " · " + clock(seconds) : "");
        }
        String page() {
            if (source == Source.DESKTOP) return link;
            if (source == Source.BILI) return source.referer + "video/" + id + "/";
            if (source == Source.KUWO) return source.referer + "play_detail/" + id;
            return "https://www.kugou.com/song/#hash=" + id;
        }
    }

    static final class Media {
        final List<String> urls;
        final Map<String, String> headers;
        final String mime;
        final String extension;
        final int seconds;
        Media(List<String> urls, Map<String, String> headers, String mime, String extension, int seconds) {
            this.urls = urls; this.headers = headers; this.mime = mime; this.extension = extension; this.seconds = seconds;
        }
    }

    static String clock(int seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    static List<Track> search(Source source, String query) throws Exception {
        JSONArray entries;
        switch (source) {
            case BILI:
                query = expandBiliLink(query);
                java.util.regex.Matcher reference = java.util.regex.Pattern.compile("(?i)(?:^|https://(?:www\\.|m\\.)?bilibili\\.com/video/)(BV[0-9a-z]{10})(?=$|[/?#\\s])").matcher(query);
                if (reference.find()) {
                    String video = "BV" + reference.group(1).substring(2);
                    JSONObject detail = biliDetail(video);
                    JSONObject owner = detail.optJSONObject("owner");
                    return Collections.singletonList(new Track(source, video, first(detail, "title"),
                        owner == null ? "" : first(owner,"name"), detail.optInt("duration")));
                }
                entries = object(biliWebSearch(query), "data").optJSONArray("result");
                break;
            case KUGOU:
                entries = kugouEntries(query);
                if ((entries == null || entries.length() == 0) && query.contains(" "))
                    entries = kugouEntries(query.split("\\s+", 2)[0]);
                break;
            default:
                entries = getJson("https://www.kuwo.cn/search/searchMusicBykeyWord"
                    + "?ft=music&rformat=json&encoding=utf8&mobi=1&pn=0&rn=20&all=" + encoded(query),
                    headers(source.referer)).optJSONArray("abslist");
        }
        List<Track> tracks = new ArrayList<>();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        if (entries == null) return tracks;
        for (int i = 0; i < Math.min(20, entries.length()); i++) {
            JSONObject item = entries.optJSONObject(i);
            if (item == null) continue;
            String id;
            String title;
            String artist;
            int duration;
            switch (source) {
                case BILI:
                    id = item.optString("bvid");
                    if (!id.matches("BV[A-Za-z0-9]+")) continue;
                    title = first(item, "title");
                    artist = first(item, "author");
                    duration = parseSeconds(item.optString("duration"));
                    break;
                case KUGOU:
                    id = first(item, "FileHash", "hash");
                    if (!id.matches("[a-fA-F0-9]{32}")) continue;
                    title = first(item, "SongName", "songname");
                    artist = first(item, "SingerName", "singername");
                    duration = parseSeconds(first(item, "Duration", "duration"));
                    break;
                default:
                    id = first(item, "MUSICRID", "musicrid").replaceFirst("^MUSIC_", "");
                    if (!id.matches("[0-9]+")) continue;
                    title = first(item, "SONGNAME", "songName");
                    artist = first(item, "ARTIST", "artist");
                    duration = parseSeconds(first(item, "DURATION", "duration"));
            }
            if (!title.isEmpty() && seen.add(id)) tracks.add(new Track(source, id, title, artist, duration));
        }
        String[] tokens = query.toLowerCase(Locale.ROOT).split("\\s+");
        tracks.sort((left, right) -> Integer.compare(score(right, tokens), score(left, tokens)));
        return tracks;
    }

    private static JSONArray kugouEntries(String keyword) throws Exception {
        return object(getJson("https://songsearch.kugou.com/song_search_v2"
                + "?format=json&keyword=" + encoded(keyword) + "&platform=WebFilter&page=1&pagesize=20",
                headers(Source.KUGOU.referer)), "data").optJSONArray("lists");
    }

    static Media resolve(Track track) throws Exception {
        if (track.source == Source.DESKTOP) return DesktopSources.resolve(track);
        Map<String, String> headers = headers(track.page());
        List<String> urls = new ArrayList<>();
        int seconds = track.seconds;
        String mime = "audio/mpeg";
        String extension = ".mp3";
        switch (track.source) {
            case BILI:
                JSONObject detail = biliDetail(track.id);
                JSONArray pages = detail.optJSONArray("pages");
                if (pages == null || pages.length() != 1)
                    throw new IOException("这条是多分集视频，请选一条单曲结果。");
                JSONObject part = pages.getJSONObject(0);
                long cid = part.optLong("cid");
                if (cid <= 0) throw new IOException("平台没有返回音轨。");
                seconds = part.optInt("duration", seconds);
                JSONObject player;
                try {
                    player = object(bili("https://api.bilibili.com/x/player/playurl?fnval=16&bvid="
                        + track.id + "&cid=" + cid, track.page()), "data");
                } catch (IOException first) {
                    try {
                        player = object(bili("https://api.bilibili.com/x/player/wbi/playurl?" + signedQuery(
                            parameters("bvid", track.id, "cid", Long.toString(cid), "fnval", "16")), track.page()), "data");
                    } catch (IOException alternate) {
                        JSONObject pagePlayer = biliPageData(track.page(), "window.__playinfo__=");
                        player = object(pagePlayer, "data");
                        if (player.length() == 0) throw alternate;
                    }
                }
                JSONObject dash = player.optJSONObject("dash");
                JSONArray audio = dash == null ? null : dash.optJSONArray("audio");
                if (audio != null) {
                    List<JSONObject> audioStreams = new ArrayList<>();
                    for (int index = 0; index < audio.length(); index++) {
                        JSONObject item = audio.optJSONObject(index);
                        if (item != null && item.optString("codecs", "mp4a").startsWith("mp4a")) audioStreams.add(item);
                    }
                    audioStreams.sort(Comparator.comparingInt(a -> -a.optInt("bandwidth")));
                    for (JSONObject stream : audioStreams) {
                        addUrl(urls, first(stream, "baseUrl", "base_url"));
                        addUrls(urls, stream.opt("backupUrl"));
                        addUrls(urls, stream.opt("backup_url"));
                    }
                }
                mime = "audio/mp4";
                extension = ".m4a";
                break;
            case KUGOU:
                String key = md5(track.id + "kgcloudv2");
                JSONObject result = getJson("https://trackercdn.kugou.com/i/v2/?cdnBackup=1&behavior=download"
                    + "&pid=1&cmd=21&appid=1001&hash=" + track.id + "&key=" + key, headers);
                for (String field : Arrays.asList("url", "backup_url", "backupUrl", "mp3Url", "backupMp3Url"))
                    addUrls(urls, result.opt(field));
                break;
            default:
                String answer = read("https://antiserver.kuwo.cn/anti.s?type=convert_url&rid="
                    + track.id + "&format=mp3&response=url", headers).trim();
                addUrl(urls, answer);
        }
        if (urls.isEmpty()) throw new IOException("这个来源没有提供可用音频，请试另一条结果。");
        return new Media(Collections.unmodifiableList(urls), headers, mime, extension, seconds);
    }

    static HttpURLConnection connect(String url, Map<String, String> headers) throws IOException {
        if (!url.startsWith("https://") && !DesktopSources.isLocalUrl(url)) throw new IOException("来源未提供安全的音频链接。");
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(8500);
        conn.setReadTimeout(16000);
        for (Map.Entry<String, String> header : headers.entrySet()) conn.setRequestProperty(header.getKey(), header.getValue());
        conn.setInstanceFollowRedirects(true);
        return conn;
    }

    private static final int[] WBI_ORDER = {
        46,47,18,2,53,8,23,32,15,50,10,31,58,3,45,35,27,43,5,49,33,9,42,19,29,28,14,39,12,38,41,13
    };
    private static final java.net.CookieManager BILI_COOKIES = new java.net.CookieManager();
    private static final Object BILI_LOCK = new Object();
    private static String cachedWbi = "";
    private static long cachedWbiTime;
    private static long lastBiliSessionAttempt;

    private static String expandBiliLink(String query) throws IOException {
        java.util.regex.Matcher shortLink = java.util.regex.Pattern
            .compile("https://b23\\.tv/[A-Za-z0-9]+").matcher(query);
        if (!shortLink.find()) return query;
        HttpURLConnection connection = connect(shortLink.group(), headers(Source.BILI.referer));
        try {
            int status = connection.getResponseCode();
            URL current = connection.getURL();
            if (status >= 200 && status < 300 && current.getProtocol().equals("https")
                && (current.getHost().equals("www.bilibili.com") || current.getHost().equals("m.bilibili.com"))) {
                return current.toString();
            }
            throw new IOException("这条 B 站短链接暂时无法打开，可以改用完整视频链接或 BV 号。");
        } finally { connection.disconnect(); }
    }

    private static JSONObject biliWebSearch(String query) throws Exception {
        Map<String,String> arguments = parameters("keyword",query,"search_type","video","page","1");
        JSONObject primary = null;
        try {
            primary = bili("https://api.bilibili.com/x/web-interface/wbi/search/type?" + signedQuery(arguments),
                Source.BILI.referer);
            JSONArray results = object(primary, "data").optJSONArray("result");
            if (results != null && results.length() > 0) return primary;
        } catch (IOException ignored) {
            // Some sessions are still served by the previous public search route.
        }
        try {
            return bili("https://api.bilibili.com/x/web-interface/search/type?keyword=" + encoded(query)
                + "&search_type=video&page=1", Source.BILI.referer);
        } catch (IOException alternate) {
            if (primary != null) return primary;
            throw new IOException("B 站搜索暂不可用。也可以粘贴 B 站视频链接或 BV 号再试。", alternate);
        }
    }

    private static JSONObject biliDetail(String video) throws Exception {
        ensureBiliSession();
        String page = Source.BILI.referer + "video/" + video + "/";
        try {
            return object(bili("https://api.bilibili.com/x/web-interface/view?bvid=" + video, page), "data");
        } catch (IOException initial) {
            // Read the public page as an alternative when the detail API is temporarily unavailable.
            JSONObject detail = biliPageData(page, "window.__INITIAL_STATE__=").optJSONObject("videoData");
            if (detail == null || detail.optJSONArray("pages") == null) throw initial;
            return detail;
        }
    }

    private static JSONObject biliPageData(String page, String marker) throws Exception {
        String html = read(page, biliHeaders(page, page));
        int start = html.indexOf(marker);
        if (start < 0) return new JSONObject();
        Object result = new org.json.JSONTokener(html.substring(start + marker.length())).nextValue();
        return result instanceof JSONObject ? (JSONObject)result : new JSONObject();
    }

    private static Map<String,String> parameters(String... pairs) {
        Map<String,String> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put(pairs[i], pairs[i + 1]);
        return values;
    }

    private static String signedQuery(Map<String,String> values) throws Exception {
        String key = wbiKey();
        Map<String,String> sorted = new java.util.TreeMap<>(values);
        sorted.put("wts", Long.toString(System.currentTimeMillis() / 1000));
        StringBuilder ordered = new StringBuilder();
        for (Map.Entry<String,String> entry : sorted.entrySet()) {
            if (ordered.length() > 0) ordered.append('&');
            ordered.append(wbiEncode(entry.getKey())).append('=').append(wbiEncode(entry.getValue().replaceAll("[!'()*]", "")));
        }
        return ordered + "&w_rid=" + md5(ordered + key);
    }

    private static String wbiEncode(String value) throws Exception {
        return encoded(value).replace("+", "%20").replace("%7E", "~");
    }

    private static String wbiKey() throws Exception {
        synchronized (BILI_LOCK) {
            if (!cachedWbi.isEmpty() && System.currentTimeMillis() - cachedWbiTime < 2700000) return cachedWbi;
            ensureBiliSession();
            String nav = "https://api.bilibili.com/x/web-interface/nav";
            JSONObject data = object(getJson(nav, biliHeaders(nav, Source.BILI.referer)), "data");
            JSONObject images = data.optJSONObject("wbi_img");
            if (images == null) throw new IOException("B 站没有返回当前搜索参数。");
            String keys = fileKey(images.optString("img_url")) + fileKey(images.optString("sub_url"));
            if (keys.length() != 64) throw new IOException("B 站搜索参数无效。");
            StringBuilder mixin = new StringBuilder(32);
            for (int i : WBI_ORDER) mixin.append(keys.charAt(i));
            cachedWbi = mixin.toString();
            cachedWbiTime = System.currentTimeMillis();
            return cachedWbi;
        }
    }

    private static void ensureBiliSession() {
        synchronized (BILI_LOCK) {
            long now = System.currentTimeMillis();
            if (now - lastBiliSessionAttempt < 600000) return;
            lastBiliSessionAttempt = now;
            try {
                HttpURLConnection home = connect(Source.BILI.referer, biliHeaders(Source.BILI.referer, Source.BILI.referer));
                home.setConnectTimeout(4500);
                home.setReadTimeout(5500);
                try {
                    home.getResponseCode();
                    BILI_COOKIES.put(java.net.URI.create(Source.BILI.referer), home.getHeaderFields());
                } finally { home.disconnect(); }
            } catch (IOException ignored) {
                // The public video endpoints can still work without session cookies.
            }
        }
    }

    private static String fileKey(String url) {
        return url.substring(url.lastIndexOf('/') + 1).replaceFirst("\\.[^.]*$", "");
    }

    private static Map<String,String> biliHeaders(String url, String referer) throws IOException {
        Map<String,String> output = headers(referer);
        output.put("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36");
        List<String> cookies = BILI_COOKIES.get(java.net.URI.create(url), Collections.emptyMap()).get("Cookie");
        if (cookies != null && !cookies.isEmpty()) output.put("Cookie", String.join("; ", cookies));
        return output;
    }

    private static JSONObject bili(String url, String referer) throws Exception {
        JSONObject json = getJson(url, biliHeaders(url, referer));
        if (json.optInt("code") != 0) throw new IOException("哔哩哔哩没有返回可用内容（" + json.optInt("code") + "）。");
        return json;
    }

    private static Map<String, String> headers(String referer) {
        Map<String, String> headers = new HashMap<>();
        headers.put("User-Agent", UA);
        headers.put("Referer", referer);
        return headers;
    }

    static String read(String url, Map<String, String> headers) throws IOException {
        HttpURLConnection conn = connect(url, headers);
        try {
            int status = conn.getResponseCode();
            if (status == 412 || status == 429) throw new IOException("平台暂时限制了请求，稍后再试。");
            if (status < 200 || status > 299) throw new IOException("平台请求失败（HTTP " + status + "）。");
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (out.size() + count > 5 * 1024 * 1024) throw new IOException("平台返回的数据太大。");
                    out.write(buffer, 0, count);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject getJson(String url, Map<String, String> headers) throws Exception {
        try { return new JSONObject(read(url, headers)); }
        catch (org.json.JSONException ex) { throw new IOException("平台没有返回正常的搜索或播放数据。", ex); }
    }

    private static JSONObject object(JSONObject parent, String key) {
        JSONObject item = parent.optJSONObject(key);
        return item == null ? new JSONObject() : item;
    }

    private static void addUrls(List<String> list, Object candidate) {
        if (candidate instanceof JSONArray) {
            JSONArray array = (JSONArray) candidate;
            for (int i = 0; i < array.length(); i++) addUrl(list, array.optString(i));
        } else if (candidate instanceof String) addUrl(list, (String) candidate);
    }

    private static void addUrl(List<String> list, String candidate) {
        if (candidate.startsWith("http://")) candidate = "https://" + candidate.substring(7);
        if (candidate.startsWith("https://") && !candidate.matches(".*\\s.*") && !list.contains(candidate)) list.add(candidate);
    }

    private static String first(JSONObject json, String... keys) {
        for (String key : keys) {
            String value = json.optString(key, "");
            if (!value.isEmpty() && !value.equals("null"))
                return value.replaceAll("<[^>]*>", "").replace("&amp;", "&").replace("&quot;", "\"")
                    .replace("&#39;", "'").replace("&nbsp;", " ").trim();
        }
        return "";
    }

    private static int parseSeconds(String value) {
        try {
            int length = 0;
            for (String part : value.split(":")) length = length * 60 + (int) Double.parseDouble(part);
            return length > 20000 ? length / 1000 : length;
        } catch (NumberFormatException ignored) { return 0; }
    }

    private static int score(Track track, String[] tokens) {
        String title = track.title.toLowerCase(Locale.ROOT);
        String artist = track.artist.toLowerCase(Locale.ROOT);
        int result = 0;
        for (String token : tokens) {
            if (title.contains(token)) result += 3;
            else if (artist.contains(token)) result++;
        }
        return result;
    }

    private static String encoded(String query) throws Exception {
        return URLEncoder.encode(query, StandardCharsets.UTF_8.name());
    }

    private static String md5(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }
}







