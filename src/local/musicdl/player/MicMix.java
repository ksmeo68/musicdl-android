package local.musicdl.player;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.Toast;
import rikka.shizuku.Shizuku;

/** Session lifetime is tied to the playback service, never restored on launch. */
final class MicMix {
    static final String STOP = "local.musicdl.player.MIX_STOP";
    private static final int NOTICE = 818;
    private static final String CHANNEL = "musicdl_live_mix";
    private final PlaybackService player;
    private final NotificationManager notices;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private Session session;
    String status = "";
    int voice, music;

    MicMix(PlaybackService player) {
        this.player = player;
        notices = player.getSystemService(NotificationManager.class);
        prefs = player.getSharedPreferences("mic-mix", Context.MODE_PRIVATE);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, "麦克风混音", NotificationManager.IMPORTANCE_LOW));
    }

    boolean allowed() {
        return player.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && notices.areNotificationsEnabled()
                && notices.getNotificationChannel(CHANNEL).getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    int level() { return prefs.getInt("level", 20); }
    void level(int value) {
        prefs.edit().putInt("level", Math.max(0, Math.min(100, value))).apply();
    }
    String target() { return prefs.getString("target", "com.tencent.mm"); }
    void select(String pkg) { if (!active()) prefs.edit().putString("target", pkg).apply(); }
    boolean active() { return session != null; }
    boolean routed() { return active() && session.ready; }

    void start(String name, int uid) {
        if (active() || !allowed() || !player.playing()) return;
        status = "连接 Shizuku…";
        session = new Session(name, uid);
        try {
            if (Shizuku.getUid() != 2000) {
                stop("请通过 USB 或无线调试启动 Shizuku。");
                return;
            }
            session.notifyUser();
            main.postDelayed(session.timeout, 10000);
            Shizuku.bindUserService(session.args, session);
        } catch (RuntimeException error) { stop("无法启动，请检查 Shizuku 授权。"); }
    }

    void stop(String message) {
        Session old = session;
        if (old == null) return;
        session = null;
        voice = music = 0;
        main.removeCallbacksAndMessages(null);
        if (old.remote != null) {
            Parcel data = Parcel.obtain();
            try { old.remote.transact(MixBridge.END, data, null, IBinder.FLAG_ONEWAY); }
            catch (Exception ignored) {} finally { data.recycle(); }
        }
        try { Shizuku.unbindUserService(old.args, old, true); } catch (RuntimeException ignored) {}
        notices.cancel(NOTICE);
        status = message;
        if (!message.isEmpty()) Toast.makeText(player, message, Toast.LENGTH_LONG).show();
        if (old.ready) player.endMix();
    }

    private final class Session implements ServiceConnection, Runnable {
        final Shizuku.UserServiceArgs args = new Shizuku.UserServiceArgs(new ComponentName(player, MixBridge.class))
                .daemon(false).processNameSuffix("micmix").version(33);
        final Runnable timeout = () -> { if (session == this) stop("混音连接超时，已停止。"); };
        final IBinder life = new Binder();
        final long expiry = SystemClock.elapsedRealtime() + 7200000L;
        final String label;
        final int uid;
        IBinder remote;
        boolean ready, sent;
        Session(String label, int uid) { this.label = label; this.uid = uid; }

        void notifyUser() {
            PendingIntent off = PendingIntent.getService(player, NOTICE,
                    new Intent(player, PlaybackService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
            PendingIntent open = PendingIntent.getActivity(player, NOTICE,
                    new Intent(player, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
            notices.notify(NOTICE, new Notification.Builder(player, CHANNEL)
                    .setSmallIcon(R.drawable.ic_app).setContentTitle("麦克风混音 · " + label)
                    .setContentText(ready ? "正在传送人声和音乐，点此返回播放器" : "正在连接，随时可停止")
                    .setContentIntent(open).setDeleteIntent(off).setOngoing(true).setOnlyAlertOnce(true)
                    .addAction(new Notification.Action.Builder(null, "停止混音", off).build()).build());
        }

        public void onServiceConnected(ComponentName name, IBinder binder) {
            main.post(() -> {
                if (session != this || remote != null) return;
                remote = binder;
                run();
            });
        }

        public void onServiceDisconnected(ComponentName name) {
            main.post(() -> { if (session == this) stop("Shizuku 连接中断，已停止混音。"); });
        }

        public void run() {
            if (session != this) return;
            if (SystemClock.elapsedRealtime() >= expiry) { stop("已满两小时，混音自动关闭。"); return; }
            Parcel data = Parcel.obtain(), out = Parcel.obtain();
            try {
                if (!allowed() || !Shizuku.pingBinder() || Shizuku.checkSelfPermission() != 0) {
                    stop("混音授权已失效。");
                    return;
                }
                data.writeInt(player.playing() ? level() : 0);
                if (!sent) {
                    data.writeString(target());
                    data.writeInt(uid);
                    data.writeStrongBinder(life);
                }
                if (!remote.transact(sent ? MixBridge.POLL : MixBridge.BEGIN, data, out, 0))
                    throw new RemoteException();
                sent = true;
                out.readException();
                String state = out.readString();
                if (state.startsWith("!")) { stop(state.substring(1)); return; }
                voice = out.readInt();
                music = out.readInt();
                if (state.isEmpty() && !ready) {
                    main.removeCallbacks(timeout);
                    ready = true;
                    player.beginMix();
                    notifyUser();
                }
                status = ready ? "路由已开启 · " + label + "（请对方确认声音）" : state;
                main.postDelayed(this, 200);
            } catch (Exception e) { stop("麦克风混音连接失败。"); }
            finally { data.recycle(); out.recycle(); }
        }
    }
}
