package local.musicdl.player;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

final class SharedSongResolver {
    final Context context;
    final String token;
    final List<DesktopSources.Option> options;
    final BooleanSupplier stopped;
    final TransferProgress progress;
    private final List<MusicSources.Track> local = new ArrayList<>();
    private boolean indexed;
    boolean reused;

    SharedSongResolver(Context context, BooleanSupplier stopped, TransferProgress progress) throws Exception {
        this.progress = progress;
        this.context = context;
        this.stopped = stopped;
        token = context.getSharedPreferences("source-options", 0).getString("desktop-token", "");
        try (InputStream input = context.getAssets().open("sources.json")) { options = DesktopSources.options(input); }
    }

    private PlaybackService.Item localMatch(SharedPlaylist.Song song) {
        if (!indexed) {
            indexed = true;
            String[] columns = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION};
            try (Cursor rows = context.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    columns, null, null, null)) {
                if (rows != null) while (rows.moveToNext()) {
                    String title = rows.getString(1), artist = rows.getString(2);
                    if (title == null) continue;
                    local.add(new MusicSources.Track(MusicSources.Source.PHONE, rows.getString(0), title,
                        artist == null || artist.equals("<unknown>") ? "" : artist, (int) (rows.getLong(3) / 1000)));
                }
            } catch (RuntimeException ignored) {}
        }
        MusicSources.Track match = null;
        for (MusicSources.Track t : local) if (song.matches(t)) {
            if (match != null) return null;
            match = t;
        }
        if (match == null) return null;
        Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.parseLong(match.id));
        reused = true;
        return new PlaybackService.Item(uri.toString(), match.title, match.artist);
    }

    PlaybackService.Item resolve(SharedPlaylist.Song song) throws Exception {
        reused = false;
        MusicSources.Track direct = song.direct();
        if (!song.key.isEmpty()) {
            PlaybackService.Item saved = SongDownloads.existingKey(context, song.key, song.title,
                song.label + (song.artist.isEmpty() ? "" : " · " + song.artist));
            if (saved != null) { reused = true; return saved; }
        }
        if (song.key.isEmpty() || (song.seconds > 0 && !song.artist.isEmpty())) {
            PlaybackService.Item localSong = localMatch(song);
            if (localSong != null) return localSong;
        }
        if (direct != null) return download(direct);
        String query = song.query();
        List<DesktopSources.Option> preferred = new ArrayList<>();
        for (DesktopSources.Option option : options) if (option.label.equals(song.label)) preferred.add(option);
        Exception last = null;
        for (DesktopSources.Option option : preferred) {
            if (stopped.getAsBoolean()) throw new IOException("已停止");
            try {
                List<MusicSources.Track> found = PhoneSources.search(context, option, query);
                PlaybackService.Item result = select(song, found);
                if (result != null) return result;
            } catch (Exception e) { last = e; }
            if (!stopped.getAsBoolean() && DesktopSources.validToken(token)) {
                try {
                    PlaybackService.Item result = select(song, DesktopSources.search(token, option, query));
                    if (result != null) return result;
                } catch (Exception e) { last = e; }
            }
        }
        if (song.key.isEmpty() || preferred.isEmpty()) {
            for (MusicSources.Source source : new MusicSources.Source[]{
                    MusicSources.Source.KUWO, MusicSources.Source.KUGOU, MusicSources.Source.BILI}) {
                if (stopped.getAsBoolean()) throw new IOException("已停止");
                try {
                    PlaybackService.Item result = select(song, MusicSources.search(source, query));
                    if (result != null) return result;
                } catch (Exception e) { last = e; }
            }
            // Old folder imports may have no source label. Try the listener's other enabled sources too.
            java.util.Set<String> selected = context.getSharedPreferences("source-options", 0)
                .getStringSet("selected", java.util.Collections.emptySet());
            int attempted = 0;
            for (DesktopSources.Option option : options) {
                if (!selected.contains(option.id) || preferred.contains(option)) continue;
                if (++attempted > 3 || stopped.getAsBoolean()) break;
                try {
                    PlaybackService.Item result = select(song, PhoneSources.search(context, option, query));
                    if (result != null) return result;
                } catch (Exception e) { last = e; }
            }
        }
        if (last != null) throw last;
        throw new IOException("未找到歌名、版本和时长相符的歌曲，点此选版本");
    }

    private PlaybackService.Item select(SharedPlaylist.Song song, List<MusicSources.Track> found) throws Exception {
        for (MusicSources.Track track : found) if (track.key().equals(song.key)) return download(track);
        MusicSources.Track best = null;
        for (MusicSources.Track track : found) if (song.matches(track)) {
            if (best != null && !best.artist.equalsIgnoreCase(track.artist)) return null;
            if (best == null || (song.seconds > 0 && Math.abs(track.seconds - song.seconds)
                < Math.abs(best.seconds - song.seconds))) best = track;
        }
        return best == null ? null : download(best);
    }

    private PlaybackService.Item download(MusicSources.Track track) throws Exception {
        if (stopped.getAsBoolean()) throw new IOException("已停止");
        PlaybackService.Item saved = SongDownloads.existing(context, track);
        if (saved != null) { reused = true; return saved; }
        PreviewAudio audio = PreviewAudio.loadFull(track, context.getCacheDir(), stopped, token, progress);
        try {
            if (stopped.getAsBoolean()) throw new IOException("已停止");
            if (audio.media.preview) throw new IOException("只有试听片段");
            progress.finishing("正在保存到手机…");
            return SongDownloads.save(context, track, audio);
        } finally { audio.release(); }
    }
}
