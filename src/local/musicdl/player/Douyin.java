package local.musicdl.player;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Link-only source. The share text, tracking parameters and media URLs stay out of search history. */
final class Douyin {
    private static final Pattern DOMAIN = Pattern.compile("(?i)\\b(?:ies)?douyin\\.com\\b");
    private static final Pattern LINK = Pattern.compile(
        "(?i)(?<![a-z0-9_.@/-])(?:https?://)?((?:v|www|m)\\.)?((?:ies)?douyin\\.com)/"
        + "([a-z0-9_/?=&%+.#~-]+)");
    private static final Pattern ID = Pattern.compile("(?i)^(?:share/)?video/([1-9][0-9]{14,19})(?=/|[?#]|$)");
    private static final Pattern SOUND = Pattern.compile("(?i)^(?:share/)?music/([1-9][0-9]{14,19})(?=/|[?#]|$)");
    private static final Pattern MODAL = Pattern.compile("(?i)[?&]modal_id=([1-9][0-9]{14,19})(?=&|#|$)");
    private static final Pattern SHORT = Pattern.compile("^([a-zA-Z0-9_-]{4,64})(?=/|[?#]|$)");
    private static final Pattern DATA = Pattern.compile("(?:window\\.)?_ROUTER_DATA\\s*=\\s*\\{");
    private static final String HOME = "https://www.iesdouyin.com/";
    private static final String AGENT = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36";
    private static final String MISSING = "分享页没有提供可用的视频，请打开原作品或选择已保存的视频。";

    static boolean matches(String text) { return DOMAIN.matcher(text).find(); }

    static String reference(String text) throws IOException {
        Matcher m = LINK.matcher(text.replace("\\://", "://"));
        while (m.find()) {
            String path = m.group(3);
            if ("v.".equalsIgnoreCase(m.group(1))) {
                Matcher token = SHORT.matcher(path);
                if ("douyin.com".equalsIgnoreCase(m.group(2)) && token.find())
                    return "https://v.douyin.com/" + token.group(1) + "/";
                continue;
            }
            Matcher sound = SOUND.matcher(path);
            if (sound.find()) return "music/" + sound.group(1);
            Matcher id = ID.matcher(path);
            if (id.find()) return id.group(1);
            Matcher modal = MODAL.matcher(path);
            if (modal.find()) return modal.group(1);
        }
        throw new IOException("请粘贴抖音原声或单条视频链接，暂不支持主页、图文和直播。");
    }

    static String page(String ref) {
        if (ref.startsWith("music/")) return "https://www.douyin.com/" + ref;
        return ref.startsWith("https://v.douyin.com/") ? ref : "https://www.douyin.com/video/" + ref;
    }

    private static Map<String,String> headers() {
        Map<String,String> h = new HashMap<>();
        h.put("User-Agent", AGENT);
        h.put("Referer", HOME);
        h.put("Accept-Encoding", "identity");
        return h;
    }

    static boolean allowed(URL url, boolean video) {
        if (!"https".equals(url.getProtocol()) || url.getUserInfo()!=null
                || (url.getPort()!=-1 && url.getPort()!=443) || url.toString().contains("\\")) return false;
        String host = url.getHost().toLowerCase(Locale.ROOT);
        if (!host.matches("[a-z0-9.-]+")) return false;
        if (host.equals("douyin.com") || host.endsWith(".douyin.com")
                || host.equals("iesdouyin.com") || host.endsWith(".iesdouyin.com")) return true;
        return video && (host.endsWith(".douyinvod.com") || host.endsWith(".douyincdn.com")
                || host.endsWith(".snssdk.com") || host.endsWith(".amemv.com")
                || host.endsWith(".bytecdn.cn") || host.endsWith(".byteimg.com"));
    }

