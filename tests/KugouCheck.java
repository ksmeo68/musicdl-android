package local.musicdl.check;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.*;
import org.json.*;

/** No third-party music. Playback uses a loopback WAV of silence. Optional remote checks use metadata and HEAD only. */
public final class KugouCheck extends Instrumentation {
    private boolean network;
    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass("local.musicdl.player." + name);
    }
    private Object field(Object obj, String name) throws Exception {
        Field f = obj.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(obj);
    }
    private Object call(Object obj, String name, Object... args) throws Exception {
        Class<?> t = obj instanceof Class ? (Class<?>)obj : obj.getClass();
        for (Method m : t.getDeclaredMethods()) if (m.getName().equals(name) && m.getParameterCount()==args.length) {
            m.setAccessible(true);
            try { return m.invoke(obj instanceof Class ? null : obj,args); }
            catch (InvocationTargetException e) { throw (Exception)e.getCause(); }
        }
        throw new AssertionError(name);
    }
    private void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    private Object track(Object source,String hash) throws Exception {
        Constructor<?> ctor = type("MusicSources$Track").getDeclaredConstructor(source.getClass(),
            String.class,String.class,String.class,int.class,boolean.class);
        ctor.setAccessible(true);
        return ctor.newInstance(source,hash,"测试音效","",120,true);
    }
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        network = args!=null && "true".equals(args.getString("network"));
        start();
    }
    private static byte[] silence() {
        int size = 16000 * 2 * 8;
        java.nio.ByteBuffer data = java.nio.ByteBuffer.allocate(size+44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46464952).putInt(size+36).putInt(0x45564157).putInt(0x20746d66).putInt(16);
        data.putShort((short)1).putShort((short)1).putInt(16000).putInt(32000).putShort((short)2).putShort((short)16);
        data.putInt(0x61746164).putInt(size);
        return data.array();
    }
    private void stream(Object song, Bundle result) throws Exception {
        Activity a = startActivitySync(new Intent().setClassName(getTargetContext(),"local.musicdl.player.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SystemClock.sleep(1100);
        Object service = field(a,"service");
        try (ServerSocket server = new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"))) {
            byte[] wav = silence();
            List<String> paths = Collections.synchronizedList(new ArrayList<>());
            Thread worker = new Thread(() -> {
                while (!server.isClosed()) {
                    try(Socket s = server.accept()) {
                        s.setSoTimeout(4000);
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String line = in.readLine();
                        if (line==null) continue;
                        boolean bad = line.contains("/bad");
                        paths.add(bad ? "bad" : "ok");
                        while ((line = in.readLine()) != null && !line.isEmpty()) {}
                        OutputStream out = s.getOutputStream();
                        String header = bad ? "404 Not Found\r\nContent-Length: 0" :
                            "200 OK\r\nContent-Type: audio/wav\r\nContent-Length: "+wav.length;
                        out.write(("HTTP/1.1 "+header+"\r\nConnection: close\r\n\r\n").getBytes("US-ASCII"));
                        if (!bad) out.write(wav);
                    } catch (IOException ignored) {}
                }
            });
            worker.setDaemon(true);
            worker.start();
            String base = "http://127.0.0.1:"+server.getLocalPort();
            Constructor<?> make = type("MusicSources$Media").getDeclaredConstructor(List.class,Map.class,String.class,String.class,int.class);
            make.setAccessible(true);
            Object media = make.newInstance(Arrays.asList(base+"/bad",base+"/ok"),Collections.emptyMap(),"audio/wav",".wav",8);
            Constructor<?> ctor = type("PreviewAudio").getDeclaredConstructor(File.class,media.getClass());
            ctor.setAccessible(true);
            Object preview = ctor.newInstance(null,media);
            check(!(Boolean)call(preview,"canSave"),"stream marked downloadable");
            try {
                call(type("SongDownloads"),"save",getTargetContext(),song,preview);
                throw new AssertionError("saved a stream");
            } catch(IOException expected) { check(expected.getMessage().contains("试听"),"wrong save error"); }
            runOnMainSync(() -> {
                try { call(service,"playPreview",song,preview,"测试"); }
                catch(Exception e) {throw new IllegalStateException(e);}
            });
            for(int i=0;i<80 && (Integer)call(service,"position")<300;i++) SystemClock.sleep(200);
            check(paths.contains("bad") && paths.contains("ok") && (Integer)call(service,"position")>=300,
                "fallback failed " + paths + " " + call(service,"status"));
            runOnMainSync(() -> {
                try { call(service,"close"); call(preview,"release"); }
                catch(Exception e) {throw new IllegalStateException(e);}
            });
            result.putString("backupAndSaveIsolation","PASS");
        }
    }
    private void probe(Object source,Bundle result) throws Exception {
        List<Object> rows = new ArrayList<>();
        for(String q : new String[]{"白噪音 纯雨声","下雨声","纯白噪音"}) {
            rows.addAll((List<?>)call(type("MusicSources"),"search",source,q));
            boolean foundFree = false;
            for (Object row:rows) if (!(Boolean)field(row,"kugouPaid") && field(row,"title").toString().matches(".*(雨声|白噪音).*")) foundFree=true;
            if(foundFree) break;
        }
        result.putInt("search",rows.size());
        int found=0;
        for(Object row:rows) {
            if (!field(row,"title").toString().matches(".*(雨声|白噪音).*")) continue;
            boolean paid = (Boolean)field(row,"kugouPaid");
            String key = paid ? "marked" : "free";
            if(result.containsKey(key)) continue;
            try {
                Object stream=call(type("MusicSources"),"kugouPreview",row);
                List<?> urls=(List<?>)field(stream,"urls");
                String status = "no response";
                for(Object address:urls) {
                    HttpURLConnection c=(HttpURLConnection)new URL((String)address).openConnection();
                    try {
                        c.setRequestMethod("HEAD"); c.setInstanceFollowRedirects(false);
                        c.setConnectTimeout(5000);c.setReadTimeout(5000);
                        Map<?,?> headers=(Map<?,?>)field(stream,"headers");
                        for(Object h:headers.keySet()) c.setRequestProperty(h.toString(),headers.get(h).toString());
                        status=c.getResponseCode()+" "+c.getContentType()+" "+c.getContentLengthLong();
                        if(c.getResponseCode()==200){found++;break;}
                    } finally {c.disconnect();}
                }
                result.putString(key, status);
            } catch(Exception ex) {result.putString(key,ex.getClass().getSimpleName());}
            if (!paid) {
                try {
                    Object full = call(type("MusicSources"),"resolve",row);
                    List<?> files=(List<?>)field(full,"urls");
                    result.putInt("freeDownloadCandidates",files.size());
                    if(!files.isEmpty()) {
                        HttpURLConnection c=(HttpURLConnection)new URL((String)files.get(0)).openConnection();
                        try {
                            c.setRequestMethod("HEAD");
                            c.setInstanceFollowRedirects(false);
                            c.setConnectTimeout(5000);
                            c.setReadTimeout(5000);
                            result.putString("freeDownload", c.getResponseCode()+" "+c.getContentType()+" "+c.getContentLengthLong());
                        } finally { c.disconnect(); }
                    }
                } catch(Exception e) {result.putString("freeDownload", e.getClass().getSimpleName());}
            }
            if (result.containsKey("marked") && result.containsKey("free")) break;
        }
        result.putInt("reachable",found);
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        try {
            Field kugou=type("MusicSources$Source").getField("KUGOU");
            kugou.setAccessible(true);
            Object source=kugou.get(null);
            String hash="1234567890abcdef1234567890abcdef";
            Object song=track(source,hash);
            JSONObject info = new JSONObject().put("hash",hash.toUpperCase(Locale.ROOT))
                .put("status",1).put("pay_type",0).put("timeLength",120).put("url","https://a.kugou.com/a")
                .put("backup_url",new JSONArray().put("//b.kugou.com/b").put("https://bad.invalid/a").put("https://a.kugou.com/a"));
            Class<?> sources=type("MusicSources");
            Map<String,String> headers=Collections.emptyMap();
            Object media=call(sources,"kugouPlayback",info,song,headers);
            check(((List<?>)field(media,"urls")).size()==2,"backup");
            check(!(Boolean)field(media,"preview"),"wrong clip flag");
            info.put("timeLength",30000);
            check((Boolean)field(call(sources,"kugouPlayback",info,song,headers),"preview"),"clip");
            check(call(sources,"kugouPlayback",info.put("status",0),song,headers)==null,"denial");
            check(call(sources,"kugouPlayback",info.put("status",1).put("pay_type",3),song,headers)==null,"restricted");
            try {
                call(sources,"kugouPlayback",info.put("pay_type",0).put("hash","wrong"),song,headers);
                throw new AssertionError("wrong version");
            } catch(IOException expected) {}
            result.putString("parser","PASS");
            stream(song,result);
            if(network) probe(source,result);
            finish(-1,result);
        } catch(Throwable e) {
            result.putString("error",android.util.Log.getStackTraceString(e)); finish(0,result);
        }
    }
}
