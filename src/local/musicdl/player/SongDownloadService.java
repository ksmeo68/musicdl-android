package local.musicdl.player;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Own the queue in the app process, independently of any particular Activity. */
public final class SongDownloadService extends Service {
    private static final int ID = 42;
    private static final LinkedHashMap<String, Task> tasks = new LinkedHashMap<>();
    static int revision;
    static String lastMessage = "";
    static int queueRevision;
    static final class Task {
        final MusicSources.Track track;
        final Set<String> destinations;
        final String token;
        final PreviewAudio cached;
        final PlaylistDownloadService.Job repair;
        final int index;
        final TransferProgress progress = new TransferProgress();
        volatile boolean cancel, saving;

        synchronized boolean stop() {
            if (saving || cancel) return false;
            cancel = true;
            return true;
        }
        synchronized boolean beginSave() {
            if (cancel) return false;
            saving = true;
            return true;
        }
        Task(MusicSources.Track track, Set<String> ids, String token, PreviewAudio cached,
             PlaylistDownloadService.Job repair, int index) {
            this.track = track;
            destinations = new LinkedHashSet<>(ids);
            this.token = token;
            this.cached = cached;
            this.repair = repair;
            this.index = index;
            if (cached != null) cached.retain();
            progress.stage("排队中…");
        }
        void release() { if (cached != null) cached.release(); }
    }

    static java.util.Collection<Task> queue() { return java.util.Collections.unmodifiableCollection(tasks.values()); }

    static boolean cancelOne(Context context, Task task) {
        if (tasks.get(task.track.key()) != task || !task.stop()) return false;
        // Leave the head for onStartCommand if Android has not started the service yet.
        if (task != tasks.values().iterator().next()) {
            tasks.remove(task.track.key());
            task.release();
            DownloadHistory.add(context, task, "已取消", "");
            lastMessage = "已从队列移除「" + task.track.title + "」";
            revision++;
        }
        queueRevision++;
        DownloadHistory.save(context);
        return true;
    }

    static boolean repairing(PlaylistDownloadService.Job job, int index) {
        for (Task task : tasks.values())
            if (task.repair == job && (index < 0 || index == task.index)) return true;
        return false;
    }

    static TransferProgress progress(String key) {
        Task task = tasks.get(key);
        return task == null ? null : task.progress;
    }

