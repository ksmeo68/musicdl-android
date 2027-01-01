package local.musicdl.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.ContentUris;
import android.database.Cursor;
import android.provider.MediaStore;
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
import java.io.FileInputStream;

public class PlaybackService extends Service {
    private static final String CHANNEL = "musicdl_playback";
    private static final String TOGGLE = "local.musicdl.player.TOGGLE";
    private static final String NEXT = "local.musicdl.player.NEXT";
    private static final String PREVIOUS = "local.musicdl.player.PREVIOUS";
    private static final String CLOSE = "local.musicdl.player.CLOSE";
    private static final int NOTIFICATION = 27;
    // The two sliders use integer hundredths. One tick is 1% or 0.01x.
    static final int MAX_VOLUME = 300;
    static final int MIN_SPEED = 10;
    static final int MAX_SPEED = 400;
    private static final String SPEED_UNSUPPORTED = "当前设备不支持已保存的倍速，请重新调整。";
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
    MicMix mix;
    void beginMix() { audioManager.abandonAudioFocusRequest(focus); }
    void endMix() {
        if (playing() && audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) pause();
    }
    private MediaPlayer player;
    private android.media.audiofx.LoudnessEnhancer boost;
    private float appliedSpeed = 1f;
    private List<Item> queue = Collections.emptyList();
    private String playlistId = "";
    String playlistId() { return playlistId; }
    private final PlaybackOrder order = new PlaybackOrder();
    private Item current;
    private boolean ready;
    private String status = "";
    private int initialPosition;
    private boolean resumeAfterRestore;
    private boolean bookmarkDirty;
    private long lastCheckpoint;
    private long sleepDeadline;
    private boolean sleepAtEnd;
    private boolean pausedByTimer;
    private final Runnable sleepTick = new Runnable() {
        @Override public void run() {
            if (sleepDeadline == 0) return;
            long remaining = sleepDeadline - SystemClock.elapsedRealtime();
            if (remaining > 0) {
                main.postDelayed(this, Math.min(remaining, 1000L));
                return;
            }
            sleepDeadline = 0;
            if (finishTrackOnTimeout() && playing()) {
                sleepAtEnd = true;
                // Let the current pass end normally, including in repeat-one mode.
                player.setLooping(false);
                return;
            }
            pauseForTimer();
        }
    };

    boolean finishTrackOnTimeout() {
        return getSharedPreferences("playback", MODE_PRIVATE).getBoolean("finish-track-on-timeout", true);
    }

    void setFinishTrackOnTimeout(boolean enabled) {
        getSharedPreferences("playback", MODE_PRIVATE).edit().putBoolean("finish-track-on-timeout", enabled).apply();
        if (!enabled && sleepAtEnd) {
            sleep(0);
            pauseForTimer();
        }
    }

    private void pauseForTimer() {
        // A completion callback may already be queued when the timer pauses at the boundary.
        pausedByTimer = true;
        resumeAfterRestore = false;
        mix.stop("");
        status = "定时已结束";
        pause();
    }

    // Replacing or cancelling a timer also clears a pending end-of-track stop.
    void sleep(int minutes) {
        main.removeCallbacks(sleepTick);
        sleepAtEnd = false;
        sleepDeadline = minutes > 0 ? SystemClock.elapsedRealtime() + minutes * 60000L : 0;
        if (sleepDeadline != 0) main.post(sleepTick);
        if (ready && player != null) player.setLooping(loopTrack());
    }

    private boolean loopTrack() { return !sleepAtEnd && order.mode() == PlaybackOrder.Mode.REPEAT_ONE; }

