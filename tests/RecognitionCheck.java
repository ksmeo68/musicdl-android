package local.musicdl.check;

import android.app.*;
import android.content.*;
import android.media.*;
import android.os.*;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;

/** Only on a disposable, muted emulator. Generates noise locally and intercepts all HTTPS requests. */
public final class RecognitionCheck extends Instrumentation {
    private final Bundle out = new Bundle();
    private final AtomicInteger queries = new AtomicInteger();
    private Activity activity;
    private UiAutomation ui;
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
    private static Object field(Object instance, String name) throws Exception {
        java.lang.reflect.Field f = instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }
    private static AccessibilityNodeInfo find(AccessibilityNodeInfo node, String text) {
        if (node == null) return null;
        if (text.contentEquals(String.valueOf(node.getText())) || text.equals(node.getViewIdResourceName())
                || text.equals(String.valueOf(node.getContentDescription()))) return node;
        for (int i=0;i<node.getChildCount();i++) {
            AccessibilityNodeInfo found = find(node.getChild(i),text);
            if (found != null) return found;
        }
        return null;
    }
    private static String visibleText(AccessibilityNodeInfo node) {
        if (node==null) return "";
        StringBuilder s=new StringBuilder();
        if(node.getText()!=null) s.append(node.getText()).append(" ");
        for(int i=0;i<node.getChildCount();i++) s.append(visibleText(node.getChild(i)));
        return s.toString();
    }
    private AccessibilityNodeInfo waitFor(String name, int ms) {
        for (int i=0;i<ms/150;i++) {
            AccessibilityNodeInfo found = find(ui.getRootInActiveWindow(),name);
            if (found != null) return found;
            SystemClock.sleep(150);
        }
        throw new AssertionError("Missing "+name+" on "+visibleText(ui.getRootInActiveWindow()));
    }
    private void tap(String name) {
        AccessibilityNodeInfo node=waitFor(name,5000);
        while(node!=null && !node.isClickable()) node=node.getParent();
        check(node!=null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK),"cannot tap "+name);
        SystemClock.sleep(350);
    }
    private void mockLookup() {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) throws IOException {
                if (!url.getHost().equals("amp.shazam.com")) throw new IOException("offline test");
                return new HttpURLConnection(url) {
                    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
                    public void connect() {}
                    public void disconnect() {}
                    public boolean usingProxy() {return false;}
                    public OutputStream getOutputStream() {return body;}
                    public int getResponseCode() throws IOException {
                        check(body.size()<96000 && body.toString("UTF-8").contains("vnd.shazam.sig"),"signature");
                        queries.incrementAndGet();
                        return 200;
                    }
                    public InputStream getInputStream() {
                        return new ByteArrayInputStream("{\"track\":{\"title\":\"NoiseFixture\",\"subtitle\":\"Test\"}}".getBytes());
                    }
                };
            }
        });
    }
    private AudioTrack noise() {
        short[] samples=new short[48000*2];
        Random random=new Random(963);
        for(int i=0;i<samples.length;i++) samples[i]=(short)(random.nextInt(12001)-6000);
        AudioTrack player=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
            .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.length*2).build();
        check(player.write(samples,0,samples.length)==samples.length,"audio fixture");
        player.setLoopPoints(0,samples.length,-1);
        player.play();
        return player;
    }
    private void history(SharedPreferences prefs) throws Exception {
        LinearLayout recent=(LinearLayout)field(activity,"recentTerms");
        LinearLayout list=(LinearLayout)recent.getChildAt(1);
        check(list.getOrientation()==LinearLayout.VERTICAL && list.getChildCount()>=6,"history orientation");
        check(list.getChildAt(2).getTop()>list.getChildAt(0).getTop(),"stacked history");
        tap("删除搜索记录 测试第1条");
        check(!prefs.getString("terms","").contains("测试第1条"),"delete");
        tap("搜索历史");
        waitFor("测试第7条",3000);
        tap("关闭");
        out.putString("history","PASS rows, remove, full history");
    }
    @Override public void onCreate(Bundle args) {super.onCreate(args); start();}
    @Override public void onStart() {
        Context ctx=getTargetContext();
        if(!Build.PRODUCT.startsWith("sdk_")) {finish(0,out);return;}
        SharedPreferences prefs=ctx.getSharedPreferences("search-history",0);
        String original=prefs.getString("terms",null);
        AudioTrack player=null;
        int code=0;
        try {
            mockLookup();
            JSONArray terms=new JSONArray();
            for(int i=1;i<=7;i++) terms.put("测试第"+i+"条");
            prefs.edit().putString("terms",terms.toString()).commit();
            ui=getUiAutomation();
            activity=startActivitySync(new Intent().setClassName(ctx,"local.musicdl.player.MainActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor("听歌识曲",5000);
            history(prefs);
            tap("听歌识曲");
            tap("外部声音");
            waitFor("正在听麦克风",4000);
            tap("取消");
            check(field(activity,"recognitionDialog")==null && queries.get()==0,"cancelled mic");
            out.putString("mic","PASS open and cancel");
            tap("听歌识曲");
            tap("手机内部声音");
            tap("android:id/button2");
            check(field(activity,"recognitionDialog")==null,"declined consent");
            out.putString("decline","PASS");
            player=noise();
            tap("听歌识曲");
            tap("手机内部声音");
            tap("android:id/button1");
            waitFor("正在听手机内部声音",5000);
            SystemClock.sleep(1000);
            ui.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME);
            SystemClock.sleep(11500);
            ctx.startActivity(new Intent().setClassName(ctx,"local.musicdl.player.MainActivity")
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));
            waitFor("NoiseFixture",6500);
            check(queries.get()==1,"one lookup");
            out.putString("internal","PASS background capture, fingerprint, mock response, return");
            code=-1;
        } catch(Throwable e) {out.putString("error",e.toString());}
        finally {
            if(player!=null) player.release();
            prefs.edit().putString("terms",original).commit();
            if(activity!=null) runOnMainSync(activity::finish);
            finish(code,out);
        }
    }
}
