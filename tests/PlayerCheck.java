package local.musicdl.check;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/** Run on a test emulator with 90-second WidgetTest1.wav and WidgetTest2.wav fixtures. */
public final class PlayerCheck extends Instrumentation {
    private boolean online;
    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass("local.musicdl.player." + name);
    }
    private Object field(Object object, String name) {
        try {
            Field f = object.getClass().getDeclaredField(name);
            f.setAccessible(true);
            return f.get(object);
        } catch (Exception error) { throw new RuntimeException(error); }
    }
    private Object call(Object object, String name, Object... args) {
        Class<?> cls = object instanceof Class ? (Class<?>)object : object.getClass();
        for (Method method : cls.getDeclaredMethods()) {
            if (!method.getName().equals(name) || method.getParameterTypes().length != args.length) continue;
            try {
                method.setAccessible(true);
                return method.invoke(object instanceof Class ? null : object, args);
            } catch (Exception error) { throw new RuntimeException(error); }
        }
        throw new AssertionError(name);
    }
    private void main(Runnable test) {
        AtomicReference<Throwable> error = new AtomicReference<>();
        runOnMainSync(() -> { try { test.run(); } catch (Throwable e) { error.set(e); } });
        if (error.get() != null) throw new AssertionError(error.get());
    }
    private void expire(Object service) {
        try {
            Field deadline = service.getClass().getDeclaredField("sleepDeadline");
            deadline.setAccessible(true);
            deadline.setLong(service, SystemClock.elapsedRealtime() - 1);
            ((Runnable)field(service,"sleepTick")).run();
        } catch (Exception error) { throw new RuntimeException(error); }
    }
    private View find(View v, String label) {
        if (v instanceof TextView && label.contentEquals(((TextView)v).getText())) return v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup)v;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = find(group.getChildAt(i), label);
                if (child != null) return child;
            }
        }
        return null;
    }
    private View timerControl(String label) {
        for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
            View child = find(root, label);
            if (child != null && child.isShown()) return child;
        }
        throw new AssertionError("missing " + label);
    }
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        online = args != null && "true".equals(args.getString("online"));
        start();
    }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            Context context = getTargetContext();
            Class<?> lyrics = type("Lyrics");
            String example = "[offset:100]\n[00:00.10]测试开始\n[00:02.1][00:23.10]重复时间行\n[00:12.100]第三句\n[00:12.100]双语测试";
            Object parsed = call(lyrics, "parse", example);
            check(((List<?>)field(parsed, "lines")).size() == 4, "timestamps");
            check((Integer)call(parsed,"at",11999) == 1 && (Integer)call(parsed,"at",12000) == 2, "offset");
            check(!(Boolean)field(call(lyrics,"parse","一行\n二行"), "timed"), "plain text");
            result.putString("parse", "PASS");
            if (online) {
                Object source = call(lyrics, "find", "Viva La Vida", "Coldplay", 242);
                check(source != null, "no matching online result");
                Object match = call(lyrics, "parse", source);
                result.putBoolean("onlineSynced", (Boolean)field(match, "timed"));
                finish(-1, result);
                return;
            }
            Uri media = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            long id;
            try (android.database.Cursor c = context.getContentResolver().query(media, new String[]{"_id"},
                    "_display_name=?",new String[]{"WidgetTest1.wav"},null)) {
                check(c != null && c.moveToFirst(), "missing test track");
                id = c.getLong(0);
            }
            Constructor<?> ctor = type("PlaybackService$Item").getDeclaredConstructor(String.class, String.class, String.class);
            ctor.setAccessible(true);
            Object song = ctor.newInstance(ContentUris.withAppendedId(media,id).toString(), "定时与歌词测试", "测试音轨");
            long secondId;
            try (android.database.Cursor c = context.getContentResolver().query(media, new String[]{"_id"},
                    "_display_name=?",new String[]{"WidgetTest2.wav"},null)) {
                check(c != null && c.moveToFirst(), "missing second test track");
                secondId = c.getLong(0);
            }
            Object second = ctor.newInstance(ContentUris.withAppendedId(media,secondId).toString(), "倒计时中切换", "测试音轨");
            context.getSharedPreferences("playback",0).edit().remove("finish-track-on-timeout").apply();
            File test = new File(context.getCacheDir(), "check185.lrc");
            try (FileOutputStream out = new FileOutputStream(test)) { out.write(example.getBytes("UTF-8")); }
            call(lyrics,"importFile",context,song,Uri.fromFile(test));
            Activity a = startActivitySync(new Intent().setClassName(context, "local.musicdl.player.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            SystemClock.sleep(1100);
            Object service = field(a, "service");
            check(service != null, "bind");
            Object original = call(service,"mode");
            Object repeat = type("PlaybackOrder$Mode").getEnumConstants()[2];
            Object sequential = type("PlaybackOrder$Mode").getEnumConstants()[0];
            main(() -> {
                call(a, "playLocal", Collections.singletonList(song), 0);
                call(a, "setPlayerExpanded", true);
                ((View)field(a,"playerCover")).performClick();
            });
            SystemClock.sleep(1900);
            main(() -> {
                Object pane = field(a, "lyricPane");
                ListView list = (ListView)field(pane, "list");
                check(list.isShown() && list.getCount() == 4, "loaded lyric view");
                check((Integer)field(pane, "active") >= 0, "highlight");
                check((Boolean)call(service,"playing"), "start");
                list.performItemClick(list.getChildAt(2),2,2);
                call(service, "setMode", repeat);
                call(a, "setTimer", 15);
                check(!call(service,"sleepLabel").equals(""), "start timer");
                call(a, "setTimer", 0);
                check(call(service,"sleepLabel").equals(""), "cancel timer");
            });
            SystemClock.sleep(1100);
            main(() -> {
                int pos = (Integer)call(service, "position");
                check(pos >= 12000 && pos < 16500, "seek " + pos);
                check((Integer)field(field(a,"lyricPane"),"active") == 2, "seek highlight");
                call(a,"timerDialog");
            });
            SystemClock.sleep(500);
            main(() -> {
                Switch toggle = (Switch)timerControl("到点后播完当前歌曲");
                check(toggle.isChecked(), "default enabled");
                toggle.performClick();
                timerControl("15 分钟").performClick();
                check(!(Boolean)call(service,"finishTrackOnTimeout"), "switch off");
                expire(service);
                check(!(Boolean)call(service,"playing") && call(service,"sleepLabel").equals(""), "immediate pause");
                call(service,"toggle");
                call(a,"timerDialog");
            });
            SystemClock.sleep(500);
            main(() -> {
                Switch toggle = (Switch)timerControl("到点后播完当前歌曲");
                check(!toggle.isChecked(), "remember switch");
                toggle.performClick();
                timerControl("30 分钟").performClick();
                expire(service);
                check((Boolean)call(service,"playing") && (Boolean)field(service,"sleepAtEnd"),"wait with repeat");
                call(a,"setTimer",0);
                check(((android.media.MediaPlayer)field(service,"player")).isLooping(),"repeat restored on cancellation");
                call(a,"setTimer",15);
                expire(service);
                call(service, "seek", 88600);
            });
            result.putString("tap","PASS");
            SystemClock.sleep(3300);
            main(() -> {
                check(!(Boolean)call(service,"playing"), "stop after song");
                check(call(service,"sleepLabel").equals(""), "auto clear");
                call(service, "setMode", sequential);
                call(a, "playLocal", Arrays.asList(song,second,song), 0);
                call(a, "setTimer", 1);
            });
            result.putString("endOfTrack","PASS");
            SystemClock.sleep(2000);
            main(() -> {
                check((Boolean)call(service,"playing"),"restart");
                long before = (Long)field(service,"sleepDeadline");
                call(service,"setFinishTrackOnTimeout",false);
                call(service,"setFinishTrackOnTimeout",true);
                call(service,"next",true);
                check(before == (Long)field(service,"sleepDeadline"),"original deadline retained");
            });
            SystemClock.sleep(1300);
            main(() -> {
                check(call(service,"current")==second && (Boolean)call(service,"playing"),"second track");
                a.moveTaskToBack(true);
            });
            SystemClock.sleep(59000);
            main(() -> {
                check((Boolean)call(service,"playing") && (Boolean)field(service,"sleepAtEnd"),"wait at deadline");
                check(call(service,"current")==second,"song at deadline");
                result.putInt("stillPlayingAtMs",(Integer)call(service,"position"));
            });
            // Let the 90-second fixture finish at normal speed, without seeking past the deadline.
            SystemClock.sleep(33000);
            main(() -> {
                check(!(Boolean)call(service,"playing") && call(service,"current")==second, "no auto advance");
                check(call(service,"sleepLabel").equals(""), "countdown cleared");
                call(service,"setMode",original);
                result.putString("timerToggleAndBackground","PASS");
            });
            finish(-1,result);
        } catch (Throwable error) {
            result.putString("error",android.util.Log.getStackTraceString(error));
            finish(0,result);
        }
    }
}
