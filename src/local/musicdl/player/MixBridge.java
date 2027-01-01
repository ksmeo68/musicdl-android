package local.musicdl.player;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.os.*;
import android.util.Log;

/** Short-lived Shizuku UserService. No files, networking or raw audio over Binder. */
public final class MixBridge extends Binder {
    static final int BEGIN = FIRST_CALL_TRANSACTION, POLL = BEGIN + 1, END = BEGIN + 2;
    private static final int DESTROY = 16777114;
    private final Context context;
    private final int owner;
    private volatile boolean started, stop;
    private volatile int volume, voicePeak, musicPeak, mode;
    private volatile int applied = -1;
    private volatile String status = "准备麦克风…";
    private volatile long heartbeat = SystemClock.elapsedRealtime();
    private volatile long progress = heartbeat;

    public MixBridge(Context context) throws Exception {
        this.context = context;
        owner = context.getPackageManager().getApplicationInfo("local.musicdl.player", 0).uid;
        // If the client disappears or a vendor driver blocks, process death drops the OS policy.
        Thread watchdog = new Thread(() -> {
            while (true) {
                SystemClock.sleep(500);
                long now = SystemClock.elapsedRealtime();
                if (now - heartbeat > 8000 || now - progress > 10000) System.exit(0);
            }
        }, "mix-watch");
        watchdog.start();
    }

    @Override protected synchronized boolean onTransact(int code, Parcel in, Parcel out, int flags)
            throws RemoteException {
        int caller = getCallingUid();
        if (code == DESTROY && (caller == owner || caller == android.os.Process.myUid())) {
            stop = true;
            progress = 0;
            return true;
        }
        if (caller != owner) throw new SecurityException("Wrong owner");
        if (code == END) { stop = true; return true; }
        if (code != BEGIN && code != POLL) return super.onTransact(code, in, out, flags);
        volume = Math.max(0, Math.min(100, in.readInt()));
        mode = MixMode.valid(in.readInt());
        heartbeat = SystemClock.elapsedRealtime();
        if (code == BEGIN) {
            if (started || stop) throw new IllegalStateException("Already in use");
            started = true;
            String app = in.readString();
            int uid = in.readInt();
            IBinder life = in.readStrongBinder();
            life.linkToDeath(() -> stop = true, 0);
            new Thread(() -> runMix(app, uid), "musicdl-mix").start();
        }
        out.writeNoException();
        out.writeString(status);
        out.writeInt(voicePeak);
        out.writeInt(musicPeak);
        out.writeInt(applied);
        voicePeak = musicPeak = 0;
        return true;
    }

    private void runMix(String app, int uid) {
        MixRoute route = null;
        String step = "检查目标应用";
        try {
            if (android.os.Process.myUid() != 2000) {
                status = "!请用 USB 或无线调试启动 Shizuku";
                return;
            }
            ApplicationInfo target = context.getPackageManager().getApplicationInfo(app, 0);
            if (target.uid != uid || uid < 10000 || uid == owner ||
                    context.getPackageManager().getPackagesForUid(uid).length != 1) {
                throw new SecurityException("Invalid target");
            }
            if (stop) return;
            step = "初始化音频";
            route = new MixRoute(context, app);
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            route.open(owner, uid);
            int ticks = 0;
            while (!stop && SystemClock.elapsedRealtime() - heartbeat < 6000) {
                int selected = mode;
                route.select(owner, selected);
                int peaks = route.pump(volume, ticks++ % 25 == 0);
                applied = selected;
                voicePeak = Math.max(voicePeak, peaks >>> 16);
                musicPeak = Math.max(musicPeak, peaks & 65535);
                progress = SystemClock.elapsedRealtime();
                status = "";
            }
            if (!stop) status = "!混音连接超时，已停止。";
        } catch (Exception | LinkageError e) {
            Log.w("MusicMix", "Audio route unavailable", e);
            Throwable cause = e;
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            status = "!" + (route == null ? step : route.stage) + "失败 · " + cause.getClass().getSimpleName();
        } finally {
            if (route != null) route.close();
        }
    }
}