    static boolean enqueue(Context context, MusicSources.Track track, Set<String> ids, String token,
                           PreviewAudio cached, PlaylistDownloadService.Job repair, int index) {
        if (ids.isEmpty() || tasks.containsKey(track.key())) return false;
        if (repair != null && (repair.running || repairing(repair, index) || repair.uris[index] != null
                || repair != PlaylistDownloadService.get(context))) return false;
        Task task = new Task(track, ids, token, cached, repair, index);
        tasks.put(track.key(), task);
        try {
            context.startForegroundService(new Intent(context, SongDownloadService.class));
        } catch (RuntimeException failure) {
            tasks.remove(track.key());
            task.release();
            return false;
        }
        queueRevision++;
        DownloadHistory.save(context);
        return true;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private DownloadSupport support;
    private Task active;
    private int successes, failures;
    private boolean stopped;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (active == null) return;
            support.update(notification());
            main.postDelayed(this, 1000);
        }
    };
    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onCreate() {
        super.onCreate();
        support = new DownloadSupport(this, ID);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && DownloadSupport.STOP.equals(intent.getAction())) {
            if (active != null) {
                stopped = true;
                active.stop();
                clearQueued("已取消");
                queueRevision++;
                DownloadHistory.save(this);
                lastMessage = "正在停止下载";
                revision++;
            } else if (tasks.isEmpty()) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (active == null) next();
        return START_NOT_STICKY;
    }

    private Notification notification() {
        TransferProgress.State state = active.progress.read();
        return support.progress((active.cancel ? "正在取消 · " : "正在下载 · ") + active.track.title,
            (active.cancel ? "等待当前连接关闭" : state.label)
            + (tasks.size() > 1 ? "  ·  另有 " + (tasks.size()-1) + " 首排队" : ""),
            state.percent < 0 ? 0 : 100, Math.max(0, state.percent));
    }

    private void next() {
        if (tasks.isEmpty()) {
            if (successes + failures > 0 || stopped || !lastMessage.isEmpty()) {
                String title = stopped ? "已停止下载" : failures == 0 ? "歌曲下载完成"
                    : successes == 0 ? "歌曲下载失败" : "部分歌曲未完成";
                if (successes + failures == 0) title = "已取消下载";
                support.done(title, "成功 " + successes + " 首 · 失败 " + failures + " 首\n" + lastMessage);
            }
            stopSelf();
            return;
        }
        if (stopped) { stopped = false; successes = failures = 0; }
        Task task = active = tasks.values().iterator().next();
        queueRevision++;
        task.progress.stage("正在准备…");
        try {
            startForeground(ID, notification());
        } catch (RuntimeException denied) {
            clearQueued("已中断");
            task.release();
            finish(task, null, "系统暂停了后台下载，请打开软件后重试");
            return;
        }
        support.awake();
        main.postDelayed(tick, 1000);
        worker.execute(() -> runTask(task));
    }

    private PreviewAudio transfer(Task task) throws Exception {
        if (task.track.source == MusicSources.Source.VIDEO) {
            task.progress.stage("正在提取本机视频原声…");
            return PreviewAudio.localVideo(this, task.track, () -> task.cancel);
        }
        try {
            return PreviewAudio.loadFull(task.track, getCacheDir(), () -> task.cancel, task.token, task.progress);
        } catch (Exception error) {
            if (task.cancel || !DownloadSupport.transientFailure(error)) throw error;
            task.progress.stage("连接中断，正在重试 1/1…");
            Thread.sleep(1200);
            if (task.cancel) throw error;
            return PreviewAudio.loadFull(task.track, getCacheDir(), () -> task.cancel, task.token, task.progress);
        }
    }

    private void runTask(Task task) {
        PreviewAudio audio = task.cached;
        try {
            if (task.cancel) { main.post(() -> finish(task, null, "已取消")); return; }
            PlaybackService.Item saved = SongDownloads.existing(this, task.track);
            boolean reused = saved != null;
            if (saved == null) {
                if (audio == null) audio = transfer(task);
                if (!task.beginSave()) { main.post(() -> finish(task, null, "已取消")); return; }
                task.progress.finishing("正在保存到手机…");
                saved = SongDownloads.save(this, task.track, audio);
            }
            PlaybackService.Item item = saved;
            main.post(() -> finish(task, item, "", reused));
        } catch (Exception e) {
            main.post(() -> finish(task, null, DownloadSupport.reason(e)));
        } finally { if (audio != null) audio.release(); }
    }

    private void finish(Task task, PlaybackService.Item song, String reason) {
        finish(task, song, reason, false);
    }

    private void finish(Task task, PlaybackService.Item song, String reason, boolean reused) {
        if (active != task) return;
        main.removeCallbacks(tick);
        tasks.remove(task.track.key());
        active = null;
        String name = "「" + task.track.title + "」";
        if (reused && task.cancel) song = null;
        if (song == null) {
            if (!task.cancel) failures++;
            DownloadHistory.add(this, task, task.cancel ? "已取消" : "失败", task.cancel ? "" : reason);
            lastMessage = task.cancel ? "已取消" + name : name + "下载失败 · " + reason;
            if (!task.cancel && task.repair != null && task.repair == PlaylistDownloadService.get(this)) {
                task.repair.errors[task.index] = reason;
                task.repair.checkpoint(this, false);
            }
        } else {
            successes++;
            boolean repaired = task.repair != null && task.repair == PlaylistDownloadService.get(this)
                && task.repair.record(this, task.index, song, reused);
            int count = PlaylistLibrary.get(this).addDownloadedSong(task.destinations, song);
            DownloadHistory.add(this, task, repaired ? "已补回" : reused ? "已复用" : "已保存", "");
            lastMessage = repaired ? "已补回" + name : count == 0 ? "歌曲已保存，所选歌单已删除" :
                "已保存" + name + "到 " + count + " 个歌单";
        }
        DownloadHistory.save(this);
        queueRevision++;
        revision++;
        next();
    }

    private void clearQueued(String status) {
        for (Task task : tasks.values()) if (task != active) {
            task.release();
            DownloadHistory.add(this, task, status, "");
        }
        tasks.values().removeIf(t -> t != active);
    }

    @Override public void onTimeout(int startId, int type) {
        if (active != null) active.cancel = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (active != null) {
            active.cancel = true;
            clearQueued("已中断");
            tasks.remove(active.track.key());
            DownloadHistory.add(this, active, "已中断", "");
            DownloadHistory.save(this);
            queueRevision++;
            active = null;
            lastMessage = "下载被系统中断，请重新下载未完成的歌曲";
            revision++;
        }
        support.release();
        worker.shutdownNow();
        super.onDestroy();
    }
}
