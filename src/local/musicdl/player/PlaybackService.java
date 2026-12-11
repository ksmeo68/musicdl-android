package local.musicdl.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Binder;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.io.File;
import java.io.FileInputStream;

public class PlaybackService extends Service {
    private static final String CHANNEL = "musicdl_playback";
    private static final String TOGGLE = "local.musicdl.player.TOGGLE";
    private static final String NEXT = "local.musicdl.player.NEXT";
    private static final String PREVIOUS = "local.musicdl.player.PREVIOUS";
    private static final String CLOSE = "local.musicdl.player.CLOSE";
    private static final int NOTIFICATION = 27;
    private static final AudioAttributes AUDIO = new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();

    static final class Item {
        final String uri;
        final String title;
        final String subtitle;
        final String speedKey;
        Item(String uri, String title, String subtitle) { this(uri, title, subtitle, "local:" + uri); }
        Item(String uri, String title, String subtitle, String speedKey) {
            this.uri = uri; this.title = title; this.subtitle = subtitle; this.speedKey = speedKey;
        }
    }

    final class PlayerBinder extends Binder {
        PlaybackService service() { return PlaybackService.this; }
    }

    private final PlayerBinder binder = new PlayerBinder();
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaSession session;
    private AudioManager audioManager;
    private AudioFocusRequest focus;
    private MediaPlayer player;
    private List<Item> queue = Collections.emptyList();
    private final PlaybackOrder order = new PlaybackOrder();
    private Item current;
    private boolean ready;
    private String status = "";

