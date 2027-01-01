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
    private static volatile boolean rejectNext, slow;
    private static void serve(ServerSocket server) {
        byte[] audio = silence();
        while (!server.isClosed()) {
            try(Socket client = server.accept()) {
                client.setSoTimeout(3000);
                BufferedReader input = new BufferedReader(new InputStreamReader(client.getInputStream()));
                String line;
                while((line=input.readLine())!=null && !line.isEmpty()) {}
                OutputStream out = client.getOutputStream();
                if (rejectNext) {
                    rejectNext = false;
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("US-ASCII"));
                    continue;
                }
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/wav\r\nContent-Length: "
                    +audio.length+"\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
                for(int i=0;i<audio.length;i+=16000) {
                    out.write(audio,i,Math.min(16000,audio.length-i));
                    out.flush();
                    SystemClock.sleep(slow ? 200 : 95);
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

    private boolean capture;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        capture = "true".equals(args.getString("capture"));
        start();
    }
    private void history(Activity a, Bundle results) throws Exception {
        Class<?> history = type("SearchHistory");
        ui(() -> {
            call(history,"save",context,Collections.emptyList());
            for (int i = 0; i < 32; i++) call(history,"remember",context,"记录"+i);
            call(history,"remember",context,"  Test DJ  ");
            call(history,"remember",context,"test dj");
            call(history,"remember",context,"https://example.org/?token=private");
            List<?> terms = (List<?>)call(history,"read",context);
            check(terms.size()==30 && terms.get(0).equals("test dj") && terms.get(1).equals("记录31"),"history ordering");
            call(a,"show",field(a,"page"));
            check(find("test dj").isShown(),"recent chip");
            return find("搜索历史").performClick();
        });
        waitForIdleSync();
        ui(() -> find("删除搜索记录 记录31").performClick());
        check(!((List<?>)call(history,"read",context)).contains("记录31"),"history removal");
        ui(() -> {
            Set enabled = (Set)field(a,"enabled"), extra = (Set)field(a,"extraEnabled");
            Set old = new HashSet(enabled), prior = new HashSet(extra);
            enabled.clear();
            extra.clear();
            try { return find("记录17").performClick(); }
            finally { enabled.addAll(old); extra.addAll(prior); }
        });
        waitForIdleSync();
        ui(() -> {
            check(((EditText)find("歌名、歌手或版本")).getText().toString().equals("记录17"),"repeat search");
            return find("搜索历史").performClick();
        });
        waitForIdleSync();
        ui(() -> find("清空历史").performClick());
        waitForIdleSync();
        ui(() -> find("确认清空").performClick());
        waitForIdleSync();
        check(((List<?>)call(history,"read",context)).isEmpty(),"history clear");
        results.putString("history","PASS: local persistence, cap, dedup, URL exclusion, reuse, delete and clear");
    }

    private void numbering(Activity a, Object library, Object playlist, Object other, List<?> songs, Bundle results) throws Exception {
        Class<?> titles = type("SongTitles"), bookmark = type("PlaybackBookmark");
        Object player = field(a,"service");
        Object song = songs.get(1);
        String before = (String)field(songs.get(0),"uri"), current = (String)field(song,"uri");
        String id = (String)field(playlist,"id");
        ui(() -> {
            call(titles,"save",context,song,"09 - 静音测试");
            call(a,"openPlaylist",playlist);
            return ((View)find("09 - 静音测试").getParent()).performClick();
        });
        until(() -> (boolean)call(player,"canPlay"),"playlist playback");
        TextView mini = (TextView)field(a,"nowTitle");
        until(() -> mini.getText().toString().equals("2 · 静音测试"),"initial numbering: "+mini.getText());
        ui(() -> {
            call(player,"checkpoint");
            check(field(call(bookmark,"read",context),"playlistId").equals(id),"playlist origin lost");
            call(library,"swapSongs",playlist,before,current);
            call(a,"openPlaylist",other);
            return call(a,"refreshPlayer");
        });
        check(ui(() -> mini.getText().toString().equals("1 · 静音测试")),"reorder or source playlist");
        ui(() -> {
            call(library,"swapSongs",playlist,before,current);
            call(library,"removeSong",playlist,before);
            return call(a,"refreshPlayer");
        });
        check(ui(() -> mini.getText().toString().equals("1 · 静音测试")),"delete previous");
        ui(() -> call(library,"removeSong",playlist,current));
        until(() -> mini.getText().toString().equals("静音测试"),"stale number");
        ui(() -> call(a,"playLocal",songs,1));
        until(() -> mini.getText().toString().equals("09 - 静音测试"),"ordinary local title");
        results.putString("numbering","PASS: source playlist, restore metadata, swap, deletion, local title");
    }

    private void compressedClip(Bundle result) throws Exception {
        android.media.MediaFormat format = android.media.MediaFormat.createAudioFormat("audio/mp4a-latm",44100,2);
        format.setInteger("bitrate",128000);
        format.setInteger("aac-profile",2);
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put("_display_name","ClipAAC"+System.currentTimeMillis()+".m4a");
        values.put("relative_path","Music/musicdl/");
        values.put("mime_type","audio/mp4");
        values.put("is_pending",1);
        android.net.Uri uri = resolver.insert(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values);
        Object clip = construct("ClipAudio",new Class[]{File.class},context.getCacheDir());
        try {
            try (ParcelFileDescriptor fd=resolver.openFileDescriptor(uri,"rw")) {
                android.media.MediaMuxer mux = new android.media.MediaMuxer(fd.getFileDescriptor(),0);
                android.media.MediaCodec encoder = android.media.MediaCodec.createEncoderByType("audio/mp4a-latm");
                try {
                    encoder.configure(format,null,null,android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);
                    encoder.start();
                    android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
                    int frame = 0, track = -1;
                    byte[] zero = new byte[4096];
                    long deadline = SystemClock.elapsedRealtime()+12000;
                    while (SystemClock.elapsedRealtime()<deadline) {
                        int slot = frame<=100 ? encoder.dequeueInputBuffer(3000) : -1;
                        if (slot>=0) {
                            encoder.getInputBuffer(slot).put(zero);
                            encoder.queueInputBuffer(slot,0,frame==100?0:4096,frame*1024000000L/44100,frame==100?4:0);
                            frame++;
                        }
                        int index = encoder.dequeueOutputBuffer(info,3000);
                        if (index == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            track = mux.addTrack(encoder.getOutputFormat());
                            mux.start();
                        } else if (index>=0) {
                            if (info.size>0 && (info.flags&2)==0)
                                mux.writeSampleData(track,encoder.getOutputBuffer(index),info);
                            encoder.releaseOutputBuffer(index,false);
                            if ((info.flags&4)!=0) break;
                        }
                    }
                    mux.stop();
                } finally { encoder.release(); mux.release(); }
            }
            values.clear();
            values.put("is_pending",0);
            resolver.update(uri,values,null,null);
            BooleanSupplier no = () -> false;
            call(clip,"load",context,uri.toString(),no);
            int duration = (int)field(clip,"duration");
            check(duration>2200 && duration<2500,"AAC decode duration "+duration);
            call(clip,"add",0,500,false);
            call(clip,"render",no);
            check(Math.abs(((File)field(clip,"result")).length()-44-(duration-500)*176.4)<180,"AAC trim");
            result.putString("aac","PASS: M4A stereo decode and trim");
        } finally {
            call(clip,"dispose");
            resolver.delete(uri,null,null);
        }
    }

    private void clip(Activity a, Bundle result) throws Exception {
        // Synthetic stereo square pulses with unequal left/right channels. No music or network.
        String title = "ClipTest"+System.currentTimeMillis();
        int rate = 44100, size = rate * 8 * 4;
        java.nio.ByteBuffer pcm = java.nio.ByteBuffer.allocate(size+44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        pcm.putInt(0x46464952).putInt(size+36).putInt(0x45564157).putInt(0x20746d66).putInt(16);
        pcm.putShort((short)1).putShort((short)2).putInt(rate).putInt(rate*4).putShort((short)4).putShort((short)16);
        pcm.putInt(0x61746164).putInt(size);
        for(int i=0;i<8*rate;i++) {
            int amplitude = (i/100%2==0 ? -1 : 1) * (i/rate+1)*100;
            pcm.putShort((short)amplitude).putShort((short)(-2*amplitude));
        }
        ContentResolver resolver = context.getContentResolver();
        android.net.Uri root = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        ContentValues values = new ContentValues();
        values.put("_display_name",title+".wav");
        values.put("relative_path","Music/musicdl/");
        values.put("mime_type","audio/wav");
        values.put("is_pending",1);
        android.net.Uri uri = resolver.insert(root,values);
        try(OutputStream out=resolver.openOutputStream(uri)) { out.write(pcm.array()); }
        values.clear();
        values.put("is_pending",0);
        resolver.update(uri,values,null,null);
        Object song = construct("PlaybackService$Item",new Class[]{String.class,String.class,String.class},
            uri.toString(),title,"Tester");
        ui(() -> call(a,"editAudio",song));
        Object editor = field(a,"editor");
        until(() -> (boolean)field(editor,"ready"),"load clip");
        Object clip = field(editor,"audio");
        check((int)field(clip,"duration")==8000,"input duration");
        ui(() -> {
            call(editor,"jump",1000);
            find("剪掉前奏").performClick();
            call(editor,"jump",7000);
            find("剪掉尾奏").performClick();
            call(editor,"jump",3000);
            find("标起点").performClick();
            call(editor,"jump",4000);
            find("剪掉选段").performClick();
            call(editor,"jump",5000);
            find("标起点").performClick();
            call(editor,"jump",6000);
            find("压低选段").performClick();
            check(!(call(clip,"add",3000,4500,false)).equals(""),"overlap");
            find("撤销").performClick();
            check(((List<?>)field(clip,"edits")).size()==3,"undo");
            call(editor,"jump",5000);
            find("标起点").performClick();
            call(editor,"jump",6000);
            find("压低选段").performClick();
            return null;
        });
        waitForIdleSync();
        if (capture) {
            SystemClock.sleep(400);
            android.graphics.Bitmap image = getUiAutomation().takeScreenshot();
            try (FileOutputStream out = new FileOutputStream(new File(context.getExternalFilesDir(null),"clip-ui.png"))) {
                image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
            } finally { image.recycle(); }
        }
        ui(() -> find("试听效果").performClick());
        until(() -> !(boolean)field(editor,"busy"),"render timed out");
        check((boolean)field(editor,"ready") && (boolean)field(editor,"processed"),
            "preview: "+((TextView)field(editor,"status")).getText());
        check(((SeekBar)field(editor,"seek")).getMax()==5000,"preview duration");
        ui(() -> find("返回编辑").performClick());
        until(() -> (boolean)field(editor,"ready") && !(boolean)field(editor,"processed"),"return to original");
        ui(() -> find("保存副本").performClick());
        until(() -> !(boolean)field(editor,"busy") || field(a,"editor")==null,"export timeout");
        check(field(a,"editor")==null,"export: "+((TextView)field(editor,"status")).getText());
        waitForIdleSync();
        ui(() -> find("完成").performClick());
        android.net.Uri exported;
        try(android.database.Cursor c=resolver.query(root,new String[]{"_id"},"_display_name=?",
                new String[]{title+"（剪辑版）.wav"},null)) {
            check(c!=null && c.moveToFirst(),"export missing");
            exported = ContentUris.withAppendedId(root,c.getLong(0));
        }
        try(DataInputStream in=new DataInputStream(resolver.openInputStream(uri))) {
            byte[] original=new byte[size+44];
            in.readFully(original);
            check(Arrays.equals(pcm.array(),original),"original modified");
        }
        try(DataInputStream in=new DataInputStream(resolver.openInputStream(exported))) {
            byte[] bytes=new byte[rate*5*4+44];
            in.readFully(bytes);
            check(in.read()==-1,"length");
            java.nio.ByteBuffer view=java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            check(view.getInt(24)==rate && view.getShort(22)==2 && view.getInt(40)==bytes.length-44,"header");
            int[] expected={200,300,500,96,700};
            for(int i=0;i<5;i++) {
                int p=44+(rate*i+rate/2)*4;
                check(Math.abs(view.getShort(p))==expected[i] && Math.abs(view.getShort(p+2))==expected[i]*2,"samples "+i);
            }
            check(view.getShort(44+2*rate*4)==0 && view.getShort(44+2*rate*4-4)==0,"seam");
        }
        resolver.delete(exported,null,null);
        resolver.delete(uri,null,null);
        result.putString("clip","PASS: stereo, head, tail, middle, attenuation, undo, preview, original preserved");
    }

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
            clip(activity,result);
            compressedClip(result);
            history(activity,result);
            ui(() -> call(activity,"showMixer"));
            ui(() -> {
                ((SeekBar)find("发送音乐音量")).setProgress(19);
                return find("返回播放器").performClick();
            });
            ui(() -> call(activity,"showMixer"));
            ui(() -> {
                check(((SeekBar)find("发送音乐音量")).getProgress()==19, "mix gain not saved");
                check(!(Boolean)call(field(field(activity,"service"),"mix"),"active"),"auto start");
                return find("返回播放器").performClick();
            });
            Object mixer = construct("VoiceMix",new Class<?>[0]);
            short[] voice = {-32768,32767,-10000,10000,0};
            short[] backing = new short[10], mixOut = new short[10];
            Arrays.fill(backing,(short)32767);
            for (int i=0;i<80;i++) call(mixer,"process",voice,backing,10,mixOut,100);
            check(mixOut[0]==-32768 && mixOut[2]==32767 && mixOut[8]>9000 && mixOut[8]<10000,"voice headroom + duck");
            for (int volume : new int[]{0,100}) {
                call(mixer,"process",voice,backing,volume==0?10:0,mixOut,volume);
                for (int i=0;i<10;i++) check(mixOut[i]==voice[i/2],"voice changed");
            }
            result.putString("mix","PASS: voice, ducking, headroom, mute, gain persistence, default off");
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
            slow = capture;
            Object extra = track(prefix+"E",url), dropped = track(prefix+"F",url), retry = track(prefix+"G",url);
            Set<String> single = Collections.singleton((String)field(second,"id"));
            ui(() -> {
                for (Object t : Arrays.asList(extra,dropped))
                    check((boolean)call(service,"enqueue",context,t,single,"",null,null,-1),"enqueue panel");
                return ((Button)field(activity,"downloadButton")).performClick();
            });
            waitForIdleSync();
            if (capture) {
                SystemClock.sleep(1200);
                android.graphics.Bitmap image = getUiAutomation().takeScreenshot();
                try (FileOutputStream out = new FileOutputStream(new File(context.getExternalFilesDir(null),"download-ui.png"))) {
                    image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                } finally { image.recycle(); }
            }
            slow = false;
            ui(() -> find("移出队列 "+prefix+"F").performClick());
            check(ui(() -> call(service,"progress",call(dropped,"key"))==null
                && call(service,"progress",call(extra,"key"))!=null),"wrong task removed");
            until(() -> (int)call(second,"size")==3,"neighbour cancelled");
            rejectNext = true;
            check(ui(() -> (boolean)call(service,"enqueue",context,retry,single,"",null,null,-1)),"enqueue failure");
            until(() -> call(service,"progress",call(retry,"key"))==null,"failure hung");
            ui(() -> call(activity,"refreshDownloads"));
            ui(() -> find("重试 "+prefix+"G").performClick());
            until(() -> (int)call(second,"size")==4,"retry failed");
            ui(() -> call(activity,"refreshDownloads"));
            Object active = track(prefix+"H",url), next = track(prefix+"I",url);
            ui(() -> {
                for (Object t : Arrays.asList(active,next))
                    check((boolean)call(service,"enqueue",context,t,single,"",null,null,-1),"enqueue active cancel");
                return call(activity,"refreshDownloads");
            });
            until(() -> {
                Object progress = call(service,"progress",call(active,"key"));
                return progress!=null && (int)field(call(progress,"read"),"percent")>0;
            },"transfer did not start");
            ui(() -> find("取消下载 "+prefix+"H").performClick());
            until(() -> call(service,"progress",call(next,"key"))==null,"queue stalled after cancellation");
            List<?> after = ui(() -> (List<?>)call(second,"songs"));
            check(after.size()==5 && field(after.get(4),"title").equals(prefix+"I"),"wrong song after cancellation");
            result.putString("cancelOne","PASS: active transfer cancelled, next item saved");
            ui(() -> find("关闭").performClick());
            String recent = context.getSharedPreferences("recent-song-downloads",0).getString("items","");
            check(!recent.contains("127.0.0.1") && recent.contains(prefix+"E") && recent.contains("已取消")
                && recent.contains(prefix+"G") && !recent.contains("HTTP 404"),"unexpected history");
            check((int)call(first,"size")==2,"retry changed destination");
            result.putString("panel","PASS: remove one, retry 404, retain destination, persist safe history");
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
            check(call(repair,"counts").equals("成功 1/2  ·  失败 1  ·  剩余 0"),"incorrect totals");
            check(ui(() -> (boolean)call(service,"enqueue",context,a,Collections.singleton(id),"",null,repair,0)),"manual enqueue");
            until(() -> (int)field(repair,"completed")==2,"manual repair");
            List<?> ordered = ui(() -> (List<?>)call(fourth,"songs"));
            check(field(ordered.get(0),"title").equals(prefix+"A") && ((String[])field(repair,"errors"))[0]==null,"order");
            result.putString("repair","PASS: restored previous position, cleared failure");
            volume(activity,songs,result);
            fineTune(activity,songs,result);
            numbering(activity,library,first,second,songs,result);
            finish(-1,result);
        } catch(Throwable e) {
            result.putString("error",android.util.Log.getStackTraceString(e));
            finish(0,result);
        }
    }
}
