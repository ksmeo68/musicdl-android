package local.musicdl.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;

public final class PlaylistDownloadService extends Service {
    private static final String CHANNEL = "playlist-downloads";
    private static final int NOTIFICATION = 41;
    private static Job current;
    private static boolean restored;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private Job active;

    static final class Job {
        final String id;
        final SharedPlaylist list;
        final String[] uris, errors;
        int completed, reused, index;
        final TransferProgress transfer = new TransferProgress();
        volatile boolean cancel;
        boolean running;
        String problem = "";

        Job(String id, SharedPlaylist list) {
            this.id = id;
            this.list = list;
            uris = new String[list.songs.size()];
            errors = new String[uris.length];
        }

        String summary() {
            int count = uris.length;
            if (running) return (cancel ? "正在停止" : "已完成") + " · " + completed + "/" + count
                + "  " + list.songs.get(index).title;
            if (!problem.isEmpty()) return problem;
            return (completed == count ? "下载完成" : cancel ? "已停止" : "部分未完成")
                + " · 新下载 " + (completed - reused) + " · 已有 " + reused
                + (completed == count ? "" : " · 待处理 " + (count - completed));
        }

        String[] pending() {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < uris.length; i++) if (uris[i] == null)
                rows.add((i + 1) + ". " + list.songs.get(i).title + " · " + (errors[i] == null ? "待下载" : errors[i]));
            return rows.toArray(new String[0]);
        }

        void checkpoint(Context context, boolean first) {
            SharedPreferences.Editor editor = context.getSharedPreferences(CHANNEL, 0).edit();
            try {
                if (first) editor.clear().putString("list", new String(list.encode(), StandardCharsets.UTF_8))
                    .putString("destination", id);
                JSONArray values = new JSONArray();
                for (String uri : uris) values.put(uri == null ? "" : uri);
                editor.putString("uris", values.toString()).putInt("reused", reused).apply();
            } catch (Exception ignored) {}
        }
    }

    static Job get(Context context) {
        if (!restored) {
            restored = true;
            SharedPreferences p = context.getSharedPreferences(CHANNEL, 0);
            String id = p.getString("destination", "");
            if (PlaylistLibrary.get(context).find(id) == null) return null;
            try {
                SharedPlaylist list = SharedPlaylist.read(new ByteArrayInputStream(
                    p.getString("list", "").getBytes(StandardCharsets.UTF_8)));
                Job job = new Job(id, list);
                JSONArray values = new JSONArray(p.getString("uris", "[]"));
                for (int i = 0; i < job.uris.length; i++) {
                    String value = values.optString(i, "");
                    if (!value.isEmpty()) { job.uris[i] = value; job.completed++; }
                }
                job.reused = Math.min(job.completed, p.getInt("reused", 0));
                current = job;
            } catch (Exception ignored) {}
        }
        return current;
    }

    static boolean start(Context context, Job job) {
        Job previous = get(context);
        if (previous != null && previous.running) return false;
        current = job;
        job.cancel = false;
        job.transfer.stage("正在准备…");
        job.running = true;
        job.problem = "";
        try {
            context.startForegroundService(new Intent(context, PlaylistDownloadService.class));
            job.checkpoint(context, true);
            return true;
        } catch (RuntimeException error) {
            job.running = false;
            job.problem = "无法开始下载，请重试";
            return false;
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (active != null) return START_NOT_STICKY;
        active = get(this);
        if (active == null || !active.running) { stopSelf(); return START_NOT_STICKY; }
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "歌单下载", NotificationManager.IMPORTANCE_LOW));
        startForeground(NOTIFICATION, notification());
        Job job = active;
        worker.execute(() -> {
            try {
                SharedSongResolver resolver = new SharedSongResolver(this, () -> job.cancel, job.transfer);
                main.post(() -> next(job, resolver, 0));
            } catch (Exception e) {
                main.post(() -> { if (active == job) { job.problem = "音源初始化失败"; finishJob(); } });
            }
        });
        return START_NOT_STICKY;
    }

    private Notification notification() {
        Intent open = new Intent(this, MainActivity.class).setAction("local.musicdl.player.DOWNLOADS")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent action = PendingIntent.getActivity(this, NOTIFICATION, open,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(active.list.name).setContentText(active.summary()).setContentIntent(action)
            .setOnlyAlertOnce(true).setOngoing(true).setProgress(active.uris.length, active.completed, false).build();
    }

    private void next(Job job, SharedSongResolver resolver, int from) {
        if (active != job) return;
        while (from < job.uris.length && job.uris[from] != null) from++;
        if (job.cancel || from == job.uris.length || PlaylistLibrary.get(this).find(job.id) == null) {
            finishJob();
            return;
        }
        int i = from;
        job.index = i;
        job.transfer.stage("正在查找歌曲…");
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
        worker.execute(() -> {
            try {
                PlaybackService.Item saved = resolver.resolve(job.list.songs.get(i));
                main.post(() -> {
                    if (active != job) return;
                    PlaylistLibrary library = PlaylistLibrary.get(this);
                    PlaylistLibrary.Playlist destination = library.find(job.id);
                    if (destination == null) { finishJob(); return; }
                    String before = null;
                    for (int j = i + 1; j < job.uris.length; j++)
                        if (job.uris[j] != null && destination.hasSong(job.uris[j])) { before = job.uris[j]; break; }
                    library.insertShared(destination, saved, before);
                    job.uris[i] = saved.uri;
                    job.completed++;
                    if (resolver.reused) job.reused++;
                    job.checkpoint(this, false);
                    next(job, resolver, i + 1);
                });
            } catch (Exception error) {
                String message = error.getMessage();
                String reason = message != null && message.matches(".*[\\u4e00-\\u9fff].*") && !message.contains("://")
                    ? SharedPlaylist.clean(message, 90) : "来源不可用或没有完整音频";
                main.post(() -> {
                    if (!job.cancel) job.errors[i] = reason;
                    next(job, resolver, i + 1);
                });
            }
        });
    }

    private void finishJob() {
        if (active != null) active.running = false;
        active = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onTimeout(int startId, int type) {
        if (active != null) active.cancel = true;
        finishJob();
    }

    @Override public void onDestroy() {
        if (active != null) { active.cancel = true; active.running = false; active = null; }
        worker.shutdownNow();
        super.onDestroy();
    }
}