    @Override public void onCreate() {
        super.onCreate();
        String savedMode = getSharedPreferences("playback", MODE_PRIVATE)
            .getString("mode", PlaybackOrder.Mode.SEQUENTIAL.name());
        try { order.mode(PlaybackOrder.Mode.valueOf(savedMode)); }
        catch (IllegalArgumentException ignored) {}
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "音乐播放", NotificationManager.IMPORTANCE_LOW));
        audioManager = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AUDIO)
            .setOnAudioFocusChangeListener(change -> {
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                    pause();
            }).build();
        session = new MediaSession(this, "musicdl");
        session.setFlags(MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS | MediaSession.FLAG_HANDLES_MEDIA_BUTTONS);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSeekTo(long pos) { seek((int) pos); }
            @Override public void onSkipToNext() { next(true); }
            @Override public void onSkipToPrevious() { next(false); }
            @Override public void onStop() { close(); }
        });
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null ? null : intent.getAction();
        if (TOGGLE.equals(action)) toggle();
        else if (NEXT.equals(action)) next(true);
        else if (PREVIOUS.equals(action)) next(false);
        else if (CLOSE.equals(action)) close();
        return START_NOT_STICKY;
    }

    void playLocal(List<Item> items, int index) {
        if (index < 0 || index >= items.size()) return;
        queue = new ArrayList<>(items);
        order.reset(queue.size(), index);
        startItem(queue.get(index), null);
    }

    void removeLocalTracks(Set<String> deleted) {
        if (current == null || queue.isEmpty()) return;
        if (deleted.contains(current.uri)) {
            close();
        } else if (queue.removeIf(item -> deleted.contains(item.uri))) {
            order.reset(queue.size(), queue.indexOf(current));
        }
    }

    void pauseForPreview() { pause(); }

    void playPreview(MusicSources.Track track, File file, String subtitle) {
        queue = Collections.emptyList();
        order.reset(0, -1);
        startItem(new Item("", track.title, subtitle, track.key()), file);
    }

    private void startItem(Item item, File preview) {
        releasePlayer();
        current = item;
        status = "正在打开音频…";
        session.setActive(true);
        startForeground(NOTIFICATION, notification());
        MediaPlayer opening = new MediaPlayer();
        player = opening;
        try {
            opening.setAudioAttributes(AUDIO);
            if (preview == null) {
                opening.setDataSource(this, Uri.parse(item.uri));
            } else {
                try (FileInputStream input = new FileInputStream(preview)) {
                    opening.setDataSource(input.getFD());
                }
            }
            opening.setOnPreparedListener(prepared -> {
                if (prepared != player) return;
                ready = true;
                prepared.setLooping(order.mode() == PlaybackOrder.Mode.REPEAT_ONE);
                resume();
            });
            opening.setOnErrorListener((failed, what, extra) -> {
                if (failed == player) playbackError("手机播放器无法打开这条音轨，请换一条结果。");
                return true;
            });
            opening.setOnCompletionListener(completed -> {
                if (completed != player) return;
                int next = order.completed();
                if (next >= 0) startItem(queue.get(next), null);
                else {
                    audioManager.abandonAudioFocusRequest(focus);
                    status = "播放结束";
                    updateSession();
                }
            });
            opening.prepareAsync();
            main.postDelayed(() -> {
                if (opening == player && !ready) playbackError("手机播放器打开音频超时。");
            }, 12000);
            updateSession();
        } catch (Exception exception) {
            playbackError("音频已取得，但手机播放器无法打开。");
        }
    }

    private void playbackError(String message) {
        releasePlayer();
        audioManager.abandonAudioFocusRequest(focus);
        status = message;
        updateSession();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    void toggle() { if (playing()) pause(); else resume(); }
    private void resume() {
        if (!ready || player == null) return;
        startForeground(NOTIFICATION, notification());
        if (audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status = "音频正被其他应用占用。";
            updateSession();
            return;
        }
        try { player.start(); applySpeed(); status = ""; }
        catch (IllegalStateException error) { playbackError("手机播放器没有开始播放，请再试一次。"); return; }
        updateSession();
    }

    private void pause() {
        if (ready && player != null) {
            try { if (player.isPlaying()) player.pause(); } catch (IllegalStateException ignored) {}
            audioManager.abandonAudioFocusRequest(focus);
            updateSession();
        }
    }

    void seek(int position) {
        if (ready && player != null) {
            try { player.seekTo(position); updateSession(); } catch (IllegalStateException ignored) {}
        }
    }

    void next(boolean forward) {
        int index = order.skip(forward);
        if (index >= 0) startItem(queue.get(index), null);
    }

    boolean canSkip(boolean forward) { return order.canSkip(forward); }
    boolean canPlay() { return ready && player != null; }

    PlaybackOrder.Mode mode() { return order.mode(); }

    void setMode(PlaybackOrder.Mode mode) {
        if (mode == order.mode()) return;
        order.mode(mode);
        getSharedPreferences("playback", MODE_PRIVATE).edit().putString("mode", mode.name()).apply();
        if (ready && player != null) player.setLooping(mode == PlaybackOrder.Mode.REPEAT_ONE);
    }

    float speed() {
        return current == null ? 1f : getSharedPreferences("track-speeds", MODE_PRIVATE).getFloat(current.speedKey, 1f);
    }

    void saveSpeed(float speed) {
        if (current == null || !Float.isFinite(speed) || speed < .5f || speed > 2f) return;
        getSharedPreferences("track-speeds", MODE_PRIVATE).edit().putFloat(current.speedKey, speed).apply();
        if (playing()) applySpeed();
        updateSession();
    }

    private void applySpeed() {
        if (player == null) return;
        try {
            player.setPlaybackParams(new PlaybackParams().allowDefaults().setSpeed(speed()).setPitch(1f));
        } catch (IllegalArgumentException | IllegalStateException ignored) {}
    }

    Item current() { return current; }
    String status() {
        if (status.isEmpty() && playing() && audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0)
            return "媒体音量为 0，可以按手机音量键调高。";
        return status;
    }
    boolean playing() {
        try { return ready && player != null && player.isPlaying(); }
        catch (IllegalStateException ignored) { return false; }
    }
    int position() {
        try { return ready && player != null ? player.getCurrentPosition() : 0; }
        catch (IllegalStateException ignored) { return 0; }
    }
    int duration() {
        try { return ready && player != null ? Math.max(0, player.getDuration()) : 0; }
        catch (IllegalStateException ignored) { return 0; }
    }

    private void updateSession() {
        if (current == null) return;
        int playerState = !ready ? PlaybackState.STATE_BUFFERING
            : playing() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        if (!ready && player == null) playerState = PlaybackState.STATE_ERROR;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, current.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, current.subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration()).build());
        session.setPlaybackState(new PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
            PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS |
            PlaybackState.ACTION_STOP).setState(playerState, position(), playing() ? speed() : 0f, SystemClock.elapsedRealtime()).build());
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
    }

    private PendingIntent action(String name, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PlaybackService.class).setAction(name),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setContentTitle(current == null ? "musicdl 音乐" : current.title)
            .setContentText(current == null ? "" : current.subtitle).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(open).setDeleteIntent(action(CLOSE, 5)).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "上一首", action(PREVIOUS, 2))
            .addAction(playing() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing() ? "暂停" : "播放", action(TOGGLE, 3))
            .addAction(android.R.drawable.ic_media_next, "下一首", action(NEXT, 4))
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
            .build();
    }

    private void releasePlayer() {
        ready = false;
        if (player != null) { player.release(); player = null; }
    }

    private void close() {
        releasePlayer();
        queue = Collections.emptyList();
        order.reset(0, -1);
        audioManager.abandonAudioFocusRequest(focus);
        current = null;
        session.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        audioManager.abandonAudioFocusRequest(focus);
        session.release();
        super.onDestroy();
    }
}