    String sleepLabel() {
        if (sleepAtEnd) return "播完后停";
        if (sleepDeadline == 0) return "";
        long seconds = Math.max(0L, sleepDeadline - SystemClock.elapsedRealtime() + 999L) / 1000L;
        return String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }
    private final Runnable widgetTick = new Runnable() {
        @Override public void run() {
            if (!playing()) return;
            if (SystemClock.elapsedRealtime() - lastCheckpoint >= 5000) checkpoint();
            updateWidget();
            main.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        mix = new MicMix(this);
        String savedMode = getSharedPreferences("playback", MODE_PRIVATE)
            .getString("mode", PlaybackOrder.Mode.SEQUENTIAL.name());
        try { order.mode(PlaybackOrder.Mode.valueOf(savedMode)); }
        catch (IllegalArgumentException ignored) {}
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel(CHANNEL, "音乐播放", NotificationManager.IMPORTANCE_LOW));
        audioManager = getSystemService(AudioManager.class);
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AUDIO)
            .setOnAudioFocusChangeListener(change -> {
                if (!mix.routed() && (change == AudioManager.AUDIOFOCUS_LOSS
                        || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)) pause();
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
        if (PlaybackWidget.CONTROL.equals(action)) {
            // The PendingIntent is sent by a user tap in the launcher, including cold starts.
            startForeground(NOTIFICATION, notification());
            widgetCommand(intent.getIntExtra(PlaybackWidget.COMMAND, PlaybackWidget.PLAY));
        } else if (TOGGLE.equals(action)) toggle();
        else if (NEXT.equals(action)) next(true);
        else if (PREVIOUS.equals(action)) next(false);
        else if (CLOSE.equals(action)) close();
        else if (MicMix.STOP.equals(action)) mix.stop("");
        return START_NOT_STICKY;
    }

    private void widgetCommand(int command) {
        if (ready) {
            if (command == PlaybackWidget.PLAY) toggle();
            else if (command == PlaybackWidget.PREV) next(false);
            else if (command == PlaybackWidget.NEXT) next(true);
            else if (command >= PlaybackWidget.SEEK && command <= PlaybackWidget.SEEK + 100) {
                seek((int) ((long) duration() * (command - PlaybackWidget.SEEK) / 100));
            }
            return;
        }
        if (player != null) return; // Already preparing a track.
        PlaybackBookmark saved = PlaybackBookmark.read(this);
        if (saved.index < 0 && command == PlaybackWidget.PLAY) {
            List<Item> local = availableMusic();
            if (!local.isEmpty()) {
                playLocal(local, 0);
                return;
            }
        }
        if (saved.index < 0) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            PlaybackWidget.show(this, new PlaybackWidget.Snapshot("", "轻点歌名，选择本地音乐", 0, 0, false));
            return;
        }
        playlistId = saved.playlistId;
        queue = new ArrayList<>(saved.items);
        order.reset(queue.size(), saved.index);
        int index = saved.index;
        int restore = saved.position;
        boolean autoPlay = true;
        if (command == PlaybackWidget.PREV || command == PlaybackWidget.NEXT) {
            int other = order.skip(command == PlaybackWidget.NEXT);
            if (other >= 0) { index = other; restore = 0; }
        } else if (command >= PlaybackWidget.SEEK && command <= PlaybackWidget.SEEK + 100) {
            restore = (int) ((long) saved.duration * (command - PlaybackWidget.SEEK) / 100);
            autoPlay = false;
        }
        openItem(queue.get(index), null, restore, autoPlay);
    }

