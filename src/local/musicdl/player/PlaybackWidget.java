package local.musicdl.player;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import java.util.Locale;

public final class PlaybackWidget extends AppWidgetProvider {
    static final String CONTROL = "local.musicdl.player.WIDGET";
    static final String COMMAND = "command";
    static final int PLAY = 1, PREV = 2, NEXT = 3, SEEK = 100;
    private static final int[] SEGMENTS = {R.id.widget_seek_0, R.id.widget_seek_1, R.id.widget_seek_2, R.id.widget_seek_3, R.id.widget_seek_4, R.id.widget_seek_5, R.id.widget_seek_6, R.id.widget_seek_7, R.id.widget_seek_8, R.id.widget_seek_9};
    private static Snapshot live;

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        Snapshot state = live != null ? live : PlaybackBookmark.read(context).snapshot();
        manager.updateAppWidget(ids, render(context, state));
    }

    static void show(Context context, Snapshot state) {
        live = state;
        refresh(context);
    }

    static void reset(Context context) {
        live = null;
        refresh(context);
    }

    private static void refresh(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, PlaybackWidget.class));
        if (ids.length != 0) new PlaybackWidget().onUpdate(context, manager, ids);
    }

    private static PendingIntent command(Context context, int command) {
        return PendingIntent.getForegroundService(context, command,
            new Intent(context, PlaybackService.class).setAction(CONTROL).putExtra(COMMAND, command),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static RemoteViews render(Context context, Snapshot s) {
        RemoteViews view = new RemoteViews(context.getPackageName(), R.layout.widget_playback);
        view.setTextViewText(R.id.widget_title, s.title.isEmpty() ? "musicdl 音乐" : s.title);
        view.setTextViewText(R.id.widget_time, s.duration > 0
            ? time(s.position) + " / " + time(s.duration)
            : s.note.isEmpty() ? "点播放开始" : s.note);
        view.setProgressBar(R.id.widget_progress, Math.max(1, s.duration), s.position, false);
        view.setImageViewResource(R.id.widget_play, s.playing ? R.drawable.widget_pause : R.drawable.widget_play);
        view.setContentDescription(R.id.widget_play, s.playing ? "暂停" : "播放");
        view.setOnClickPendingIntent(R.id.widget_play, command(context, PLAY));
        view.setOnClickPendingIntent(R.id.widget_prev, command(context, PREV));
        view.setOnClickPendingIntent(R.id.widget_next, command(context, NEXT));
        view.setOnClickPendingIntent(R.id.widget_title, PendingIntent.getActivity(context, 110,
            new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        for (int i = 0; i < SEGMENTS.length; i++) {
            int percent = i * 10 + 5;
            view.setContentDescription(SEGMENTS[i], "跳到 " + percent + "%");
            view.setOnClickPendingIntent(SEGMENTS[i], s.duration > 0 ? command(context, SEEK + percent) : null);
        }
        return view;
    }

    private static String time(int ms) {
        int seconds = ms / 1000;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    static final class Snapshot {
        final String title, note;
        final int position, duration;
        final boolean playing;
        Snapshot(String title, String note, int position, int duration, boolean playing) {
            this.title = title == null ? "" : title;
            this.note = note == null ? "" : note;
            this.position = Math.max(0, position);
            this.duration = Math.max(0, duration);
            this.playing = playing;
        }
    }
}
