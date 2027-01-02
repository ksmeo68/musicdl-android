package local.musicdl.player;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import java.io.IOException;

/** One user-approved playback sample. Never creates a display or opens a microphone. */
public final class RecognitionService extends Service {
    static final int READY = 1, ERROR = 2;
    private static final String CHANNEL = "recognition";
    private static final int NOTICE = 6109;
    private ResultReceiver receiver;
    private volatile boolean closed;
    private MediaProjection projection;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final MediaProjection.Callback revoked = new MediaProjection.Callback() {
        @Override public void onStop() { fail("系统已停止内录。"); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || "cancel".equals(intent.getAction())) {
            fail("已取消识曲。");
            return START_NOT_STICKY;
        }
        ResultReceiver next = intent.getParcelableExtra("receiver");
        if (receiver != null || closed) {
            if (next != null) next.send(ERROR, error("上一段内录正在结束，请重试。"));
            if (closed) stopSelf();
            return START_NOT_STICKY;
        }
        receiver = next;
        try {
            getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "听歌识曲", NotificationManager.IMPORTANCE_LOW));
            PendingIntent cancel = PendingIntent.getService(this, NOTICE,
                new Intent(this, RecognitionService.class).setAction("cancel"), PendingIntent.FLAG_IMMUTABLE);
            Notification notice = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("正在识别手机声音")
                .setContentText("只采集播放声音，约 9 秒后结束").setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, NOTICE,
                    new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE))
                .addAction(new Notification.Action.Builder(null, "取消", cancel).build()).build();
            startForeground(NOTICE, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            Intent grant = intent.getParcelableExtra("grant");
            if (receiver == null || grant == null) throw new IllegalArgumentException();
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, grant);
            if (projection == null) throw new IllegalStateException();
            projection.registerCallback(revoked, main);
            MediaProjection active = projection;
            new Thread(() -> capture(active), "recognize-playback").start();
            main.postDelayed(() -> fail("手机内录超时，请重试。"), 16000);
        } catch (RuntimeException e) {
            fail("无法启动手机内录，请重新授权。");
        }
        return START_NOT_STICKY;
    }

    private void capture(MediaProjection active) {
        try {
            short[] samples = SongRecognition.capture(active, null, () -> closed);
            main.post(() -> {
                if (closed) return;
                releaseProjection();
                stopForeground(STOP_FOREGROUND_REMOVE);
            });
            AudioFingerprint.Signature signature = new AudioFingerprint().create(samples, () -> closed);
            Bundle data = new Bundle();
            if (signature != null) {
                data.putString("uri", signature.uri);
                data.putInt("ms", signature.milliseconds);
            }
            main.post(() -> finish(READY, data));
        } catch (IOException e) {
            main.post(() -> fail(e.getMessage()));
        } catch (RuntimeException e) {
            main.post(() -> fail("手机内录失败，请检查系统授权。"));
        }
    }

    private static Bundle error(String message) {
        Bundle data = new Bundle();
        data.putString("error", message);
        return data;
    }
    private void fail(String message) { finish(ERROR, error(message)); }
    private void finish(int code, Bundle data) {
        if (closed) return;
        closed = true;
        releaseProjection();
        if (receiver != null) receiver.send(code, data);
        stopSelf();
    }
    private void releaseProjection() {
        MediaProjection active = projection;
        projection = null;
        if (active == null) return;
        active.unregisterCallback(revoked);
        try { active.stop(); } catch (RuntimeException ignored) {}
    }
    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (!closed && receiver != null) receiver.send(ERROR, error("手机内录已结束。"));
        closed = true;
        releaseProjection();
        super.onDestroy();
    }
}