    static HttpURLConnection open(String url, Map<String,String> headers, boolean video) throws IOException {
        URL current = new URL(url);
        for (int i=0; i<6; i++) {
            if (!allowed(current, video)) throw new IOException("抖音跳转地址不可用，请换完整视频链接。");
            HttpURLConnection c = MusicSources.connect(current.toString(), headers);
            c.setInstanceFollowRedirects(false);
            boolean keep = false;
            try {
                int status = c.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = c.getHeaderField("Location");
                    if (location == null) throw new IOException(MISSING);
                    current = new URL(current, location);
                    continue;
                }
                if (status < 200 || status >= 300)
                    throw new IOException("抖音暂未提供视频（HTTP " + status + "），请打开原作品。");
                keep = true;
                return c;
            } finally { if (!keep) c.disconnect(); }
        }
        throw new IOException("抖音链接跳转次数过多。");
    }

    private static String expand(String ref) throws IOException {
        if (!ref.startsWith("https://")) return ref;
        HttpURLConnection c = open(ref, headers(), false);
        try {
            String id = reference(c.getURL().toString());
            if (!id.startsWith("https://")) return id;
            throw new IOException("短链接未定位到原声或视频，请复制完整链接。");
        } finally { c.disconnect(); }
    }

    static final class Result {
        final MusicSources.Track track;
        final MusicSources.Media video;
        Result(MusicSources.Track track, MusicSources.Media video) {
            this.track = track;
            this.video = video;
        }
    }

    static boolean isSound(MusicSources.Track track) {
        return track.source == MusicSources.Source.DOUYIN && track.id.startsWith("music/");
    }

    private static Result sound(String ref) throws IOException {
        String id = ref.substring("music/".length());
        if (!id.matches("[1-9][0-9]{14,19}")) throw new IOException("抖音原声编号无效。");
        HttpURLConnection c = open(HOME + "web/api/v2/music/info/?music_id=" + id, headers(), false);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192];
            for (int n; (n = in.read(b)) != -1;) {
                if (body.size() + n > 1024 * 1024) throw new IOException("抖音原声信息过大。");
                body.write(b, 0, n);
            }
            return parseSound(id, new String(body.toByteArray(), StandardCharsets.UTF_8));
        } finally { c.disconnect(); }
    }

    static Result parseSound(String id, String json) throws IOException {
        try {
            JSONObject response = new JSONObject(json);
            JSONObject info = response.optJSONObject("music_info");
            if (response.optInt("status_code", -1) != 0 || info == null || info.optInt("status", 1) != 1)
                throw new IOException("抖音暂未提供这条原声的信息，请在抖音查看。");
            if (!id.equals(info.optString("mid", ""))) throw new IOException("抖音原声编号与分享链接不符。");
            String title = clean(info.optString("title", ""), 100);
            String author = clean(info.optString("author", ""), 48);
            if (title.isEmpty()) title = author.isEmpty() ? "抖音原声 " + id : "@" + author + "创作的原声";
            int seconds = (int)Math.min(86400, Math.max(0, info.optLong("duration")));
            // Music pages identify a sound, not a video or an authorized media file.
            return new Result(new MusicSources.Track(MusicSources.Source.DOUYIN, "music/" + id,
                    title, author, seconds, "", "抖音原声", ""), null);
        } catch (JSONException e) { throw new IOException("暂时读不到抖音原声信息，请稍后重试。", e); }
    }

    static Result lookup(String ref) throws IOException {
        String id = expand(ref);
        if (id.startsWith("music/")) return sound(id);
        if (!id.matches("[1-9][0-9]{14,19}")) throw new IOException("抖音作品编号无效。");
        HttpURLConnection c = open(HOME + "share/video/" + id + "/", headers(), false);
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream body = new ByteArrayOutputStream()) {
            byte[] bytes = new byte[8192];
            for (int n; (n=in.read(bytes))!=-1;) {
                if (body.size()+n > 4*1024*1024) throw new IOException("分享页内容过大。");
                body.write(bytes,0,n);
            }
            return parse(id, new String(body.toByteArray(), StandardCharsets.UTF_8));
        } finally { c.disconnect(); }
    }

    static Result parse(String id, String html) throws IOException {
        Matcher m = DATA.matcher(html);
        if (!m.find()) throw new IOException(MISSING);
        try {
            JSONObject root = (JSONObject)new JSONTokener(html.substring(m.end()-1)).nextValue();
            JSONArray items = root.getJSONObject("loaderData").getJSONObject("video_(id)/page")
                .getJSONObject("videoInfoRes").getJSONArray("item_list");
            for (int i=0;i<items.length();i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null || !id.equals(item.optString("aweme_id"))) continue;
                JSONObject status = item.optJSONObject("status");
                JSONObject control = item.optJSONObject("video_control");
                if (denied(item) || denied(control) || denied(status) || denied(item.optJSONObject("aweme_control"))
                        || denied(item.optJSONObject("video"))
                        || (status!=null && (status.optBoolean("is_delete") || status.optInt("private_status")!=0)))
                    throw new IOException("作品限制下载，请在抖音查看。");
                JSONObject video = item.getJSONObject("video");
                if (item.optJSONArray("images")!=null && item.getJSONArray("images").length()>0)
                    throw new IOException("这是图文作品，请换一条视频链接。");
                String title = clean(item.optString("desc",""),72);
                JSONObject author = item.optJSONObject("author");
                String name = author==null ? "" : clean(author.optString("nickname",""),36);
                int seconds = (int)Math.min(86400, Math.max(0, video.optLong("duration"))/1000);
                if (title.isEmpty()) title = "抖音视频 " + id;
                MusicSources.Track track = new MusicSources.Track(MusicSources.Source.DOUYIN,id,title,name,seconds);
                // Keep the actual video soundtrack. music.play_url may be an entirely different recording.
                List<String> urls = new ArrayList<>();
                addUrls(urls, video.optJSONObject("download_addr"));
                addUrls(urls, video.optJSONObject("play_addr"));
                if (urls.isEmpty()) throw new IOException(MISSING);
                return new Result(track, new MusicSources.Media(urls, headers(), "audio/mp4", ".m4a", seconds));
            }
        } catch (JSONException | ClassCastException e) { throw new IOException(MISSING, e); }
        throw new IOException("分享页未找到同一编号的视频，请检查作品是否有效。");
    }

    private static boolean denied(JSONObject o) {
        if (o == null) return false;
        if (o.optBoolean("prevent_download") || o.optInt("prevent_download") != 0
                || o.optBoolean("is_private") || o.optInt("is_private") != 0) return true;
        for (String key : new String[]{"allow_download","can_download","allow_save_local"}) {
            if (o.has(key) && !o.optBoolean(key) && o.optInt(key)!=1) return true;
        }
        return false;
    }

    private static void addUrls(List<String> urls, JSONObject addr) {
        JSONArray list = addr==null ? null : addr.optJSONArray("url_list");
        if (list == null) return;
        for (int i=0;i<list.length() && urls.size()<3;i++) {
            String url = list.optString(i,"");
            if (url.startsWith("http://")) url = "https://" + url.substring(7);
            try { if (allowed(new URL(url),true) && !urls.contains(url)) urls.add(url); }
            catch (IOException ignored) {}
        }
    }

    static String clean(String s, int limit) {
        s = s.replaceAll("[\\s\\p{Cntrl}]+"," ").trim();
        return s.substring(0,s.offsetByCodePoints(0,Math.min(limit,s.codePointCount(0,s.length()))));
    }
}
