package local.musicdl.player;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.function.BooleanSupplier;

final class AudioTransfer {
    interface Validation { void check() throws IOException; }

    static void fetch(MusicSources.Media media, File file, BooleanSupplier cancelled, Validation validation)
            throws IOException {
        IOException last = new IOException("这个来源没有可用的音频链接。");
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(85);
        for (String url : media.urls.subList(0, Math.min(5, media.urls.size()))) {
            check(cancelled, deadline);
            try {
                copy(url, media, file, cancelled, deadline);
                validation.check();
                return;
            } catch (InterruptedIOException error) {
                check(cancelled, deadline);
                last = error;
            } catch (IOException error) {
                last = error;
            }
        }
        throw last;
    }

    private static void copy(String url, MusicSources.Media media, File file, BooleanSupplier cancelled, long deadline)
            throws IOException {
        HttpURLConnection conn = MusicSources.connect(url, media.headers);
        try {
            int status = conn.getResponseCode();
            if (status != 200) throw new IOException("音频服务器返回 HTTP " + status + "。");
            String type = conn.getContentType();
            if (type != null && (type.startsWith("text/") || type.contains("json")))
                throw new IOException("来源返回了网页，未提供音频。");
            long written = 0;
            try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    check(cancelled, deadline);
                    out.write(buffer, 0, count);
                    written += count;
                }
            }
            long size = conn.getContentLengthLong();
            if (written == 0 || (size > 0 && written != size))
                throw new IOException("音频没有传输完整。");
        } finally { conn.disconnect(); }
    }

    private static void check(BooleanSupplier cancelled, long deadline) throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("已取消试听。");
        if (System.nanoTime() - deadline >= 0) throw new InterruptedIOException("试听音频连接超时。");
    }
}


