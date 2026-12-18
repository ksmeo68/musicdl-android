package local.musicdl.player;

import android.app.Notification;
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
    private DownloadSupport support;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (active == null) return;
            support.update(notification());
            main.postDelayed(this, 1000);
        }
    };

    static final class Job {
        final String id;
        final SharedPlaylist list;
        final String[] uris, errors;
        int completed, reused, index;
        final TransferProgress transfer = new TransferProgress();
        volatile boolean cancel;
        boolean running;
        boolean resumePending;
        int restarts;
        String problem = "";

        Job(String id, SharedPlaylist list) {
            this.id = id;
            this.list = list;
            uris = new String[list.songs.size()];
            errors = new String[uris.length];
        }

        int failed() {
            int n = 0;
            for (int i = 0; i < errors.length; i++) if (uris[i] == null && errors[i] != null) n++;
            return n;
        }

        // Both Android notifications and the in-app bar count songs in the playlist.
        String counts() {
            int failed = failed();
            return "成功 " + completed + "/" + uris.length + "  ·  失败 " + failed
                + "  ·  剩余 " + (uris.length - completed - failed);
        }

        String summary() {
            int count = uris.length;
            if (running) return (cancel ? "正在停止 · " : "") + counts()
                + "\n第 " + (index + 1) + " 首 · " + list.songs.get(index).title;
            if (!problem.isEmpty()) return problem;
            if (resumePending) return "上次下载中断 · 已完成 " + completed + "/" + count;
            return (completed == count ? "下载完成" : cancel ? "已停止" : completed == 0 ? "未下载成功" : "部分歌曲未完成")
                + " · 新下载 " + (completed - reused) + " · 已有 " + reused
                + (completed == count ? "" : " · 未完成 " + (count - completed));
        }

        String[] pending() {
            List<String> rows = new ArrayList<>();
            for (int i = 0; i < uris.length; i++) if (uris[i] == null)
                rows.add((i + 1) + ". " + list.songs.get(i).title + " · " + (errors[i] == null ? "待下载" : errors[i]));
            return rows.toArray(new String[0]);
        }

        // All playlist edits run on the main thread, including manual replacements.
        boolean record(Context context, int i, PlaybackService.Item song, boolean wasReused) {
            if (i < 0 || i >= uris.length || uris[i] != null) return false;
            PlaylistLibrary library = PlaylistLibrary.get(context);
            PlaylistLibrary.Playlist destination = library.find(id);
            if (destination == null) return false;
            String before = null;
            for (int j = i + 1; j < uris.length; j++)
                if (uris[j] != null && destination.hasSong(uris[j])) { before = uris[j]; break; }
            library.insertShared(destination, song, before);
            uris[i] = song.uri;
            errors[i] = null;
            completed++;
            if (wasReused) reused++;
            if (completed == uris.length) resumePending = false;
            problem = "";
            checkpoint(context, false);
            return true;
        }

        void checkpoint(Context context, boolean first) {
            SharedPreferences.Editor editor = context.getSharedPreferences(CHANNEL, 0).edit();
            try {
                if (first) editor.clear().putString("list", new String(list.encode(), StandardCharsets.UTF_8))
                    .putString("destination", id);
                JSONArray values = new JSONArray();
                for (String uri : uris) values.put(uri == null ? "" : uri);
                JSONArray reasons = new JSONArray();
                for (String error : errors) reasons.put(error == null ? "" : error);
                editor.putString("uris", values.toString()).putInt("reused", reused)
                    .putString("errors", reasons.toString()).putBoolean("resume", resumePending)
                    .putInt("restarts", restarts);
                if (first) editor.commit(); else editor.apply();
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
                JSONArray reasons = new JSONArray(p.getString("errors", "[]"));
                for (int i = 0; i < job.uris.length; i++) {
                    String reason = reasons.optString(i, "");
                    if (!reason.isEmpty()) job.errors[i] = reason;
                    String value = values.optString(i, "");
                    if (!value.isEmpty()) { job.uris[i] = value; job.completed++; }
                }
                job.reused = Math.min(job.completed, p.getInt("reused", 0));
                job.resumePending = p.getBoolean("resume", false) && job.completed < job.uris.length;
                job.restarts = p.getInt("restarts", 0);
                current = job;
            } catch (Exception ignored) {}
        }
        return current;
    }

    static boolean start(Context context, Job job) {
        Job previous = get(context);
        if (previous != null && (previous.running || SongDownloadService.repairing(previous, -1))) return false;
        current = job;
        job.cancel = false;
        job.index = 0;
        while (job.index + 1 < job.uris.length && job.uris[job.index] != null) job.index++;
        job.transfer.stage("正在准备…");
        job.running = true;
        job.resumePending = true;
        job.restarts = 0;
        java.util.Arrays.fill(job.errors, null);
        job.problem = "";
        try {
            job.checkpoint(context, true);
            context.startForegroundService(new Intent(context, PlaylistDownloadService.class));
            return true;
        } catch (RuntimeException error) {
            job.running = false;
            job.resumePending = false;
            job.checkpoint(context, false);
            job.problem = "无法开始下载，请重试";
            return false;
        }
    }

    static void requestStop(Context context, Job job) {
        job.cancel = true;
        job.resumePending = false;
        job.checkpoint(context, false);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        support = new DownloadSupport(this, NOTIFICATION);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && DownloadSupport.STOP.equals(intent.getAction())) {
            if (active != null) requestStop(this, active);
            else stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (active != null) return START_STICKY;
        active = get(this);
        if (active == null || (!active.running && (!active.resumePending || active.restarts >= 2))) {
            active = null;
            stopSelf();
            return START_NOT_STICKY;
        }
        final boolean recovering = !active.running;
        if (recovering) {
            active.running = true;
            active.cancel = false;
            active.restarts++;
            active.transfer.stage("正在恢复后台下载…");
        }
        try {
            startForeground(NOTIFICATION, notification());
        } catch (RuntimeException denied) {
            active.problem = "系统暂停了后台下载，请打开软件后重试未完成项";
            finishJob();
            return START_NOT_STICKY;
        }
        if (recovering) active.checkpoint(this, false);
        support.awake();
        main.postDelayed(tick, 1000);
        Job job = active;
        worker.execute(() -> {
            try {
                SharedSongResolver resolver = new SharedSongResolver(this, () -> job.cancel, job.transfer);
                main.post(() -> next(job, resolver, 0, recovering));
            } catch (Exception e) {
                main.post(() -> { if (active == job) { job.problem = "音源初始化失败"; finishJob(); } });
            }
        });
        return START_STICKY;
    }

    private Notification notification() {
        return support.progress(active.list.name, active.summary() + "\n" + active.transfer.read().label,
            active.uris.length, active.completed);
    }

    private void next(Job job, SharedSongResolver resolver, int from, boolean recovering) {
        if (active != job) return;
        while (from < job.uris.length && (job.uris[from] != null || (recovering && job.errors[from] != null))) from++;
        if (job.cancel || from == job.uris.length || PlaylistLibrary.get(this).find(job.id) == null) {
            finishJob();
            return;
        }
        int i = from;
        job.index = i;
        job.transfer.stage("正在查找歌曲…");
        support.awake();
        worker.execute(() -> {
            try {
                PlaybackService.Item saved = resolveWithRetry(job, resolver, i);
                main.post(() -> {
                    if (active != job) return;
                    job.restarts = 0;
                    job.record(this, i, saved, resolver.reused);
                    next(job, resolver, i + 1, recovering);
                });
            } catch (Exception error) {
                String reason = DownloadSupport.reason(error);
                main.post(() -> {
                    if (active != job) return;
                    if (!job.cancel) {
                        job.restarts = 0;
                        job.errors[i] = reason;
                        job.checkpoint(this, false);
                    }
                    next(job, resolver, i + 1, recovering);
                });
            }
        });
    }

    private PlaybackService.Item resolveWithRetry(Job job, SharedSongResolver resolver, int index) throws Exception {
        SharedPlaylist.Song song = job.list.songs.get(index);
        try {
            return resolver.resolve(song);
        } catch (Exception failure) {
            if (job.cancel || !DownloadSupport.transientFailure(failure)) throw failure;
            job.transfer.stage("连接中断，正在重试…");
            Thread.sleep(1200);
            if (job.cancel) throw failure;
            return resolver.resolve(song);
        }
    }

    private void finishJob() {
        main.removeCallbacks(tick);
        if (active != null) {
            active.running = false;
            active.resumePending = false;
            active.checkpoint(this, false);
            support.done(active.list.name, active.summary());
            active = null;
        }
        stopSelf();
    }

    @Override public void onTimeout(int startId, int type) {
        if (active != null) {
            active.cancel = true;
            active.problem = "系统已暂停后台下载，点此重试未完成项";
        }
        finishJob();
    }

    @Override public void onDestroy() {
        if (active != null) { active.cancel = true; active.running = false; active = null; }
        main.removeCallbacksAndMessages(null);
        support.release();
        worker.shutdownNow();
        super.onDestroy();
    }
}
