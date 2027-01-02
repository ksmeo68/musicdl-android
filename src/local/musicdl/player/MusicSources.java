package local.musicdl.player;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class MusicSources {
    static final String UA = "Mozilla/5.0";
    private static final String BILI_UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36";
    private static final String KUGOU_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";
    private static final Pattern BILI_VIDEO = Pattern.compile(
        "(?i)(?:^|https://(?:www\\.|m\\.)?bilibili\\.com/video/)(BV[0-9a-z]{10})(?=$|[/?#\\s])");
    private static final Pattern BILI_SHORT_LINK = Pattern.compile("https://b23\\.tv/[A-Za-z0-9]+");
    private static final Pattern BILI_PART = Pattern.compile("[?&]p=([1-9][0-9]{0,7})(?=&|#|$)");
    enum Source {
        BILI("哔哩哔哩", "https://www.bilibili.com/"),
        DOUYIN("抖音", "https://www.douyin.com/"), VIDEO("本机视频", ""),
        SODA("汽水音乐", "https://music.douyin.com/"),
        KUGOU("酷狗音乐", "https://www.kugou.com/"),
        KUWO("酷我音乐", "https://www.kuwo.cn/"), DESKTOP("电脑来源", ""), PHONE("手机来源", "");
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
        final int part;
        final long cid;
        final boolean kugouPaid;
        final String bridge, label, link;
        final Media phoneMedia;
        final String phoneError;
        Track(Source source, String id, String title, String artist, int seconds) {
            this(source, id, title, artist, seconds, "", source.label, "");
        }
        Track(Source source, String id, String title, String artist, int seconds, boolean kugouPaid) {
            this(source, id, title, artist, seconds, "", source.label, "", 1, 0, kugouPaid);
        }
        Track(Source source, String id, String title, String artist, int seconds, String bridge, String label, String link) {
            this(source, id, title, artist, seconds, bridge, label, link, 1, 0);
        }
        Track(Source source, String id, String title, String artist, int seconds, String bridge, String label, String link,
              int part, long cid) {
            this(source, id, title, artist, seconds, bridge, label, link, part, cid, false);
        }
        private Track(Source source, String id, String title, String artist, int seconds, String bridge, String label, String link,
                      int part, long cid, boolean kugouPaid) {
            this(source, id, title, artist, seconds, bridge, label, link, part, cid, kugouPaid, null, "");
        }
        Track(String id, String title, String artist, int seconds, String label, String link, Media phoneMedia, String phoneError) {
            this(Source.PHONE, id, title, artist, seconds, "", label, link, 1, 0, false, phoneMedia, phoneError);
        }
        private Track(Source source, String id, String title, String artist, int seconds, String bridge, String label, String link,
                      int part, long cid, boolean kugouPaid, Media phoneMedia, String phoneError) {
            this.source = source; this.id = id; this.title = title; this.artist = artist; this.seconds = seconds;
            this.bridge = bridge; this.label = label; this.link = link;
            this.part = part; this.cid = cid;
            this.kugouPaid = kugouPaid;
            this.phoneMedia = phoneMedia; this.phoneError = phoneError;
        }
        String key() { return source.name() + ":" + id + (part > 1 ? ":p" + part : ""); }
        String byline() {
            return label + (artist.isEmpty() ? "" : " · " + (source == Source.BILI ? "UP 主 " : "") + artist)
                + (part > 1 ? " · P" + part : "") + (seconds > 0 ? " · " + clock(seconds) : "")
                + (source == Source.DESKTOP ? " · 电脑" : "")
                + (kugouPaid ? " · 酷狗标注付费" : "");
        }
        String page() {
            if (source == Source.SODA) return Soda.page(id);
            if (source == Source.DOUYIN) return Douyin.page(id);
            if (source == Source.VIDEO) return "";
            if (source == Source.DESKTOP || source == Source.PHONE) return link;
            if (source == Source.BILI) return source.referer + "video/" + id + "/" + (part > 1 ? "?p=" + part : "");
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
        final File cached;
        final boolean hls;
        final boolean preview;
        Media(List<String> urls, Map<String, String> headers, String mime, String extension, int seconds) {
            this(urls, headers, mime, extension, seconds, null, false, false);
        }
        Media(List<String> urls, Map<String, String> headers, String mime, String extension, int seconds, File cached, boolean hls) {
            this(urls, headers, mime, extension, seconds, cached, hls, false);
        }
        Media(List<String> urls, Map<String, String> headers, String mime, String extension, int seconds, boolean preview) {
            this(urls, headers, mime, extension, seconds, null, false, preview);
        }
        private Media(List<String> urls, Map<String, String> headers, String mime, String extension, int seconds,
                      File cached, boolean hls, boolean preview) {
            this.urls = urls; this.headers = headers; this.mime = mime; this.extension = extension; this.seconds = seconds;
            this.cached = cached;
            this.hls = hls;
            this.preview = preview;
        }
    }

    static String clock(int seconds) {
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    static boolean isBiliReference(String query) {
        return BILI_VIDEO.matcher(query).find() || BILI_SHORT_LINK.matcher(query).find();
    }

    static List<Track> search(Source source, String query) throws Exception {
        if (source == Source.SODA) return Soda.search(query);
        if (source == Source.DOUYIN) return Collections.singletonList(Douyin.lookup(Douyin.reference(query)).track);
        if (source == Source.VIDEO) throw new IOException("请在手机上选择视频。");
        JSONArray entries;
        switch (source) {
            case BILI:
                query = expandBiliLink(query);
                Matcher reference = BILI_VIDEO.matcher(query);
                if (reference.find()) {
                    String video = "BV" + reference.group(1).substring(2);
                    Matcher part = BILI_PART.matcher(query.substring(reference.end()).split("\\s", 2)[0]);
                    return biliTracks(video, part.find() ? Integer.parseInt(part.group(1)) : 0);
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
            boolean paid = false;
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
                    id = id.toUpperCase(Locale.ROOT);
                    title = first(item, "SongName", "songname");
                    artist = first(item, "SingerName", "singername");
                    duration = parseSeconds(first(item, "Duration", "duration"));
                    int payType = item.optInt("PayType", item.optInt("pay_type"));
                    paid = payType == 1 || payType == 3;
                    break;
                default:
                    id = first(item, "MUSICRID", "musicrid").replaceFirst("^MUSIC_", "");
                    if (!id.matches("[0-9]+")) continue;
                    title = first(item, "SONGNAME", "songName");
                    artist = first(item, "ARTIST", "artist");
                    duration = parseSeconds(first(item, "DURATION", "duration"));
            }
            if (!title.isEmpty() && seen.add(id)) tracks.add(new Track(source, id, title, artist, duration, paid));
        }
        String[] tokens = query.toLowerCase(Locale.ROOT).split("\\s+");
        String keyword = query;
        tracks.sort(Comparator.comparingInt((Track track) -> score(track, tokens)
            + (source == Source.KUGOU && track.title.equalsIgnoreCase(keyword) ? 2 : 0)).reversed());
        return tracks;
    }

    private static JSONArray kugouEntries(String keyword) throws Exception {
        String query = "?format=json&keyword=" + encoded(keyword) + "&page=1&pagesize=20";
        Map<String, String> headers = headers(Source.KUGOU.referer);
        headers.put("User-Agent", KUGOU_UA);
        headers.put("Accept", "application/json, */*");
        // The web catalog currently answers with an empty list. The mobile catalog still returns songs.
        IOException mobileError = null;
        try {
            JSONArray mobile = kugouCatalog("https://mobileservice.kugou.com/api/v3/search/song" + query, headers, "info");
            if (mobile.length() > 0) return mobile;
        } catch (IOException error) {
            mobileError = error;
        }
        try {
            JSONArray web = kugouCatalog("https://songsearch.kugou.com/song_search_v2" + query + "&platform=WebFilter",
                headers, "lists");
            if (web.length() > 0) return web;
        } catch (IOException error) {
            if (mobileError != null) error.addSuppressed(mobileError);
            throw new IOException("酷狗两条搜索线路都未返回有效结果，请稍后再试。", error);
        }
        if (mobileError != null) throw new IOException("酷狗两条搜索线路都未返回有效结果，请稍后再试。", mobileError);
        return new JSONArray();
    }

    static Media kugouPreview(Track track) throws Exception {
        Map<String, String> headers = headers("https://m.kugou.com/");
        headers.put("User-Agent", KUGOU_UA);
        JSONObject info = getJson("https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=" + track.id, headers);
        Media authorized = kugouPlayback(info, track, headers);
        if (authorized != null) return authorized;
        String clip = object(object(info, "trans_param"), "hash_offset").optString("clip_hash", "");
        if (!clip.matches("[a-fA-F0-9]{32}") || clip.equalsIgnoreCase(track.id))
            throw new IOException("酷狗未提供这个版本的公开试听，请点右侧链接在酷狗查看。");
        headers.put("Referer", track.page());
        Media media = kugouTracker(clip, headers, 0, true);
        if (media == null) throw new IOException("酷狗试听片段暂时取不到。");
        return media;
    }

    // A successful playInfo response is for streaming only, never a download grant.
    static Media kugouPlayback(JSONObject info, Track track, Map<String, String> headers) throws IOException {
        if (info.optInt("errcode", 0) != 0 || info.optInt("error_code", 0) != 0)
            throw new IOException("酷狗暂时无法提供试听，请稍后重试或打开来源。");
        if (info.optInt("status") != 1 || info.optInt("pay_type", -1) != 0) return null;
        if (!track.id.equalsIgnoreCase(info.optString("hash")))
            throw new IOException("酷狗返回的版本不符，请重新搜索。");
        List<String> urls = new ArrayList<>();
        for (String field : Arrays.asList("url", "backup_url", "backupUrl")) addUrls(urls, info.opt(field));
        urls.removeIf(address -> {
            try {
                URL url = new URL(address);
                String host = url.getHost().toLowerCase(Locale.ROOT);
                return url.getUserInfo() != null || !(host.equals("kugou.com") || host.endsWith(".kugou.com"));
            } catch (IOException e) { return true; }
        });
        if (urls.isEmpty()) return null;
        int seconds = parseSeconds(info.optString("timeLength"));
        boolean clip = seconds > 0 && track.seconds > 0 && seconds + 4 < track.seconds * .85;
        return new Media(Collections.unmodifiableList(urls), headers, "audio/mpeg", ".mp3", seconds, clip);
    }

    private static Media kugouTracker(String hash, Map<String, String> headers, int fallbackSeconds, boolean preview)
            throws Exception {
        String key = md5(hash + "kgcloudv2");
        String behavior = preview ? "play" : "download";
        String command = preview ? "23" : "21";
        JSONObject result = getJson("https://trackercdn.kugou.com/i/v2/?cdnBackup=1&behavior=" + behavior
            + "&pid=1&cmd=" + command + "&appid=1001&hash=" + hash + "&key=" + key, headers);
        List<String> urls = new ArrayList<>();
        for (String field : Arrays.asList("url", "backup_url", "backupUrl", "mp3Url", "backupMp3Url"))
            addUrls(urls, result.opt(field));
        if (urls.isEmpty()) return null;
        int reported = result.optInt("timeLength", fallbackSeconds);
        int seconds = reported > 20000 ? reported / 1000 : reported;
        if (seconds <= 0) seconds = fallbackSeconds;
        return new Media(Collections.unmodifiableList(urls), headers, "audio/mpeg", ".mp3", seconds, preview);
    }

    private static JSONArray kugouCatalog(String url, Map<String, String> headers, String field) throws Exception {
        JSONObject catalog = getJson(url, headers);
        JSONArray rows = object(catalog, "data").optJSONArray(field);
        if (catalog.optInt("status") != 1 || catalog.optInt("error_code", catalog.optInt("errcode")) != 0 || rows == null)
            throw new IOException("酷狗搜索暂时未返回歌曲列表。");
        return rows;
    }

    static Media resolve(Track track) throws Exception {
        if (track.source == Source.SODA) return Soda.download(track);
        if (track.source == Source.DOUYIN) {
            if (Douyin.isSound(track)) throw new IOException("这是抖音原声页，请在抖音查看。");
            return Douyin.lookup(track.id).video;
        }
        if (track.source == Source.VIDEO) throw new IOException("请重新选择本机视频。");
        if (track.source == Source.DESKTOP) return DesktopSources.resolve(track);
        if (track.source == Source.PHONE) {
            if (track.phoneMedia == null) throw new IOException(track.phoneError);
            return track.phoneMedia;
        }
        if (track.source == Source.BILI) return resolveBili(track);
        Map<String, String> headers = headers(track.page());
        List<String> urls = new ArrayList<>();
        int seconds = track.seconds;
        String mime = "audio/mpeg";
        String extension = ".mp3";
        switch (track.source) {
            case KUGOU:
                headers.put("User-Agent", KUGOU_UA);
                Media full = kugouTracker(track.id, headers, seconds, false);
                if (full == null) throw new IOException(track.kugouPaid
                    ? "酷狗未授权下载这个付费版本，请在酷狗查看权限。"
                    : "酷狗未提供完整下载，可点播放试试在线试听。");
                return full;
            default:
                String answer = read("https://antiserver.kuwo.cn/anti.s?type=convert_url&rid="
                    + track.id + "&format=mp3&response=url", headers).trim();
                addUrl(urls, answer);
        }
        if (urls.isEmpty()) throw new IOException("这个来源没有提供可用音频，请试另一条结果。");
        return new Media(Collections.unmodifiableList(urls), headers, mime, extension, seconds);
    }

    private static List<Track> biliTracks(String video, int requestedPart) throws Exception {
        JSONObject detail = biliDetail(video);
        JSONObject owner = detail.optJSONObject("owner");
        String artist = owner == null ? "" : first(owner, "name");
        String title = first(detail, "title");
        JSONArray pages = detail.optJSONArray("pages");
        List<Track> tracks = new ArrayList<>();
        if (pages != null) {
            for (int i = 0; i < pages.length(); i++) {
                JSONObject page = pages.optJSONObject(i);
                if (page == null || page.optLong("cid") <= 0) continue;
                int part = page.optInt("page", i + 1);
                if (requestedPart != 0 && requestedPart != part) continue;
                String partName = first(page, "part");
                String name = pages.length() == 1 ? title
                    : title + " · " + (partName.isEmpty() ? "P" + part : partName);
                tracks.add(new Track(Source.BILI, video, name, artist, page.optInt("duration"),
                    "", Source.BILI.label, "", part, page.optLong("cid")));
            }
        }
        if (!tracks.isEmpty()) return tracks;
        if ((pages == null || pages.length() == 0) && requestedPart <= 1 && detail.optLong("cid") > 0)
            return Collections.singletonList(new Track(Source.BILI, video, title, artist, detail.optInt("duration"),
                "", Source.BILI.label, "", 1, detail.optLong("cid")));
        throw new IOException(requestedPart > 0 ? "B 站没有找到指定分 P 的音轨。"
            : "B 站没有返回这条视频的音轨。");
    }

    private static Media resolveBili(Track track) throws Exception {
        Track part = biliPart(track);
        String page = part.page();
        String base = "https://api.bilibili.com/x/player/";
        IOException failure = new IOException("B 站没有返回可播放的音轨。");
        try {
            Media media = biliMedia(object(bili(base + "playurl?bvid=" + part.id + "&cid=" + part.cid
                + "&qn=16&fnval=16&fnver=0&fourk=1", page), "data"), part);
            if (media != null) return media;
        } catch (IOException error) { failure = error; }
        try {
            Media media = biliMedia(object(bili(base + "wbi/playurl?" + signedQuery(parameters(
                "bvid", part.id, "cid", Long.toString(part.cid), "qn", "16", "fnval", "4048",
                "fnver", "0", "fourk", "1")), page), "data"), part);
            if (media != null) return media;
        } catch (IOException error) { failure = error; }
        try {
            Media media = biliMedia(object(biliPageData(page, "window.__playinfo__"), "data"), part);
            if (media != null) return media;
        } catch (IOException error) { failure.addSuppressed(error); }
        throw failure;
    }

    static Track biliPart(Track track) throws Exception {
        return track.cid > 0 ? track : biliTracks(track.id, track.part).get(0);
    }

    static Media resolveBiliVideo(Track part, boolean mobileWeb) throws Exception {
        String query = "bvid=" + part.id + "&cid=" + part.cid + "&qn=16&fnval=1&fnver=0";
        if (mobileWeb) query += "&platform=html5&high_quality=0";
        JSONObject player = object(bili("https://api.bilibili.com/x/player/playurl?" + query, part.page()), "data");
        JSONArray segments = player.optJSONArray("durl");
        JSONObject video = segments != null && segments.length() == 1 ? segments.optJSONObject(0) : null;
        if (video == null || !player.optString("format").startsWith("mp4"))
            throw new IOException("B 站网页线路没有提供完整的视频音轨。");
        List<String> urls = new ArrayList<>();
        addUrl(urls, video.optString("url"));
        addUrls(urls, video.opt("backup_url"));
        addUrls(urls, video.opt("backupUrl"));
        if (urls.isEmpty()) throw new IOException("B 站网页线路没有返回音轨地址。");
        return biliMedia(urls, part.seconds);
    }

    private static Media biliMedia(JSONObject player, Track part) {
        JSONObject dash = player.optJSONObject("dash");
        JSONArray audio = dash == null ? null : dash.optJSONArray("audio");
        if (audio == null) return null;
        List<JSONObject> streams = new ArrayList<>();
        for (int i = 0; i < audio.length(); i++) {
            JSONObject stream = audio.optJSONObject(i);
            if (stream != null && stream.optString("codecs", "mp4a").startsWith("mp4a")) streams.add(stream);
        }
        streams.sort(Comparator.comparingInt((JSONObject stream) -> stream.optInt("bandwidth")).reversed());
        List<String> urls = new ArrayList<>();
        for (JSONObject stream : streams) {
            addUrl(urls, stream.optString("baseUrl"));
            addUrl(urls, stream.optString("base_url"));
        }
        for (JSONObject stream : streams) {
            addUrls(urls, stream.opt("backupUrl"));
            addUrls(urls, stream.opt("backup_url"));
        }
        if (urls.isEmpty()) return null;
        int duration = dash.optInt("duration");
        return biliMedia(urls, duration > 0 ? duration : part.seconds);
    }

    private static Media biliMedia(List<String> urls, int duration) {
        Map<String,String> headers = headers(Source.BILI.referer);
        headers.put("User-Agent", BILI_UA);
        // Bilibili's CDN may reject a GET without a byte-range request.
        headers.put("Range", "bytes=0-");
        headers.put("Accept", "*/*");
        headers.put("Accept-Encoding", "identity");
        return new Media(Collections.unmodifiableList(urls), headers, "audio/mp4", ".m4a", duration);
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
        Matcher shortLink = BILI_SHORT_LINK.matcher(query);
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
        String page = Source.BILI.referer + "video/" + video + "/";
        try {
            JSONObject detail = object(bili("https://api.bilibili.com/x/web-interface/view?bvid=" + video, page), "data");
            if (detail.length() > 0) return detail;
            throw new IOException("B 站没有返回视频信息。");
        } catch (IOException initial) {
            // Read the public page as an alternative when the detail API is temporarily unavailable.
            try {
                JSONObject detail = biliPageData(page, "window.__INITIAL_STATE__").optJSONObject("videoData");
                if (detail != null) return detail;
            } catch (IOException alternate) { initial.addSuppressed(alternate); }
            throw initial;
        }
    }

    private static JSONObject biliPageData(String page, String marker) throws Exception {
        String html = read(page, biliHeaders(page, page));
        Matcher start = Pattern.compile(Pattern.quote(marker) + "\\s*=\\s*").matcher(html);
        if (!start.find()) return new JSONObject();
        try {
            Object result = new org.json.JSONTokener(html.substring(start.end())).nextValue();
            return result instanceof JSONObject ? (JSONObject)result : new JSONObject();
        } catch (org.json.JSONException error) {
            throw new IOException("B 站页面没有返回可读取的视频数据。", error);
        }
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
        output.put("User-Agent", BILI_UA);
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
        if (candidate.startsWith("//")) candidate = "https:" + candidate;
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







