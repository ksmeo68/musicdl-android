package local.musicdl.check;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.*;
import java.util.List;

/** Run on a disposable emulator. Only the optional "online" mode queries Jamendo. */
public final class PlaylistShareCheck extends Instrumentation {
    private Bundle args;
    private Context context;
    private Class<?> type(String name) throws Exception {
        return context.getClassLoader().loadClass("local.musicdl.player." + name);
    }
    private Object field(Object instance, String name) throws Exception {
        Field f = instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }
    private static Method method(Class<?> owner, String name, Class<?>... args) throws Exception {
        Method m = owner.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return m;
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        this.args = args;
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            context = getTargetContext();
            Class<?> list = type("SharedPlaylist"), song = type("SharedPlaylist$Song");
            Method read = method(list, "read", InputStream.class);
            String template = "{\"format\":\"musicdl-share\",\"version\":1,\"name\":\"Test\",\"songs\":[{\"title\":\"Example DJ\",\"key\":\"BILI:BV1234567890:p3\"}]}";
            Object parsed = read.invoke(null, new ByteArrayInputStream(template.getBytes("UTF-8")));
            Object entry = ((List<?>) field(parsed, "songs")).get(0);
            Object direct = method(song, "direct").invoke(entry);
            check((Integer) field(direct, "part") == 3);
            check(method(direct.getClass(), "key").invoke(direct).equals("BILI:BV1234567890:p3"));
            String obsolete = template.replace("BILI:BV1234567890:p3", "KUWO:../x");
            Object repaired = read.invoke(null, new ByteArrayInputStream(obsolete.getBytes("UTF-8")));
            Object cleaned = ((List<?>) field(repaired, "songs")).get(0);
            check((int)field(repaired,"repaired") == 1 && field(cleaned,"key").equals("")
                && field(cleaned,"title").equals("Example DJ"));
            for (String bad : new String[]{template.replace("musicdl-share", "musicdl-playlists"), "{}", "[[[[[[]]]]]]"}) {
                try { read.invoke(null, new ByteArrayInputStream(bad.getBytes("UTF-8"))); throw new AssertionError(); }
                catch (InvocationTargetException expected) { check(expected.getCause() instanceof Exception); }
            }
            result.putString("format", "PASS");
            if ("true".equals(args.getString("online"))) {
                Class<?> option = type("DesktopSources$Option");
                Constructor<?> ctor = option.getDeclaredConstructor(String.class, String.class);
                ctor.setAccessible(true);
                Object source = ctor.newInstance("JamendoMusicClient", "Jamendo");
                List<?> tracks = (List<?>) method(type("PhoneSources"), "search", Context.class, option, String.class)
                    .invoke(null, context, source, "LukHash");
                check(!tracks.isEmpty());
                List<Object> songs = (List<Object>) field(parsed, "songs");
                songs.clear();
                Constructor<?> create = song.getDeclaredConstructor(String.class, String.class, String.class, String.class, int.class);
                create.setAccessible(true);
                for (Object track : tracks.subList(0, Math.min(2, tracks.size()))) {
                    String key = (String) method(track.getClass(), "key").invoke(track);
                    songs.add(create.newInstance(field(track, "title"), field(track, "artist"), key, "Jamendo", field(track, "seconds")));
                }
                Uri file = (Uri) method(type("PlaylistProvider"), "publish", Context.class, list).invoke(null, context, parsed);
                result.putString("file", file.toString());
            }
            finish(-1, result);
        } catch (Throwable error) {
            result.putString("error", android.util.Log.getStackTraceString(error));
            finish(0, result);
        }
    }
}
