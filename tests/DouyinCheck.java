package local.musicdl.check;

import android.app.Instrumentation;
import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Bundle;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Emulator only. The offline test APK needs a generated 3s video+AAC asset named tone.mp4.
 * Optional metadata mode reads a share page only, never media. */
public final class DouyinCheck extends Instrumentation {
    private static final String ID = "7345678901234567890";
    private static final String PAGE = "<script>window._ROUTER_DATA = {\"loaderData\":{\"video_(id)/page\":"
        + "{\"videoInfoRes\":{\"item_list\":[{\"aweme_id\":\"999\"},{\"aweme_id\":\""+ID+"\","
        + "\"author\":{\"nickname\":\"Test\"},\"desc\":\"Fixture\",\"music\":{\"play_url\":\"no\"},"
        + "\"video\":{\"duration\":3000,\"play_addr\":{\"url_list\":[\"https://t.douyinvod.com/fixture.mp4\"]}}}]}}}};</script>";
    private Bundle args;

    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass("local.musicdl.player."+name);
    }
    private static Object call(Class<?> c, String name, Object... params) throws Exception {
        for (Method m:c.getDeclaredMethods()) if(m.getName().equals(name) && m.getParameterCount()==params.length) {
            m.setAccessible(true);
            return m.invoke(null,params);
        }
        throw new NoSuchMethodException(name);
    }
    private static Object field(Object o,String name) throws Exception {
        Field f=o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o);
    }
    private static void check(boolean ok) { if(!ok) throw new AssertionError(); }

    private void mockHttp() {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL u) {
                return new HttpURLConnection(u) {
                    public void connect() {}
                    public void disconnect() {}
                    public boolean usingProxy() { return false; }
                    public int getResponseCode() { return url.getHost().equals("v.douyin.com") ? 302 : 200; }
                    public String getHeaderField(String k) {
                        String kind=url.getPath().equals("/SoundTest/") ? "music" : "video";
                        return "Location".equalsIgnoreCase(k) ? "https://www.iesdouyin.com/share/"+kind+"/"+ID+"/?x=y" : null;
                    }
                    public InputStream getInputStream() throws IOException {
                        if (url.getPath().equals("/web/api/v2/music/info/") && url.getQuery().equals("music_id="+ID)) {
                            String json="{\"status_code\":0,\"music_info\":{\"mid\":\""+ID+"\",\"title\":\"Test sound\","
                                + "\"author\":\"Example\",\"duration\":34,\"status\":1}}";
                            return new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
                        }
                        if(url.getPath().equals("/share/video/"+ID+"/"))
                            return new ByteArrayInputStream(PAGE.getBytes(StandardCharsets.UTF_8));
                        if(url.getPath().equals("/fixture.mp4")) return getContext().getAssets().open("tone.mp4");
                        throw new AssertionError("unexpected network request");
                    }
                };
            }
        });
    }
    @Override public void onCreate(Bundle args) { super.onCreate(args); this.args=args; start(); }
    @Override public void onStart() {
        Bundle r=new Bundle();
        try {
            check(android.os.Build.PRODUCT.startsWith("sdk_"));
            Class<?> dy=type("Douyin");
            if(args.containsKey("share")) {
                String text=new String(android.util.Base64.decode(args.getString("share"),android.util.Base64.URL_SAFE),StandardCharsets.UTF_8);
                Context ctx=getTargetContext();
                String before=ctx.getSharedPreferences("search-history",0).getString("terms",null);
                android.app.Activity activity=startActivitySync(new android.content.Intent()
                    .setClassName(ctx,"local.musicdl.player.MainActivity").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                try {
                    Method search=activity.getClass().getDeclaredMethod("search",String.class);
                    search.setAccessible(true);
                    runOnMainSync(()->{
                        try { search.invoke(activity,text); } catch(Exception e){throw new RuntimeException(e);}
                    });
                    for(int i=0;i<210 && (Integer)field(activity,"searchesRemaining")!=0;i++) {
                        android.os.SystemClock.sleep(150);
                        waitForIdleSync();
                    }
                    List<?> hits=(List<?>)field(activity,"tracks");
                    if(hits.size()!=1) throw new AssertionError(field(activity,"failures"));
                    Object t=hits.get(0);
                    check((Boolean)call(dy,"isSound",t));
                    check(java.util.Objects.equals(before,ctx.getSharedPreferences("search-history",0).getString("terms",null)));
                    r.putString("sound",field(t,"title")+" / "+field(t,"artist")+" / "+field(t,"seconds")+"s / "+field(t,"id"));
                    r.putString("ui",((android.widget.TextView)field(activity,"note")).getText().toString());
                } finally {runOnMainSync(activity::finish);}
                finish(-1,r);return;
            }
            if(args.containsKey("metadata")) {
                Object info=call(dy,"lookup",call(dy,"reference",args.getString("metadata")));
                r.putString("id",field(field(info,"track"),"id").toString());
                if(field(info,"video")!=null) r.putInt("urls",((List<?>)field(field(info,"video"),"urls")).size());
                finish(-1,r); return;
            }
            check(ID.equals(call(dy,"reference","https://www.douyin.com/video/"+ID+"?a=b")));
            check(ID.equals(call(dy,"reference","https://www.douyin.com/user/test?modal_id="+ID)));
            for(String bad:new String[]{"https://v.douyin.com.invalid/token/","https://live.douyin.com/123","https://www.douyin.com/note/"+ID}) {
                try { call(dy,"reference",bad); throw new AssertionError(); }
                catch(InvocationTargetException e){check(e.getCause() instanceof IOException);}
            }
            for(String bad:new String[]{PAGE.replace(ID,"0"),PAGE.replace("\"desc\":","\"allow_download\":false,\"desc\":"),
                    PAGE.replace("t.douyinvod.com","127.0.0.1"),"no data"}) {
                try { call(dy,"parse",ID,bad); throw new AssertionError(); }
                catch(InvocationTargetException e){check(e.getCause() instanceof IOException);}
            }
            check((Boolean)call(type("SharedPlaylist"),"validKey","DOUYIN:"+ID));
            check((Boolean)call(type("MusicSources"),"isBiliReference","https://b23.tv/Foo123"));
            MediaExtractor source = new MediaExtractor();
            try (android.content.res.AssetFileDescriptor fd=getContext().getAssets().openFd("tone.mp4")) {
                source.setDataSource(fd);
                for (int i=0;i<source.getTrackCount();i++) {
                    String mime=source.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                    source.selectTrack(i);
                    r.putString("source"+i, mime+" time="+source.getSampleTime()+" size="+source.getSampleSize());
                    source.unselectTrack(i);
                }
            } finally {source.release();}
            mockHttp();
            Object platform=null;
            for(Object option:type("MusicSources$Source").getEnumConstants()) if ("DOUYIN".equals(option.toString())) platform=option;
            check(platform.toString().equals("DOUYIN"));
            String keySound="music/"+ID;
            String share="5- @测试创作的原声 >> https\\://v.douyin.com/SoundTest/ 1@example.com :5pm";
            check(keySound.equals(call(dy,"reference","https://www.douyin.com/music/"+ID+"?modal_id="+ID)));
            check(keySound.equals(call(dy,"reference","https://www.iesdouyin.com/share/music/"+ID+"/")));
            check(("https://www.douyin.com/music/"+ID).equals(call(dy,"page",keySound)));
            Object sound=((List<?>)call(type("MusicSources"),"search",platform,share)).get(0);
            check(keySound.equals(field(sound,"id")) && "Test sound".equals(field(sound,"title")));
            check("Example".equals(field(sound,"artist")) && field(sound,"seconds").equals(34));
            for(String invalid:new String[]{"{}","{\"status_code\":0,\"music_info\":{\"mid\":\"999\"}}",
                    "{\"status_code\":0,\"music_info\":{\"mid\":\""+ID+"\",\"status\":0}}"}) {
                try {call(dy,"parseSound",ID,invalid); throw new AssertionError();}
                catch(InvocationTargetException e){check(e.getCause() instanceof IOException);}
            }
            r.putString("sound","PASS escaped link, redirect, full URLs, metadata and ID validation");
            String text="复制打开抖音 #演示 https://v.douyin.com/Ab-_0123/ 01/01";
            Object track=((List<?>)call(type("MusicSources"),"search",platform,text)).get(0);
            check(ID.equals(field(track,"id")) && "Fixture".equals(field(track,"title")));
            Context ctx=getTargetContext();
            Object audio=call(type("PreviewAudio"),"load",track,ctx.getCacheDir(),(BooleanSupplier)()->false,"");
            File f=(File)field(audio,"file");
            MediaExtractor ex=new MediaExtractor();
            try {
                ex.setDataSource(f.getPath());
                MediaFormat fmt=ex.getTrackFormat(0);
                check(ex.getTrackCount()==1 && "audio/mp4a-latm".equals(fmt.getString(MediaFormat.KEY_MIME)));
                check(fmt.getLong(MediaFormat.KEY_DURATION)>2800000);
            } finally {ex.release();}
            String key="DOUYIN:"+ID;
            check(!ctx.getSharedPreferences("downloads",0).contains(key));
            Object saved=call(type("SongDownloads"),"save",ctx,track,audio);
            android.net.Uri savedUri=android.net.Uri.parse((String)field(saved,"uri"));
            try {
                check("audio/mp4".equals(ctx.getContentResolver().getType(savedUri)));
                check(call(type("SongDownloads"),"existing",ctx,track)!=null);
                r.putString("storage","PASS MediaStore save and reuse");
            } finally {
                ctx.getContentResolver().delete(savedUri,null,null);
                for(String prefs:new String[]{"downloads","download-labels"})
                    ctx.getSharedPreferences(prefs,0).edit().remove(key).commit();
            }
            Method release=audio.getClass().getDeclaredMethod("release"); release.setAccessible(true);release.invoke(audio);
            check(!f.exists());
            r.putString("fixture","PASS link, redirect, metadata, restrictions, AAC-only M4A, cleanup");
            android.content.ContentResolver resolver=ctx.getContentResolver();
            android.content.ContentValues values=new android.content.ContentValues();
            values.put("_display_name","Test-"+System.nanoTime()+".mp4");
            values.put("mime_type","video/mp4");
            android.net.Uri uri=resolver.insert(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values);
            check(uri!=null);
            try {
                try(InputStream in=getContext().getAssets().open("tone.mp4");OutputStream out=resolver.openOutputStream(uri)) {
                    byte[] bytes=new byte[4096];
                    for (int n;(n=in.read(bytes))!=-1;) out.write(bytes,0,n);
                }
                Class<?> src=type("MusicSources$Source");
                Object local=null;
                for(Object sourceType:src.getEnumConstants()) if(sourceType.toString().equals("VIDEO")) local=sourceType;
                Constructor<?> ctor=track.getClass().getDeclaredConstructor(src,String.class,String.class,String.class,
                    int.class,String.class,String.class,String.class);
                ctor.setAccessible(true);
                Object v=ctor.newInstance(local,"test","Fixture","",0,"","本机视频",uri.toString());
                Object picked=call(type("PreviewAudio"),"localVideo",ctx,v,(BooleanSupplier)()->false);
                try {
                    check(((File)field(picked,"file")).length()>0);
                    r.putString("local","PASS picker content URI");
                } finally { release.invoke(picked); }
            } finally {resolver.delete(uri,null,null);}
            finish(-1,r);
        }catch(Throwable e){r.putString("error",android.util.Log.getStackTraceString(e));finish(0,r);}
    }
}
