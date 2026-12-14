package local.musicdl.check;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import android.media.AudioManager;
import java.net.*;
import android.os.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

/** Emulator only. Uses silence served via the device loopback interface. */
public final class DownloadCheck extends Instrumentation {
    private Context context;

    private Class<?> type(String name) throws Exception {
        return context.getClassLoader().loadClass("local.musicdl.player." + name);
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
        for (Method m : cls.getDeclaredMethods()) {
            if (!m.getName().equals(name) || m.getParameterTypes().length != args.length) continue;
            try { m.setAccessible(true); return m.invoke(object instanceof Class ? null : object, args); }
            catch (Exception e) { throw new RuntimeException(e); }
        }
        throw new AssertionError(name);
    }
    private static void check(boolean pass, String message) { if (!pass) throw new AssertionError(message); }
    private static byte[] silence() {
        int size = 16000 * 2 * 8;
        java.nio.ByteBuffer data = java.nio.ByteBuffer.allocate(size+44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46464952).putInt(size+36).putInt(0x45564157).putInt(0x20746d66).putInt(16);
        data.putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16);
        data.putInt(0x61746164).putInt(size);
        return data.array();
    }

    private Object construct(String name, Class<?>[] params, Object... args) throws Exception {
        Constructor<?> c = type(name).getDeclaredConstructor(params);
        c.setAccessible(true);
        return c.newInstance(args);
    }
    private Object track(String title, String url) throws Exception {
        Object media = construct("MusicSources$Media",
            new Class[]{List.class,Map.class,String.class,String.class,int.class},
            Collections.singletonList(url),Collections.emptyMap(),"audio/wav",".wav",8);
        return construct("MusicSources$Track",
            new Class[]{String.class,String.class,String.class,int.class,String.class,String.class,media.getClass(),String.class},
            UUID.randomUUID().toString().replace("-","").substring(0,24),title,"Tester",8,"Local","",media,"");
    }
    private Object share(String title, String key) throws Exception {
        return construct("SharedPlaylist$Song",new Class[]{String.class,String.class,String.class,String.class,int.class},
            title,"Tester",key,"",8);
    }
    private <T> T ui(Supplier<T> work) {
        Object[] result = new Object[2];
        runOnMainSync(() -> {
            try { result[0] = work.get(); } catch (Throwable t) { result[1] = t; }
        });
        if (result[1] != null) throw new AssertionError((Throwable)result[1]);
        return (T)result[0];
    }
    private void until(BooleanSupplier ok, String message) {
        for (int i=0;i<120;i++) {
            if (ui(() -> ok.getAsBoolean())) return;
            SystemClock.sleep(125);
        }
        throw new AssertionError(message);
    }
    private View find(View v, String label) {
        if (label.contentEquals(v.getContentDescription()==null ? "" : v.getContentDescription())
                || (!label.equals("单曲音量") && !label.equals("单曲倍速")
                    && v instanceof TextView && label.contentEquals(((TextView)v).getText()))) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++) {
                View found = find(group.getChildAt(i),label);
                if (found!=null) return found;
            }
        }
        return null;
    }
    private View find(String label) {
        for (View view : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
            View result = find(view,label);
            if (result!=null) return result;
        }
        throw new AssertionError(label);
    }
    private static void serve(ServerSocket server) {
        byte[] audio = silence();
        while (!server.isClosed()) {
            try(Socket client = server.accept()) {
                client.setSoTimeout(3000);
                BufferedReader input = new BufferedReader(new InputStreamReader(client.getInputStream()));
                String line;
                while((line=input.readLine())!=null && !line.isEmpty()) {}
                OutputStream out = client.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: "
                    +audio.length+"\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
                for(int i=0;i<audio.length;i+=16000) {
                    out.write(audio,i,Math.min(16000,audio.length-i));
                    out.flush();
                    SystemClock.sleep(95);
                }
            } catch(IOException ignored) {}
        }
    }
    private android.app.Notification.Action stopAction() {
        android.app.NotificationManager manager = context.getSystemService(android.app.NotificationManager.class);
        for (android.service.notification.StatusBarNotification s : manager.getActiveNotifications()) {
            if (s.getId() != 42 || s.getNotification().actions == null) continue;
            for (android.app.Notification.Action action : s.getNotification().actions)
                if ("停止下载".contentEquals(action.title)) return action;
        }
        return null;
    }
    private void play(Activity a, Object service, List<?> songs, int index, int expected) {
        ui(() -> call(a,"playLocal",songs,index));
        until(() -> (Boolean)call(service,"canPlay"),"cannot play fixture");
        check(ui(() -> (int)call(service,"volume"))==expected,"unexpected song volume at "+index);
    }
    private void volume(Activity a, List<?> songs, Bundle results) {
        AudioManager manager = context.getSystemService(AudioManager.class);
        int volume = manager.getStreamVolume(AudioManager.STREAM_MUSIC);
        Object player = field(a,"service");
        play(a,player,songs,0,100);
        ui(() -> call(a,"volumeDialog"));
        waitForIdleSync();
        ui(() -> {
            ((SeekBar)find("单曲音量")).setProgress(37);
            return find("保存音量").performClick();
        });
        waitForIdleSync();
        play(a,player,songs,1,100);
        play(a,player,songs,0,37);
        ui(() -> call(a,"volumeDialog"));
        waitForIdleSync();
        ui(() -> {
            ((SeekBar)find("单曲音量")).setProgress(75);
            return find("取消").performClick();
        });
        waitForIdleSync();
        check(ui(() -> (int)call(player,"volume"))==37,"cancel volume");
        check(volume==manager.getStreamVolume(AudioManager.STREAM_MUSIC),"system volume changed");
        results.putString("volume","PASS: 37%, 100%, 37%, cancel, system volume");
    }

    private void rateIs(Object service, int ticks) {
        android.media.MediaPlayer mp = (android.media.MediaPlayer)field(service,"player");
        int actual = Math.round(mp.getPlaybackParams().getSpeed()*100);
        check(actual==ticks,"expected rate " + ticks + ", got " + actual);
    }

    private void fineTune(Activity a, List<?> songs, Bundle results) {
        Object service = field(a,"service");
        play(a,service,songs,0,37);
        ui(() -> call(a,"volumeDialog"));
        waitForIdleSync();
        int max = ui(() -> {
            SeekBar v = (SeekBar)find("单曲音量");
            check(v.getMin()==0 && (v.getMax()==100 || v.getMax()==300),"volume range");
            find("+1%").performClick();
            check(v.getProgress()==38,"volume up");
            find("−1%").performClick();
            check(v.getProgress()==37,"volume down");
            v.setProgress(0);
            check(!find("−1%").isEnabled(),"volume min");
            int limit = v.getMax();
            v.setProgress(limit);
            check(!find("+1%").isEnabled() && v.getProgress()==limit,"volume max");
            if (limit==300) {
                android.media.audiofx.LoudnessEnhancer boost =
                    (android.media.audiofx.LoudnessEnhancer)field(service,"boost");
                check(boost.getEnabled() && Math.abs(boost.getTargetGain()-954)<2,"boost gain");
            }
            find("原音量").performClick();
            check(v.getProgress()==100,"volume reset");
            find("取消").performClick();
            return limit;
        });
        waitForIdleSync();
        results.putString("fineVolume","PASS: 0-"+max+"%, +/-1%, reset");
        ui(() -> call(a,"speedDialog"));
        waitForIdleSync();
        ui(() -> {
            SeekBar s = (SeekBar)find("单曲倍速");
            check(s.getMin()==10 && s.getMax()==400 && s.getProgress()==100,"speed range");
            Button up = (Button)find("+0.01×");
            for (int i=0; i<10; i++) up.performClick();
            check(s.getProgress()==110,"ten taps");
            find("−0.01×").performClick();
            check(s.getProgress()==109,"speed down");
            rateIs(service,109);
            s.setProgress(10);
            check(!find("−0.01×").isEnabled(),"speed min");
            rateIs(service,10);
            s.setProgress(400);
            check(!up.isEnabled(),"speed max");
            rateIs(service,400);
            find("恢复 1×").performClick();
            rateIs(service,100);
            s.setProgress(237);
            return find("保存倍速").performClick();
        });
        waitForIdleSync();
        ui(() -> { rateIs(service,237); return null; });
        play(a,service,songs,1,100);
        ui(() -> { rateIs(service,100); return null; });
        play(a,service,songs,0,37);
        ui(() -> { rateIs(service,237); return call(a,"speedDialog"); });
        waitForIdleSync();
        ui(() -> {
            ((SeekBar)find("单曲倍速")).setProgress(31);
            rateIs(service,31);
            return find("取消").performClick();
        });
        waitForIdleSync();
        ui(() -> {
            rateIs(service,237);
            call(service,"toggle");
            return call(a,"speedDialog");
        });
        waitForIdleSync();
        ui(() -> {
            ((SeekBar)find("单曲倍速")).setProgress(23);
            return find("保存倍速").performClick();
        });
        waitForIdleSync();
        ui(() -> {
            check(!(boolean)call(service,"playing"),"editing speed resumed playback");
            call(service,"toggle");
            rateIs(service,23);
            check(!(boolean)call(service,"saveSpeed",9) && !(boolean)call(service,"saveSpeed",401),"speed bounds");
            return null;
        });
        results.putString("fineSpeed","PASS: 0.10-4.00x, +/-0.01x, cancel, reset, switch songs, edit while paused");
    }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try (ServerSocket server = new ServerSocket()) {
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress("127.0.0.1",49362));
            context = getTargetContext();
            Thread thread = new Thread(() -> serve(server));
            thread.setDaemon(true);
            thread.start();
            // Match the app's trusted loopback test endpoint with an isolated, dummy identifier.
            String url = "http://127.0.0.1:" + server.getLocalPort() + "/000000000000000000000000000000000000/api/test";
            Object numbered = share("01 - 样例 DJ版.mp3","");
            check(call(numbered,"query").equals("样例 DJ版 Tester"),"numbering");
            check((Boolean)call(numbered,"matches",track("样例DJ",url)),"DJ match");
            check(!(Boolean)call(numbered,"matches",track("样例现场",url)),"wrong version");
            check(field(share("2002 - Sample",""),"title").equals("2002 - Sample"),"numeric title");
            result.putString("match","PASS");
            Intent launch = new Intent().setClassName(context,"local.musicdl.player.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity activity = startActivitySync(launch);
            until(() -> field(activity,"service")!=null,"service");
            String prefix = "T"+System.currentTimeMillis();
            Object library = field(activity,"playlists");
            Object first = ui(() -> call(library,"create",prefix,Collections.emptyList()));
            Object second = ui(() -> call(library,"create",prefix+"b",Collections.emptyList()));
            Set<String> destinations = new LinkedHashSet<>(Arrays.asList((String)field(first,"id"),(String)field(second,"id")));
            Object a = track(prefix+"A",url), b = track(prefix+"B",url);
            Class<?> service = type("SongDownloadService");
            ui(() -> {
                for (Object t : Arrays.asList(a,b))
                    check((boolean)call(service,"enqueue",context,t,destinations,"",null,null,-1),"enqueue");
                check(!(boolean)call(service,"enqueue",context,a,destinations,"",null,null,-1),"duplicate");
                return activity.moveTaskToBack(true);
            });
            until(() -> !(boolean)field(activity,"visible"),"still foreground");
            until(() -> call(service,"progress",call(b,"key"))==null,"queue stalled");
            Field message = service.getDeclaredField("lastMessage");
            message.setAccessible(true);
            check((int)call(first,"size")==2 && (int)call(second,"size")==2,"queue incomplete: "+message.get(null));
            List<?> songs = ui(() -> (List<?>)call(first,"songs"));
            check(field(songs.get(0),"title").equals(prefix+"A"),"wrong download order");
            for (Object item : songs) {
                try (ParcelFileDescriptor fd = context.getContentResolver().openFileDescriptor(
                        android.net.Uri.parse((String)field(item,"uri")),"r")) {
                    check(fd!=null && fd.getStatSize()==silence().length,"truncated");
                }
            }
            result.putString("background","PASS: two slow transfers, two playlists, duplicate suppression, file size");
            context.startActivity(launch);
            until(() -> (boolean)field(activity,"visible"),"resume");
            Object c = track(prefix+"C",url), d = track(prefix+"D",url);
            ui(() -> {
                for (Object t : Arrays.asList(c,d))
                    check((boolean)call(service,"enqueue",context,t,destinations,"",null,null,-1),"enqueue cancel");
                return null;
            });
            until(() -> stopAction()!=null,"missing notification");
            stopAction().actionIntent.send();
            until(() -> call(service,"progress",call(c,"key"))==null && call(service,"progress",call(d,"key"))==null,
                "cancel did not clear queue");
            check((int)call(first,"size")==2,"cancelled item persisted");
            result.putString("stop","PASS: cancelled active and queued downloads via notification");
            Object transfer = construct("TransferProgress",new Class[]{});
            Object resolver = construct("SharedSongResolver",
                new Class[]{Context.class,BooleanSupplier.class,transfer.getClass()},context,(BooleanSupplier)() -> false,transfer);
            Object old = construct("SharedPlaylist$Song",new Class[]{String.class,String.class,String.class,String.class,int.class},
                "01 - "+prefix+"A.wav","","","",8);
            Object local = call(resolver,"localMatch",old);
            check(local!=null && field(local,"uri").equals(field(songs.get(0),"uri")),"local match");
            result.putString("legacy","PASS: numbered title reused local file");
            Object shared = construct("SharedPlaylist",new Class[]{String.class},prefix);
            List<Object> entries = (List<Object>)field(shared,"songs");
            entries.add(share(prefix+"A",(String)call(a,"key")));
            entries.add(share(prefix+"B",(String)call(b,"key")));
            Object third = ui(() -> call(library,"create",prefix+"c",Collections.emptyList()));
            Class<?> batch = type("PlaylistDownloadService");
            Object job = construct("PlaylistDownloadService$Job",new Class[]{String.class,shared.getClass()},field(third,"id"),shared);
            check(ui(() -> (boolean)call(batch,"start",context,job)),"start share");
            until(() -> !(boolean)field(job,"running"),"shared download timeout");
            check((int)field(job,"reused")==2 && (int)call(third,"size")==2,"reuse failed");
            result.putString("shared","PASS: two local matches");
            Object fourth = ui(() -> call(library,"create",prefix+"d",Collections.emptyList()));
            String id = (String)field(fourth,"id");
            Object interrupted = construct("PlaylistDownloadService$Job",new Class[]{String.class,shared.getClass()},id,shared);
            ui(() -> {
                ((String[])field(interrupted,"errors"))[0]="测试";
                call(interrupted,"checkpoint",context,true);
                return call(interrupted,"record",context,1,songs.get(1),true);
            });
            Field current = batch.getDeclaredField("current");
            current.setAccessible(true);
            Field restored = batch.getDeclaredField("restored");
            restored.setAccessible(true);
            Object repair = ui(() -> {
                try { current.set(null,null); restored.setBoolean(null,false); }
                catch(Exception e) { throw new IllegalStateException(e); }
                return call(batch,"get",context);
            });
            check(((String[])field(repair,"errors"))[0].equals("测试") && (int)field(repair,"completed")==1,"restore");
            check(ui(() -> (boolean)call(service,"enqueue",context,a,Collections.singleton(id),"",null,repair,0)),"manual enqueue");
            until(() -> (int)field(repair,"completed")==2,"manual repair");
            List<?> ordered = ui(() -> (List<?>)call(fourth,"songs"));
            check(field(ordered.get(0),"title").equals(prefix+"A") && ((String[])field(repair,"errors"))[0]==null,"order");
            result.putString("repair","PASS: restored previous position, cleared failure");
            volume(activity,songs,result);
            fineTune(activity,songs,result);
            finish(-1,result);
        } catch(Throwable e) {
            result.putString("error",android.util.Log.getStackTraceString(e));
            finish(0,result);
        }
    }
}
