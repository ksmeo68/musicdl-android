package local.musicdl.player;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AudioTransfer {
    private static final Pattern CONTENT_RANGE = Pattern.compile("bytes 0-([0-9]+)/([0-9]+)");
    interface Validation { void check() throws IOException; }

    static void fetch(MusicSources.Media media, File file, BooleanSupplier cancelled, TransferProgress progress,
                      boolean douyin, Validation validation)
            throws IOException {
        IOException last = new IOException("这个来源没有可用的音频链接。");
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(85);
        if (media.cached != null) {
            try (InputStream in = new FileInputStream(media.cached); OutputStream out = new FileOutputStream(file)) {
                long total = media.cached.length(), copied = 0;
                progress.bytes(0, total);
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    check(cancelled, deadline);
                    out.write(buffer, 0, count);
                    progress.bytes(copied += count, total);
                }
                progress.finishing("正在校验音频…");
                validation.check();
                return;
            } catch (IOException error) {
                check(cancelled, deadline);
                last = media.cached.exists() ? error : new IOException("音频缓存已清理，请重新搜索后再试。", error);
            }
        }
        for (String url : media.urls) {
            check(cancelled, deadline);
            try {
                progress.stage("正在连接…");
                copy(url, media, file, cancelled, deadline, progress, douyin);
                progress.finishing("正在校验音频…");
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

    private static void copy(String url, MusicSources.Media media, File file, BooleanSupplier cancelled, long deadline,
                             TransferProgress progress, boolean douyin)
            throws IOException {
        HttpURLConnection conn = douyin ? Douyin.open(url, media.headers, true) : MusicSources.connect(url, media.headers);
        try {
            int status = conn.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL)
                throw new IOException("音频服务器返回 HTTP " + status + "。");
            String range = conn.getHeaderField("Content-Range");
            long expectedBytes = conn.getContentLengthLong();
            if (status == HttpURLConnection.HTTP_PARTIAL || range != null)
                expectedBytes = completeRangeLength(range);
            String type = conn.getContentType();
            if (type != null && (type.startsWith("text/") || type.contains("json")))
                throw new IOException("来源返回了网页，未提供音频。");
            long written = 0;
            // A share may point to a multi-hour video. Leave room for extraction and saving.
            long budget = douyin ? Math.max(0, file.getUsableSpace() - 64L*1024*1024) / 2 : Long.MAX_VALUE;
            if (expectedBytes > budget) throw new IOException("空间不足以暂存这条视频并提取原声。");
            progress.bytes(0, expectedBytes);
            try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    check(cancelled, deadline);
                    out.write(buffer, 0, count);
                    written += count;
                    if (written > budget) throw new IOException("空间不足以暂存这条视频并提取原声。");
                    progress.bytes(written, expectedBytes);
                }
            }
            if (written == 0 || (expectedBytes >= 0 && written != expectedBytes))
                throw new java.io.EOFException("音频没有传输完整。");
        } finally { conn.disconnect(); }
    }

    private static long completeRangeLength(String range) throws IOException {
        Matcher match = CONTENT_RANGE.matcher(range == null ? "" : range);
        if (match.matches()) {
            try {
                long end = Long.parseLong(match.group(1));
                long total = Long.parseLong(match.group(2));
                if (total > 0 && end == total - 1) return total;
            } catch (NumberFormatException ignored) {}
        }
        throw new IOException("服务器只返回了部分音频，请重试或换一条结果。");
    }

    private static void check(BooleanSupplier cancelled, long deadline) throws InterruptedIOException {
        if (cancelled.getAsBoolean()) throw new InterruptedIOException("已取消试听。");
        if (System.nanoTime() - deadline >= 0) throw new InterruptedIOException("试听音频连接超时。");
    }
}


