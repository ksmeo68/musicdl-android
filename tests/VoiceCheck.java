package local.musicdl.check;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.*;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.function.*;

/** Emulator only. Optional test assets are kept outside the source tree and release APK. */
public final class VoiceCheck extends Instrumentation {
    private Context context;
    private Bundle args;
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
    private Object song(String filename) throws Exception {
        Uri media = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        try (android.database.Cursor c = context.getContentResolver().query(media,new String[]{"_id"},
                "_display_name=?",new String[]{filename},null)) {
            check(c != null && c.moveToFirst(), filename);
            Constructor<?> ctor = type("PlaybackService$Item").getDeclaredConstructor(String.class,String.class,String.class);
            ctor.setAccessible(true);
            return ctor.newInstance(ContentUris.withAppendedId(media,c.getLong(0)).toString(),filename,"test");
        }
    }
    private void checkProgress(Activity activity, Bundle result) throws Exception {
        Class<?> transferClass = type("TransferProgress");
        Constructor<?> ctor = transferClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object transfer = ctor.newInstance();
        Constructor<?> viewCtor = type("MainActivity$DownloadView")
            .getDeclaredConstructor(activity.getClass(),transferClass,boolean.class);
        viewCtor.setAccessible(true);
        android.widget.LinearLayout[] views = new android.widget.LinearLayout[1];
        runOnMainSync(() -> {
            try {
                views[0] = (android.widget.LinearLayout)viewCtor.newInstance(activity,transfer,true);
                activity.addContentView(views[0],new android.view.ViewGroup.LayoutParams(-1,-2));
            } catch (Exception e) { throw new IllegalStateException(e); }
        });
        android.widget.ProgressBar bar = (android.widget.ProgressBar)field(views[0],"bar");
        android.widget.TextView caption = (android.widget.TextView)field(views[0],"caption");
        check(bar.isIndeterminate(),"initial state");
        call(transfer,"bytes",0L,8000000000L);
        SystemClock.sleep(250);
        call(transfer,"bytes",3000000000L,8000000000L);
        SystemClock.sleep(450);
        check(!bar.isIndeterminate() && bar.getProgress()==37 && caption.getText().toString().contains("37%"),"known size");
        call(transfer,"bytes",4500000L,-1L);
        SystemClock.sleep(450);
        check(bar.isIndeterminate() && caption.getText().toString().contains("4.5 MB"),"unknown size");
        call(transfer,"segments",3,4,7500000L);
        SystemClock.sleep(450);
        check(bar.getProgress()==75 && caption.getText().toString().contains("3/4"),"segments");
        call(transfer,"stage","正在校验…");
        SystemClock.sleep(450);
        check(bar.isIndeterminate() && caption.getText().toString().contains("校验"),"verification");
        long now = System.nanoTime();
        call(transfer,"sample",0L,4000000L,-1,-1,now);
        call(transfer,"sample",1000000L,4000000L,-1,-1,now + 1000000000L);
        String speed = (String)field(call(transfer,"read"),"label");
        check(speed.contains("1.0 MB/s") && speed.contains("约剩 3 秒"),"speed and ETA: " + speed);
        call(transfer,"stage","新连接");
        call(transfer,"sample",0L,-1L,-1,-1,now - 7000000000L);
        call(transfer,"sample",100000L,-1L,-1,-1,now - 6000000000L);
        String waiting = (String)field(call(transfer,"read"),"label");
        check(waiting.contains("等待数据") && !waiting.contains("/s") && !waiting.contains("%"),"stall: "+waiting);
        call(transfer,"bytes",200000L,-1L);
        check(!((String)field(call(transfer,"read"),"label")).contains("等待"),"resumed");
        call(transfer,"finishing","正在保存到手机…");
        SystemClock.sleep(450);
        check(!bar.isIndeterminate() && bar.getProgress()==100 && caption.getText().toString().contains("保存"),"save stage");
        runOnMainSync(() -> ((android.view.ViewGroup)views[0].getParent()).removeView(views[0]));
        result.putString("progress","PASS");
    }
    @Override public void onCreate(Bundle args) { super.onCreate(args); this.args=args; start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            context = getTargetContext();
            Activity activity = startActivitySync(new Intent().setClassName(context,"local.musicdl.player.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            SystemClock.sleep(1000);
            checkProgress(activity,result);
            if ("true".equals(args.getString("progressOnly"))) { finish(-1,result); return; }
            Object voice = field(activity,"voice");
            BooleanSupplier no = () -> false;
            Consumer<String> progress = text -> android.util.Log.i("VoiceCheck",text);
            if (args.getBoolean("assets",false) || "true".equals(args.getString("assets"))) {
                File folder = (File)field(voice,"folder");
                folder.mkdirs();
                for (String f : new String[]{"model.int8.onnx","tokens.txt"}) {
                    try (InputStream in = getContext().getAssets().open(f);
                         OutputStream out = new FileOutputStream(new File(folder, f))) {
                        byte[] bytes = new byte[131072];
                        for (int n; (n = in.read(bytes)) > 0;) out.write(bytes,0,n);
                    }
                }
            }
            check((Boolean)call(voice,"ready"),"model missing");
            Object item = song("VoiceCheck.wav");
            if ("true".equals(args.getString("restored"))) {
                Object previous = call(type("Lyrics"),"load",context,item,6,false);
                check(previous != null && (Boolean)field(previous,"draft"),"draft lost across restart");
                result.putString("restart","PASS");
            }
            short[] audio = (short[])call(type("AudioSamples"),"fingerprint",context,field(item,"uri"),5500,no);
            check(audio.length > 80000 && audio.length < 100000, "wrong sample rate " + audio.length);
            result.putInt("pcm",audio.length);
            Object draft = call(voice,"run",context,item,5600,no,progress);
            check((Boolean)field(draft,"draft"),"draft flag");
            List<?> lines = (List<?>)field(draft,"lines");
            check(lines.size()>0,"empty");
            result.putInt("recognizedCharacters",field(lines.get(0),"text").toString().length());
            Object loaded = call(type("Lyrics"),"load",context,item,6,false);
            check((Boolean)field(loaded,"draft"),"not restored");
            Object first = song("WidgetTest1.wav"), second = song("WidgetTest2.wav"), third = song("WidgetTest3.wav");
            Object service=field(activity,"service");
            Object library=field(activity,"listening");
            boolean likedBefore=(Boolean)call(library,"liked",first);
            runOnMainSync(() -> {
                call(activity,"playLocal",Arrays.asList(first,second),0);
                call(activity,"setPlayerExpanded",true);
                call(activity,"toggleHeart");
                call(service,"putNext",third);
            });
            SystemClock.sleep(1300);
            check((Boolean)call(library,"liked",first)!=likedBefore,"heart");
            check(((List<?>)call(library,"songs",false)).size()>0,"history");
            List<?> queue=(List<?>)call(service,"queueSnapshot");
            check(queue.size()==3 && queue.get(1)==third,"next");
            runOnMainSync(() -> {
                call(activity,"toggleHeart");
                call(service,"dequeue",second);
                call(service,"next",true);
            });
            SystemClock.sleep(700);
            check(call(service,"current")==third && ((List<?>)call(service,"queueSnapshot")).size()==2,"queue");
            result.putString("controls","PASS");
            if ("true".equals(args.getString("network"))) {
                for (String filename : new String[]{"Lukhali.flac","LukHash - PixeLove.flac"}) {
                    Object track = song(filename);
                    short[] pcm = (short[])call(type("AudioSamples"),"fingerprint",context,field(track,"uri"),209000,no);
                    check(pcm.length == 144000, "compressed audio sampling");
                    result.putInt("fingerprintSamples",pcm.length);
                    Constructor<?> ctor = type("AudioFingerprint").getDeclaredConstructor();
                    ctor.setAccessible(true);
                    Object signature = call(ctor.newInstance(),"create",pcm,no);
                    check(signature != null,"empty fingerprint");
                    String sig = (String)field(signature,"uri");
                    byte[] raw = Base64.getDecoder().decode(sig.substring(sig.indexOf(',')+1));
                    java.nio.ByteBuffer header = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    java.util.zip.CRC32 crc = new java.util.zip.CRC32();
                    crc.update(raw,8,raw.length-8);
                    check(header.getInt(4)==(int)crc.getValue() && header.getInt(8)==raw.length-48
                        && header.getInt(52)==raw.length-48,"signature header");
                    result.putInt(filename+" fingerprint bytes",raw.length);
                    Object match = call(type("SongRecognition"),"recognize",pcm,no);
                    result.putString(filename,match==null ? "none" : String.valueOf(field(match,"title")));
                }
            }
            if ("true".equals(args.getString("download"))) {
                File temp = new File(context.getCacheDir(),"sensevoice-test.part");
                String[] hosts = (String[])field(voice,"HOSTS");
                Constructor<?> progressCtor = type("TransferProgress").getDeclaredConstructor();
                progressCtor.setAccessible(true);
                Object transfer = progressCtor.newInstance();
                for (int i = 0; i < 2; i++) {
                    try {
                        call(voice,"download",hosts[0]+field(voice,"PATH")+(i==0?"tokens.txt":"model.int8.onnx"),
                            temp,i,(BooleanSupplier)() -> temp.length()>1000000,progress,transfer);
                        check((Boolean)call(type("VoiceDraft"),"verified",temp,i,no),"hash");
                    } catch (RuntimeException e) {
                        if (i==0 || temp.length() <= 1000000) throw e;
                    } finally { temp.delete(); }
                }
                int percent = (Integer)field(call(transfer,"read"),"percent");
                check(percent >= 0 && percent < 100, "cancelled transfer");
                result.putString("modelDownloadProbe","PASS");
            }
            finish(-1,result);
        } catch (Throwable e) { result.putString("error", android.util.Log.getStackTraceString(e)); finish(0,result); }
    }
}