    private List<Item> availableMusic() {
        Uri audio = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        String[] columns = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.RELATIVE_PATH};
        List<Item> local = new ArrayList<>(), car = new ArrayList<>();
        try (Cursor cursor = getContentResolver().query(audio, columns, null, null,
                MediaStore.Audio.Media.DISPLAY_NAME + " COLLATE NOCASE")) {
            while (cursor != null && cursor.moveToNext()) {
                String title = cursor.getString(1);
                String folder = cursor.getString(3);
                if (title == null || folder == null || !folder.startsWith("Music/")) continue;
                Item item = new Item(ContentUris.withAppendedId(audio, cursor.getLong(0)).toString(),
                    title.replaceFirst("\\.[A-Za-z0-9]{2,5}$", ""), cursor.getString(2));
                if (folder.equals("Music/车载音乐/")) car.add(item);
                local.add(item);
            }
        } catch (RuntimeException ignored) {}
        return car.isEmpty() ? local : car;
    }

    void playLocal(List<Item> items, int index) {
        playFrom(items, index, "");
    }

    void playFrom(List<Item> items, int index, String origin) {
        if (index < 0 || index >= items.size()) return;
        playlistId = origin;
        queue = new ArrayList<>(items);
        order.reset(queue.size(), index);
        startItem(queue.get(index), null);
    }

    List<Item> queueSnapshot() {
        List<Item> items = new ArrayList<>();
        for (int at : order.displayOrder()) items.add(queue.get(at));
        return items;
    }

    void jumpTo(Item song) {
        int at = queue.indexOf(song);
        if (at < 0) return;
        order.select(at);
        startItem(song, null);
    }

    boolean putNext(Item song) {
        if (queue.isEmpty() || current == null || song.uri.equals(current.uri)) return false;
        queue.removeIf(item -> item.uri.equals(song.uri));
        int at = queue.indexOf(current);
        queue.add(at + 1, song);
        if (mode() == PlaybackOrder.Mode.REPEAT_ONE) setMode(PlaybackOrder.Mode.SEQUENTIAL);
        order.reset(queue.size(), at);
        order.preferNext(at + 1);
        bookmarkDirty = true;
        checkpoint();
        return true;
    }

    void dequeue(Item song) {
        if (current == song || queue.isEmpty() || !queue.remove(song)) return;
        order.reset(queue.size(), queue.indexOf(current));
        bookmarkDirty = true;
        checkpoint();
    }

    void removeLocalTracks(Set<String> deleted) {
        if (current == null || queue.isEmpty()) return;
        if (deleted.contains(current.uri)) {
            close();
            PlaybackBookmark.clear(this);
            PlaybackWidget.reset(this);
        } else if (queue.removeIf(item -> deleted.contains(item.uri))) {
            order.reset(queue.size(), queue.indexOf(current));
            bookmarkDirty = true;
            checkpoint();
        }
    }

    void pauseForPreview() { pause(); }

    void playPreview(MusicSources.Track track, PreviewAudio audio, String subtitle) {
        checkpoint();
        playlistId = "";
        queue = Collections.emptyList();
        order.reset(0, -1);
        startItem(new Item("", track.title, subtitle, track.key()), audio);
    }

    private void startItem(Item item, PreviewAudio preview) { openItem(item, preview, 0, true); }

    private void openItem(Item item, PreviewAudio preview, int offset, boolean autoPlay) {
        openItem(item, preview, offset, autoPlay, 0);
    }

    private void openItem(Item item, PreviewAudio preview, int offset, boolean autoPlay, int route) {
        if (sleepAtEnd && item != current) sleep(0);
        pausedByTimer = false;
        main.removeCallbacks(widgetTick);
        releasePlayer();
        initialPosition = offset;
        resumeAfterRestore = autoPlay;
        bookmarkDirty = preview == null;
        current = item;
        status = "正在打开音频…";
        session.setActive(true);
        startForeground(NOTIFICATION, notification());
        MediaPlayer opening = new MediaPlayer();
        player = opening;
        boolean online = preview != null && preview.file == null;
        Runnable unavailable = () -> {
            if (player != opening) return;
            if (online && !ready && route + 1 < Math.min(3, preview.media.urls.size())) {
                openItem(item, preview, offset, resumeAfterRestore, route + 1);
                return;
            }
            playbackError(online ? "酷狗试听连接失败，请重新试听或点右侧链接打开酷狗。"
                : "手机播放器无法打开这条音轨，请换一条结果。");
        };
        try {
            opening.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK);
            opening.setAudioAttributes(AUDIO);
            if (preview == null) {
                opening.setDataSource(this, Uri.parse(item.uri));
            } else if (online) {
                opening.setDataSource(this, Uri.parse(preview.media.urls.get(route)), preview.media.headers);
            } else {
                try (FileInputStream input = new FileInputStream(preview.file)) {
                    opening.setDataSource(input.getFD());
                }
            }
            opening.setOnPreparedListener(prepared -> {
                if (prepared != player) return;
                ready = true;
                prepared.setLooping(loopTrack());
                applyVolume(volume());
                if (initialPosition > 0 && initialPosition < duration()) {
                    prepared.seekTo(initialPosition, MediaPlayer.SEEK_CLOSEST);
                } else {
                    initialPosition = 0;
                    if (resumeAfterRestore) resume(); else updateSession();
                }
            });
            opening.setOnSeekCompleteListener(shifted -> {
                if (shifted != player || !ready) return;
                if (initialPosition > 0) {
                    initialPosition = 0;
                    if (resumeAfterRestore) { resume(); return; }
                }
                updateSession();
            });
            opening.setOnErrorListener((failed, what, extra) -> {
                if (failed == player) unavailable.run();
                return true;
            });
            opening.setOnCompletionListener(completed -> {
                if (completed != player || pausedByTimer) return;
                if (sleepAtEnd || (sleepDeadline != 0 && SystemClock.elapsedRealtime() >= sleepDeadline)) {
                    sleep(0);
                    mix.stop("");
                    status = "播放结束";
                    audioManager.abandonAudioFocusRequest(focus);
                    updateSession();
                    return;
                }
                int next = order.completed();
                if (next >= 0) startItem(queue.get(next), null);
                else {
                    if (mix.mode == MixMode.PLAYER) mix.stop("");
                    audioManager.abandonAudioFocusRequest(focus);
                    status = "播放结束";
                    updateSession();
                }
            });
            opening.prepareAsync();
            main.postDelayed(() -> {
                if (opening == player && !ready) {
                    if (online) unavailable.run();
                    else playbackError("手机播放器打开音频超时。");
                }
            }, 12000);
            updateSession();
        } catch (Exception exception) {
            if (online) unavailable.run();
            else playbackError("音频已取得，但手机播放器无法打开。");
        }
    }

    private void playbackError(String message) {
        mix.stop("");
        sleepAtEnd = false;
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
        if (!mix.routed() && audioManager.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            status = "音频正被其他应用占用。";
            updateSession();
            return;
        }
        try {
            player.start();
            pausedByTimer = false;
            status = "";
            if (!applySpeed(speed())) {
                applySpeed(1f);
                status = SPEED_UNSUPPORTED;
            }
        }
        catch (IllegalStateException error) { playbackError("手机播放器没有开始播放，请再试一次。"); return; }
        ListeningLibrary.get(this).remember(current);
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
            try { player.seekTo(Math.max(0, Math.min(position, duration())), MediaPlayer.SEEK_CLOSEST); }
            catch (IllegalStateException ignored) {}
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
        if (ready && player != null) player.setLooping(loopTrack());
    }

    int volume() {
        return current == null ? 100 : getSharedPreferences("track-volume", MODE_PRIVATE)
            .getInt(current.speedKey, 100);
    }

    boolean canBoost() {
        if (!canPlay()) return false;
        try {
            if (boost == null) boost = new android.media.audiofx.LoudnessEnhancer(player.getAudioSessionId());
            return boost.hasControl();
        } catch (RuntimeException unsupported) { return false; }
    }

    boolean applyVolume(int value) {
        if (!canPlay() || value < 0 || value > MAX_VOLUME) return false;
        float level = Math.min(value, 100) / 100f;
        try {
            player.setVolume(level, level);
            if (value > 100) {
                if (!canBoost()) return false;
                boost.setTargetGain((int)Math.round(2000 * Math.log10(value / 100.0)));
                return boost.setEnabled(true) == android.media.audiofx.AudioEffect.SUCCESS;
            }
            if (boost != null) boost.setEnabled(false);
            return true;
        } catch (RuntimeException unavailable) { return false; }
    }

    float speed() {
        return current == null ? 1f : getSharedPreferences("track-speeds", MODE_PRIVATE).getFloat(current.speedKey, 1f);
    }

    boolean saveSpeed(int ticks) {
        if (current == null || ticks < MIN_SPEED || ticks > MAX_SPEED) return false;
        float value = ticks / 100f;
        if (playing() && !applySpeed(value)) return false;
        getSharedPreferences("track-speeds", MODE_PRIVATE).edit().putFloat(current.speedKey, value).apply();
        if (SPEED_UNSUPPORTED.equals(status)) status = "";
        updateSession();
        return true;
    }

    boolean previewSpeed(int ticks) {
        // Non-zero PlaybackParams would resume a paused MediaPlayer.
        if (ticks < MIN_SPEED || ticks > MAX_SPEED) return false;
        return !playing() || applySpeed(ticks / 100f);
    }

    private boolean applySpeed(float value) {
        if (!canPlay() || !Float.isFinite(value) || value < MIN_SPEED / 100f || value > MAX_SPEED / 100f)
            return false;
        try {
            PlaybackParams params = new PlaybackParams().allowDefaults().setSpeed(value).setPitch(1f)
                .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_FAIL);
            player.setPlaybackParams(params);
            float actual = player.getPlaybackParams().getSpeed();
            if (Math.abs(actual - value) < .005f) {
                appliedSpeed = actual;
                return true;
            }
        } catch (IllegalArgumentException | IllegalStateException unsupported) {
            // Some devices reject outlying values or silently clamp the rate.
        }
        try {
            player.setPlaybackParams(new PlaybackParams().allowDefaults().setSpeed(appliedSpeed).setPitch(1f));
        } catch (IllegalArgumentException | IllegalStateException ignored) {}
        return false;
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

    void refreshPublishedTitle(String uri) {
        if (current != null && current.uri.equals(uri)) updateSession();
    }

    private void updateSession() {
        if (current == null) return;
        int playerState = !ready ? PlaybackState.STATE_BUFFERING
            : playing() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        if (!ready && player == null) playerState = PlaybackState.STATE_ERROR;
        session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, SongTitles.display(this, current))
            .putString(MediaMetadata.METADATA_KEY_ARTIST, current.subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration()).build());
        session.setPlaybackState(new PlaybackState.Builder().setActions(
            PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
            PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS |
            PlaybackState.ACTION_STOP).setState(playerState, position(), playing() ? appliedSpeed : 0f, SystemClock.elapsedRealtime()).build());
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification());
        checkpoint();
        updateWidget();
        main.removeCallbacks(widgetTick);
        if (playing()) main.postDelayed(widgetTick, 1000);
    }

    private void checkpoint() {
        if (!ready || current == null || queue.isEmpty() || initialPosition > 0) return;
        int at = "播放结束".equals(status) ? 0 : position();
        if (bookmarkDirty) {
            PlaybackBookmark.save(this, queue, queue.indexOf(current), at, duration(), playlistId);
            bookmarkDirty = false;
        } else {
            PlaybackBookmark.updatePosition(this, at, duration());
        }
        lastCheckpoint = SystemClock.elapsedRealtime();
    }

    private void updateWidget() {
        if (current != null) PlaybackWidget.show(this, new PlaybackWidget.Snapshot(
            SongTitles.display(this, current), status, position(), duration(), playing()));
    }

    private PendingIntent action(String name, int code) {
        return PendingIntent.getService(this, code, new Intent(this, PlaybackService.class).setAction(name),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL).setContentTitle(current == null ? "musicdl 音乐" : SongTitles.display(this, current))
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
        appliedSpeed = 1f;
        if (boost != null) { boost.release(); boost = null; }
        if (player != null) { player.release(); player = null; }
    }

    private void close() {
        mix.floating.hide();
        mix.stop("");
        sleep(0);
        checkpoint();
        main.removeCallbacks(widgetTick);
        releasePlayer();
        queue = Collections.emptyList();
        order.reset(0, -1);
        audioManager.abandonAudioFocusRequest(focus);
        current = null;
        PlaybackWidget.reset(this);
        session.setActive(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        mix.floating.hide();
        mix.stop("");
        main.removeCallbacksAndMessages(null);
        checkpoint();
        releasePlayer();
        PlaybackWidget.reset(this);
        audioManager.abandonAudioFocusRequest(focus);
        session.release();
        super.onDestroy();
    }
}
