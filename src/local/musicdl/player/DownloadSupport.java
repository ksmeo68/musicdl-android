package local.musicdl.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

/** Shared notification and screen-off handling for user-initiated transfers. */
final class DownloadSupport {
    static final String STOP = "local.musicdl.player.STOP_DOWNLOAD";
    static final String SINGLES = "local.musicdl.player.SONG_DOWNLOADS";
    static final String PLAYLIST = "local.musicdl.player.DOWNLOADS";
    static final String CHANNEL = "playlist-downloads";
    private final Service owner;
    private final int id;
    private final NotificationManager manager;
    private final PowerManager.WakeLock lock;

    DownloadSupport(Service owner, int id) {
        this.owner = owner;
        this.id = id;
        manager = owner.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "音乐下载", NotificationManager.IMPORTANCE_LOW));
        lock = owner.getSystemService(PowerManager.class).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "musicdl:transfer-" + id);
        lock.setReferenceCounted(false);
    }

    void awake() { lock.acquire(10 * 60 * 1000L); }
    void release() { if (lock.isHeld()) lock.release(); }

    private Notification.Builder base(String title, String text) {
        Intent intent = new Intent(owner, MainActivity.class).setAction(id == 41 ? PLAYLIST : SINGLES)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(owner, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(owner, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setColor(0xff6746ce)
            .setContentTitle(title).setContentText(text).setContentIntent(open)
            .setStyle(new Notification.BigTextStyle().bigText(text)).setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS);
    }
    Notification progress(String title, String text, int max, int done) {
        PendingIntent cancel = PendingIntent.getService(owner, id,
            new Intent(owner, owner.getClass()).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = base(title, text);
        if (max > 0 && done < max) builder.setSubText(id == 41 ? "成功 " + done + "/" + max
            : TransferProgress.percent(done, max) + "%");
        if (android.os.Build.VERSION.SDK_INT >= 31)
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return builder.setOngoing(true).setProgress(max, done, max <= 0)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止下载", cancel).build();
    }
    void update(Notification note) { manager.notify(id, note); }
    void done(String title, String text) {
        release();
        owner.stopForeground(Service.STOP_FOREGROUND_REMOVE);
        if (manager.areNotificationsEnabled()) manager.notify(id + 100, base(title, text)
            .setSmallIcon(android.R.drawable.stat_sys_download_done).setAutoCancel(true).build());
    }

    static boolean transientFailure(Exception problem) {
        return problem instanceof SocketTimeoutException || problem instanceof UnknownHostException
            || problem instanceof java.net.ConnectException || problem instanceof java.net.SocketException
            || problem instanceof java.io.EOFException;
    }
    static String reason(Exception problem) {
        if (problem instanceof SocketTimeoutException) return "连接超时，请检查网络后重试";
        if (problem instanceof UnknownHostException || problem instanceof java.net.ConnectException)
            return "无法连接音源，请检查网络后重试";
        if (problem instanceof SecurityException) return "手机没有授予文件访问权限";
        if (problem instanceof javax.net.ssl.SSLException) return "音源安全连接失败，请稍后重试";
        String msg = problem.getMessage();
        if (problem instanceof IOException && msg != null && msg.matches(".*[一-鿿].*")
                && !msg.contains("://") && !msg.contains("/storage/")) return SharedPlaylist.clean(msg, 90);
        return "来源暂不可用，请重试或手动选择版本";
    }
}
