package local.musicdl.player;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class DesktopSources {
    static final String ADDRESS = "http://127.0.0.1:49362/";
    static final String EXTRA = "musicdl_bridge";

    static final class Option {
        final String id;
        final String label;
        Option(String id, String label) { this.id = id; this.label = label; }
    }

    static boolean validToken(String token) { return token != null && token.matches("[0-9a-f]{36}"); }

    static boolean isLocalUrl(String url) {
        return url.matches("http://127\\.0\\.0\\.1:49362/[0-9a-f]{36}/api/[a-z]+(?:\\?[^\\s]*)?");
    }

    static boolean available(String token) {
        if (!validToken(token)) return false;
        try {
            return version(token) > 0;
        } catch (Exception ignored) { return false; }
    }

    static int version(String token) throws Exception {
        JSONObject reply = request(token, "ping", "", false, 2500);
        return "musicdl-finder".equals(reply.optString("app")) ? reply.optInt("version") : 0;
    }

    static List<Option> options(InputStream json) throws Exception {
        JSONArray sourceList = new JSONArray(load(json));
        List<Option> sources = new ArrayList<>();
        for (int i = 0; i < sourceList.length(); i++) {
            JSONObject item = sourceList.getJSONObject(i);
            String id = item.getString("id");
            if (id.equals("kugou") || id.equals("bili") || id.equals("kuwo")) continue;
            sources.add(new Option(id, item.getString("label")));
        }
        return sources;
    }

    static List<MusicSources.Track> search(String token, Option source, String query) throws Exception {
        JSONArray found = request(token, "search", "?source=" + encode(source.id) + "&q=" + encode(query), false, 40000)
            .getJSONArray("rows");
        List<MusicSources.Track> tracks = new ArrayList<>();
        for (int i = 0; i < found.length(); i++) {
            JSONObject row = found.getJSONObject(i);
            String id = row.optString("id");
            if (!id.matches("[0-9a-f]{24}")) continue;
            String url = row.optString("url");
            tracks.add(new MusicSources.Track(MusicSources.Source.DESKTOP, id, row.getString("title"),
                row.optString("artist"), row.optInt("seconds"), token,
                row.optString("sourceLabel", source.label), url.startsWith("https://") ? url : ""));
        }
        return tracks;
    }

    static MusicSources.Media resolve(MusicSources.Track track) throws Exception {
        String suffix = "?id=" + encode(track.id);
        JSONObject result = request(track.bridge, "prepare", suffix, true, 120000);
        return new MusicSources.Media(Collections.singletonList(ADDRESS + track.bridge + "/api/audio" + suffix),
            Collections.emptyMap(), "audio/mpeg", ".mp3", result.optInt("seconds", track.seconds));
    }

    static MusicSources.Media resolveKugou(MusicSources.Track track, String token) throws Exception {
        if (version(token) < 4) throw new IOException("连接助手版本较旧，请在电脑重新运行「连接手机音乐来源」。");
        String query = "?hash=" + encode(track.id) + "&title=" + encode(track.title) + "&artist=" + encode(track.artist)
            + "&seconds=" + track.seconds;
        JSONObject result = request(token, "kugou", query, true, 120000);
        String id = result.optString("id");
        if (!id.matches("[0-9a-f]{24}")) throw new IOException("电脑没有返回当前版本的音轨。");
        return new MusicSources.Media(Collections.singletonList(ADDRESS + token + "/api/audio?id=" + id),
            Collections.emptyMap(), "audio/mpeg", ".mp3", track.seconds > 0 ? track.seconds : result.optInt("seconds"));
    }

    private static JSONObject request(String token, String route, String query, boolean post, int timeout) throws Exception {
        if (!validToken(token)) throw new IOException("先连接电脑后再使用这个来源。");
        String url = ADDRESS + token + "/api/" + route + query;
        HttpURLConnection conn = MusicSources.connect(url, Collections.emptyMap());
        conn.setInstanceFollowRedirects(false);
        conn.setConnectTimeout(Math.min(timeout, 3000));
        conn.setReadTimeout(timeout);
        if (post) conn.setRequestMethod("POST");
        try {
            int code = conn.getResponseCode();
            try (InputStream stream = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream()) {
                if (stream == null) throw new IOException("电脑来源未响应。");
                JSONObject response = new JSONObject(load(stream));
                if (code < 200 || code >= 300)
                    throw new IOException(response.optString("error", "电脑搜索来源暂时不可用。"));
                return response;
            }
        } finally { conn.disconnect(); }
    }

    private static String load(InputStream stream) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int count;
            while ((count = stream.read(buf)) != -1) {
                if (out.size() + count > 2 * 1024 * 1024) throw new IOException("返回内容太大。");
                out.write(buf, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String encode(String value) throws Exception {
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    }
}

