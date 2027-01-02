package local.musicdl.player;

import android.content.Context;
import android.util.Log;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

final class PhoneSources {
    private static PyObject adapter;

    private static synchronized PyObject adapter(Context context) throws IOException {
        if (adapter != null) return adapter;
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context.getApplicationContext()));
        PyObject module = Python.getInstance().getModule("phone_sources");
        try (InputStream input = context.getAssets().open("sources.json");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) >= 0) bytes.write(buffer, 0, count);
            module.callAttr("configure", new File(context.getCacheDir(), "phone-sources").getAbsolutePath(),
                new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        }
        adapter = module;
        return adapter;
    }

    static List<MusicSources.Track> search(Context context, DesktopSources.Option source, String query) throws Exception {
        if (Soda.CLIENT.equals(source.id)) return Soda.search(query);
        JSONObject result;
        try {
            result = new JSONObject(adapter(context).callAttr("search", source.id, query).toString());
        } catch (RuntimeException | LinkageError error) {
            Log.e("MusicdlSources", "Could not start phone sources", error);
            throw new IOException("手机来源组件启动失败。", error);
        }
        if (result.has("error")) {
            Log.i("MusicdlSources", source.id + " search failed: " + result.optString("type"));
            throw new IOException(result.getString("error"));
        }
        JSONArray rows = result.getJSONArray("rows");
        List<MusicSources.Track> tracks = new ArrayList<>(rows.length());
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            tracks.add(new MusicSources.Track(row.getString("id"), row.getString("title"), row.optString("artist"),
                row.optInt("seconds"), source.label, row.optString("page"), media(context, row),
                "来源未提供手机可直接播放的音频。"));
        }
        return tracks;
    }

    private static MusicSources.Media media(Context context, JSONObject row) throws Exception {
        boolean hls = row.optBoolean("hls");
        JSONArray values = row.getJSONArray("urls");
        String id = row.getString("id");
        File cached = row.optBoolean("cached") && id.matches("[0-9a-f]{24}")
            ? new File(context.getCacheDir(), "phone-sources/audio/" + id) : null;
        if (values.length() == 0 && (cached == null || hls)) return null;
        List<String> urls = new ArrayList<>(values.length());
        for (int i = 0; i < values.length(); i++) urls.add(values.getString(i));
        Map<String, String> headers = new HashMap<>();
        JSONObject valuesByHeader = row.getJSONObject("headers");
        for (Iterator<String> keys = valuesByHeader.keys(); keys.hasNext();) {
            String key = keys.next();
            headers.put(key, valuesByHeader.getString(key));
        }
        String extension = hls ? "m4a" : row.optString("extension");
        String mime;
        switch (extension) {
            case "m4a": case "mp4": mime = "audio/mp4"; extension = "m4a"; break;
            case "flac": mime = "audio/flac"; break;
            case "ogg": case "opus": mime = "audio/ogg"; break;
            case "wav": mime = "audio/wav"; break;
            case "aac": mime = "audio/aac"; break;
            case "webm": mime = "audio/webm"; break;
            default: mime = "audio/mpeg"; extension = "mp3";
        }
        return new MusicSources.Media(urls, headers, mime, "." + extension, row.optInt("seconds"), cached, hls);
    }

    static void fetchHls(MusicSources.Media media, File destination, BooleanSupplier cancelled,
                         TransferProgress progress) throws IOException {
        PyObject hls = Python.getInstance().getModule("hls_audio");
        String headers = new JSONObject(media.headers).toString();
        RuntimeException last = null;
        for (String url : media.urls) {
            if (cancelled.getAsBoolean()) break;
            try {
                progress.stage("正在获取分段信息…");
                hls.callAttr("save", url, headers, destination.getAbsolutePath(), new Cancellation(cancelled, progress));
                return;
            } catch (RuntimeException error) { last = error; }
        }
        throw new IOException("无法取得完整的分段音频。", last);
    }

    public static final class Cancellation {
        private final BooleanSupplier cancelled;
        private final TransferProgress progress;
        private Cancellation(BooleanSupplier cancelled, TransferProgress progress) {
            this.cancelled = cancelled;
            this.progress = progress;
        }
        public void report(int done, int total, long bytes) { progress.segments(done, total, bytes); }
        public boolean getAsBoolean() { return cancelled.getAsBoolean(); }
    }
}
