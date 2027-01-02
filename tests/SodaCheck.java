package local.musicdl.check;

import android.app.Instrumentation;
import android.os.Bundle;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

/** Disposable emulator. Online checks are catalog/metadata only. Audio uses a local test tone. */
public final class SodaCheck extends Instrumentation {
    private Bundle args;
    private Class<?> type(String name) throws Exception {
        return getTargetContext().getClassLoader().loadClass("local.musicdl.player."+name);
    }
    private static Object call(Class<?> c,String name,Object... params) throws Exception {
        for(Method m:c.getDeclaredMethods()) if(m.getName().equals(name) && m.getParameterCount()==params.length) {
            m.setAccessible(true);
            return m.invoke(null,params);
        }
        throw new NoSuchMethodException(name);
    }
    private static Object get(Object o,String key) throws Exception {
        Field f=o.getClass().getDeclaredField(key);f.setAccessible(true);return f.get(o);
    }
    private static void check(boolean yes) {if (!yes) throw new AssertionError();}
    private List<?> search(String text) throws Exception {
        return (List<?>)call(type("Soda"),"search",text);
    }

    private void fixture(String page) {
        URL.setURLStreamHandlerFactory(protocol -> !"https".equals(protocol) ? null : new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL u) {
                return new HttpURLConnection(u) {
                    public void connect() {}
                    public void disconnect() {}
                    public boolean usingProxy() {return false;}
                    public int getResponseCode() {return 200;}
                    public String getHeaderField(String k) {return null;}
                    public InputStream getInputStream() throws IOException {
                        if(url.getPath().equals("/qishui/share/track"))
                            return new ByteArrayInputStream(page.getBytes(StandardCharsets.UTF_8));
                        if(url.getPath().equals("/tone.m4a")) return getContext().getAssets().open("tone.m4a");
                        throw new AssertionError("Unexpected request");
                    }
                };
            }
        });
    }
    private static android.view.View findMore(android.view.View root) {
        if(root instanceof android.widget.Button && "更多汽水音乐结果".contentEquals(((android.widget.Button)root).getText())) return root;
        if(root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group=(android.view.ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++) {
                android.view.View child=findMore(group.getChildAt(i));
                if(child!=null) return child;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void checkScreen(Bundle r) throws Exception {
        android.content.Intent intent=new android.content.Intent(getTargetContext(),type("MainActivity"));
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        android.app.Activity a=startActivitySync(intent);
        try {
            Method search=a.getClass().getDeclaredMethod("search",String.class);
            search.setAccessible(true);
            runOnMainSync(()->{
                try {
                    ((java.util.Set<?>)get(a,"enabled")).clear();
                    java.util.Set<String> sources=(java.util.Set<String>)get(a,"extraEnabled");
                    sources.clear();
                    sources.add("SodaMusicClient");
                    search.invoke(a,"两个我们dj");
                } catch(Exception e){throw new RuntimeException(e);}
            });
            int[] counts={0,0};
            for(int step=0;step<2;step++) {
                final int index=step;
                for(int i=0;i<180 && counts[index]==0;i++) {
                    android.os.SystemClock.sleep(200);
                    runOnMainSync(()->{
                        try {
                            if((Integer)get(a,"searchesRemaining")!=0 || (Boolean)get(a,"loadingSoda")) return;
                            List<?> tracks=(List<?>)get(a,"tracks");
                            counts[index]=tracks.size();
                            if(index==0 && counts[0]>0) {
                                android.view.View more=findMore((android.view.View)get(a,"results"));
                                if(more!=null) more.performClick();
                            }
                        } catch(Exception e){throw new RuntimeException(e);}
                    });
                }
                check(counts[index]>0);
            }
            r.putString("screen",counts[0]+" -> "+counts[1]);
            check(counts[1]>counts[0]);
        } finally {runOnMainSync(a::finish);}
    }
    @Override public void onCreate(Bundle args){super.onCreate(args);this.args=args;start();}
    @Override public void onStart(){
        Bundle r=new Bundle();
        try {
            check(android.os.Build.PRODUCT.startsWith("sdk_"));
            if(args.containsKey("screen")) {checkScreen(r);finish(-1,r);return;}
            Class<?> soda=type("Soda");
            if(args.containsKey("metadata")) {
                String term=args.getString("metadata");
                String query=term.equals("night") ? "夜色" : term.equals("dj") ? "两个我们dj"
                    : term.equals("moon") ? "月亮代表我的心 邓丽君" : term;
                List<?> hits=search(query);
                if (!query.equals(term)) {
                    check(hits.getClass().getSimpleName().equals("Page"));
                    check((Integer)get(hits.get(0),"seconds")>0 && !get(hits.get(0),"artist").toString().isEmpty());
                    if(term.equals("moon")) check(get(hits.get(0),"artist").toString().contains("邓丽君"));
                    if(term.equals("dj")) {
                        check(get(hits.get(0),"title").toString().contains("两个我们"));
                        Method next=hits.getClass().getDeclaredMethod("next");
                        next.setAccessible(true);
                        List<?> more=(List<?>)next.invoke(hits);
                        java.util.Set<Object> ids=new java.util.HashSet<>();
                        for(Object t:hits) ids.add(get(t,"id"));
                        int count=ids.size();
                        for(Object t:more) ids.add(get(t,"id"));
                        check(ids.size()>count);
                        r.putInt("newOnPage2",ids.size()-count);
                    }
                }
                check(!hits.isEmpty());
                r.putInt("count",hits.size());
                Object t=hits.get(0);
                r.putString("first",get(t,"id")+" "+get(t,"title")+" "+get(t,"artist")+" "+get(t,"label"));
                if(term.equals("night")) check(get(t,"title").toString().contains("夜色"));
                if(term.contains("7383018997430667301")) {
                    check(get(t,"id").equals("7383018997430667301"));
                    try {
                        call(soda,"download",t);
                        r.putString("access","explicit file listed");
                    } catch(InvocationTargetException e) {
                        check(e.getCause() instanceof IOException);
                        r.putString("access",e.getCause().getMessage());
                    }
                }
                finish(-1,r);return;
            }
            final String id="7345678901234567890";
            String link="https://music.douyin.com/qishui/share/track?track_id="+id;
            check(call(soda,"reference","分享 https://m.douyin.com/qishui/track/"+id+"?z=3").equals(link));
            check(call(soda,"reference","复制 https://qishui.douyin.com/s/Abcde/ 试试").equals("https://qishui.douyin.com/s/Abcde/"));
            check(!(boolean)call(soda,"matches","https://v.douyin.com/Abcde/"));
            check((boolean)call(type("SharedPlaylist"),"validKey","SODA:"+id));
            JSONObject info=new JSONObject("{\"name\":\"Tone\",\"artists\":[{\"name\":\"Test\"}],\"duration\":3000}").put("id",id);
            String row="{\"entity\":{\"track\":"+info+"}}";
            JSONObject json=new JSONObject("{\"result_groups\":[{}, {\"data\":["+row+","+row+"]}]}");
            List<?> songs=(List<?>)call(soda,"catalog",json);
            check(songs.size()==1 && get(songs.get(0),"seconds").equals(3));
            Object track=songs.get(0);
            JSONObject detail=new JSONObject().put("base_info",new JSONObject().put("name","Tone")
                .put("id",id).put("duration_ms",3445)).put("related_info",
                    new JSONObject().put("artist_links",info.getJSONArray("artists")));
            JSONObject group=json.getJSONArray("result_groups").getJSONObject(1);
            group.getJSONArray("data").getJSONObject(0).getJSONObject("entity").put("track",detail);
            group.put("has_more",true).put("next_cursor","20");
            JSONObject envelope=new JSONObject().put("err_no",0).put("data",json);
            List<?> first=(List<?>)call(soda,"parseDirectory",envelope,"tone","sid","0");
            check(first.size()==1 && get(first,"cursor").equals("20"));
            check(get(first.get(0),"artist").equals("Test") && get(first.get(0),"seconds").equals(3));
            check(get(call(soda,"parseDirectory",envelope,"tone","sid","20"),"cursor").equals(""));
            try { call(soda,"parseDirectory",envelope.put("err_no",1),"tone","sid","0"); throw new AssertionError(); }
            catch(InvocationTargetException e){check(e.getCause() instanceof IOException);}
            JSONObject opt=new JSONObject().put("track_id",id).put("trackInfo",info).put("url","https://example.invalid/stream")
                .put("group_download_level","free").put("encrypt",false).put("allow_download",true);
            for(String blocked:new String[]{"no_download","paid","preview","encrypted","wrong_id","host"}) {
                JSONObject test=new JSONObject(opt.toString());
                if(!blocked.equals("no_download")) test.put("download_url","https://test.douyinvod.com/tone.m4a");
                if(blocked.equals("paid")) test.put("group_download_level","pay");
                if(blocked.equals("encrypted")) test.put("encrypt",true);
                if(blocked.equals("preview")) test.put("is_preview",true);
                if(blocked.equals("wrong_id")) test.put("track_id","123");
                if(blocked.equals("host")) test.put("download_url","https://invalid.example/tone.m4a");
                try {call(soda,"file",test,track);throw new AssertionError(blocked);}
                catch(InvocationTargetException e){check(e.getCause() instanceof IOException);}
            }
            opt.put("download_url","https://test.douyinvod.com/tone.m4a");
            fixture("window._ROUTER_DATA={\"loaderData\":{\"track_page\":{\"audioWithLyricsOption\":"+opt+"}}};");
            Object t=search(link).get(0);
            Constructor<?> ctor=type("TransferProgress").getDeclaredConstructor();
            ctor.setAccessible(true);
            Object audio=call(type("PreviewAudio"),"loadFull",t,getTargetContext().getCacheDir(),
                (BooleanSupplier)()->false,"",ctor.newInstance());
            File f=(File)get(audio,"file");
            check(f.length()>1000 && f.getName().endsWith(".m4a"));
            String key="SODA:"+id;
            android.content.Context ctx=getTargetContext();
            check(!ctx.getSharedPreferences("downloads",0).contains(key));
            Object saved=call(type("SongDownloads"),"save",ctx,t,audio);
            android.net.Uri uri=android.net.Uri.parse((String)get(saved,"uri"));
            try {
                check("audio/mp4".equals(ctx.getContentResolver().getType(uri)));
                check(call(type("SongDownloads"),"existing",ctx,t)!=null);
                r.putString("storage","PASS MediaStore and reuse");
            } finally {
                ctx.getContentResolver().delete(uri,null,null);
                for(String name:new String[]{"downloads","download-labels"})
                    ctx.getSharedPreferences(name,0).edit().remove(key).commit();
            }
            Method release=audio.getClass().getDeclaredMethod("release");
            release.setAccessible(true);release.invoke(audio);
            check(!f.exists());
            r.putString("fixture","PASS catalog, links, dedup, restrictions, synthetic file and cleanup");
            finish(-1,r);
        } catch(Throwable e) {
            while(e.getCause()!=null) e=e.getCause();
            r.putString("error",e.getClass().getName()+": "+String.valueOf(e.getMessage()).replaceAll("https?://\\S+","link"));
            finish(0,r);
        }
    }
}
