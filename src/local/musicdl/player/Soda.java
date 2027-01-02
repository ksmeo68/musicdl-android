package local.musicdl.player;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Resolve catalog entries independently of playback entitlements. Never index signed media URLs. */
final class Soda {
    static final String CLIENT = "SodaMusicClient";
    static final String PUBLIC = "汽水音乐 · 公开歌单";
    static final String RESTRICTED = "汽水未提供可保存的完整文件，请在汽水查看下载权限。";
    private static final String HOME = "https://music.douyin.com/qishui/share/";
    private static final String UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36";
    private static final Pattern ROUTER = Pattern.compile("_ROUTER_DATA\\s*=\\s*\\{");
    private static final Pattern DOMAIN = Pattern.compile("(?i)(?:qishui\\.douyin\\.com/|(?:music\\.|www\\.|m\\.)?douyin\\.com/qishui/)");
    private static final Pattern REF = Pattern.compile("(?i)(?<![a-z0-9_.@/-])(?:https?://)?"
        + "(?:qishui\\.douyin\\.com/s/([a-z0-9_-]{4,64})(?=/|[?#\\s]|$)"
        + "|(?:music\\.|www\\.|m\\.)?douyin\\.com/qishui/(?:share/)?(track|playlist)([a-z0-9_/?=&%+.#~-]+))");
    private static final Pattern NUMBER = Pattern.compile("^[1-9][0-9]{14,19}$");

    static boolean matches(String text) { return DOMAIN.matcher(text).find(); }
    static String page(String id) { return HOME+"track?track_id="+id; }

    static String reference(String text) throws IOException {
        Matcher m=REF.matcher(text);
        if (m.find()) {
            if (m.group(1)!=null) return "https://qishui.douyin.com/s/"+m.group(1)+"/";
            String type=m.group(2).toLowerCase(Locale.ROOT);
            Matcher id=Pattern.compile("(?:^/|[?&]"+type+"_id=)([1-9][0-9]{14,19})(?=[/?&#]|$)").matcher(m.group(3));
            if (id.find()) return HOME+type+"?"+type+"_id="+id.group(1);
        }
        throw new IOException("请使用汽水音乐的单曲或歌单分享链接。");
    }

    private static Map<String,String> headers() {
        Map<String,String> h=new HashMap<>();
        h.put("User-Agent",UA);
        h.put("Accept-Encoding","identity");
        return h;
    }

    private static JSONObject share(String link) throws IOException {
        HttpURLConnection c;
        try {
            c=Douyin.open(link,headers(),false);
        } catch (UnknownHostException | SocketTimeoutException first) {
            // Some short links change hosts. Allow a single retry for transient DNS/network failures.
            c=Douyin.open(link,headers(),false);
        } catch (IOException e) {
            throw new IOException("暂时无法打开汽水分享，请检查链接或稍后重试。",e);
        }
        try {
            String destination=reference(c.getURL().toString());
            if (!destination.startsWith(HOME) || (link.startsWith(HOME) && !destination.equals(link)))
                throw new IOException("汽水分享页与原链接不一致。");
            try (InputStream in=c.getInputStream(); ByteArrayOutputStream out=new ByteArrayOutputStream()) {
                byte[] b=new byte[16384];
                for (int n;(n=in.read(b))!=-1;) {
                    if (out.size()+n>6*1024*1024) throw new IOException("汽水歌单过大，请使用单曲链接。");
                    out.write(b,0,n);
                }
                return parsePage(new String(out.toByteArray(),StandardCharsets.UTF_8),destination);
            }
        } finally {c.disconnect();}
    }

    static JSONObject parsePage(String html,String destination) throws IOException {
        Matcher m=ROUTER.matcher(html);
        if (!m.find()) throw new IOException("汽水分享页未提供曲目信息，请检查链接。");
        try {
            JSONObject data=((JSONObject)new JSONTokener(html.substring(m.end()-1)).nextValue()).getJSONObject("loaderData");
            if (destination.startsWith(HOME+"track?")) {
                JSONObject option=data.getJSONObject("track_page").getJSONObject("audioWithLyricsOption");
                if (page(option.getJSONObject("trackInfo").getString("id")).equals(destination)) return option;
            } else {
                JSONObject list=data.getJSONObject("playlist_page");
                if (destination.equals(HOME+"playlist?playlist_id="+list.getJSONObject("playlistInfo").getString("id"))) return list;
            }
        } catch(JSONException | ClassCastException e) { throw new IOException("汽水未返回有效的单曲或歌单。",e); }
        throw new IOException("汽水作品编号不匹配。");
    }

    private static MusicSources.Track track(JSONObject info,boolean limited) {
        if (info==null) return null;
        String id=info.optString("id","");
        String title=Douyin.clean(info.optString("name",""),90);
        if (!NUMBER.matcher(id).matches() || title.isEmpty()) return null;
        List<String> names=new ArrayList<>();
        JSONArray artists=info.optJSONArray("artists");
        if (artists!=null) for(int i=0;i<artists.length() && names.size()<6;i++) {
            JSONObject a=artists.optJSONObject(i);
            if (a!=null && !a.optString("name","").isEmpty()) names.add(Douyin.clean(a.optString("name"),40));
        }
        long seconds=Math.max(0,Math.min(86400,info.optLong("duration")/1000));
        return new MusicSources.Track(MusicSources.Source.SODA,id,title,String.join("、",names),
                (int)seconds,"",limited?PUBLIC:"汽水音乐","");
    }

    private static void collect(JSONArray entries, Map<String,MusicSources.Track> out,boolean limited) {
        if (entries==null) return;
        for(int i=0;i<entries.length() && out.size()<1000;i++) {
            JSONObject entry=entries.optJSONObject(i);
            if (entry==null) continue;
            JSONObject entity=entry.optJSONObject("entity");
            MusicSources.Track t=track((entity==null?entry:entity).optJSONObject("track"),limited);
            if(t!=null) out.putIfAbsent(t.id,t);
        }
    }

    static List<MusicSources.Track> catalog(JSONObject json) {
        Map<String,MusicSources.Track> out=new LinkedHashMap<>();
        JSONArray groups=json.optJSONArray("result_groups");
        if(groups!=null) for(int i=0;i<groups.length();i++) {
            JSONObject group=groups.optJSONObject(i);
            if (group!=null) collect(group.optJSONArray("data"),out,false);
        }
        return new ArrayList<>(out.values());
    }

    // Public recommendations, car music and pop. Fetch only when the catalog fails.
    private static final String[] PLAYLISTS={"7649633511712636971","7454415282087084067","7397883069476257828"};
    private static final Map<String,MusicSources.Track> recent=new LinkedHashMap<>();
    private static volatile List<MusicSources.Track> publicList=Collections.emptyList();
    private static long loaded;

    private static synchronized List<MusicSources.Track> publicTracks() {
        long now=android.os.SystemClock.elapsedRealtime();
        if (loaded>0 && now-loaded< (publicList.isEmpty()?30000:1800000)) return publicList;
        Map<String,MusicSources.Track> out=new LinkedHashMap<>();
        for(String id:PLAYLISTS) {
            if(Thread.currentThread().isInterrupted() || android.os.SystemClock.elapsedRealtime()-now>12000) break;
            try { collect(share(HOME+"playlist?playlist_id="+id).optJSONArray("medias"),out,true); }
            catch(IOException ignored) {}
        }
        publicList=new ArrayList<>(out.values());
        loaded=android.os.SystemClock.elapsedRealtime();
        return publicList;
    }

    static String normalized(String s) {
        return java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[\\p{Z}\\p{P}\\s]+","");
    }

    static List<MusicSources.Track> search(String text) throws IOException {
        if (matches(text)) {
            JSONObject data=share(reference(text));
            Map<String,MusicSources.Track> out=new LinkedHashMap<>();
            MusicSources.Track t=track(data.optJSONObject("trackInfo"),false);
            if(t!=null) out.put(t.id,t);
            else collect(data.optJSONArray("medias"),out,false);
            if(out.isEmpty()) throw new IOException("分享页没有可显示的曲目。");
            synchronized(recent) {
                for(MusicSources.Track item:out.values()) {
                    recent.put(item.id,item);
                    if(recent.size()>1000) recent.remove(recent.keySet().iterator().next());
                }
            }
            return new ArrayList<>(out.values());
        }
        String q=normalized(text);
        if (q.isEmpty()) throw new IOException("请输入歌名或歌手。");
        try {
            String response=MusicSources.read("https://api.qishui.com/luna/search/track?aid=386088&app_name=luna&cursor=0&count=20&q="
                + URLEncoder.encode(text,"UTF-8"),headers());
            if (!response.trim().isEmpty()) {
                List<MusicSources.Track> found=catalog(new JSONObject(response));
                if(!found.isEmpty()) return found;
            }
        } catch (IOException | JSONException ignored) {}
        Map<String,MusicSources.Track> candidates=new LinkedHashMap<>();
        synchronized(recent) { candidates.putAll(recent); }
        for(MusicSources.Track item:publicTracks()) candidates.putIfAbsent(item.id,item);
        if(candidates.isEmpty()) throw new IOException("汽水曲库暂不可用，请粘贴单曲或歌单分享链接。");
        String[] tokens=text.toLowerCase(Locale.ROOT).split("\\s+");
        List<MusicSources.Track> hits=new ArrayList<>();
        for(MusicSources.Track candidate:candidates.values()) {
            String hay=normalized(candidate.title+" "+candidate.artist);
            boolean matches=true;
            for(String token:tokens) if(!hay.contains(normalized(token))) {matches=false;break;}
            if(matches) hits.add(PUBLIC.equals(candidate.label) ? candidate :
                new MusicSources.Track(MusicSources.Source.SODA,candidate.id,candidate.title,candidate.artist,
                        candidate.seconds,"","汽水音乐 · 最近打开",""));
        }
        hits.sort(Comparator.comparingInt(t -> normalized(t.title).equals(q)?0:1));
        if(hits.isEmpty()) throw new IOException("全站搜索暂不可用，公开歌单和本次打开的曲目里没有匹配。可粘贴汽水分享链接。");
        return new ArrayList<>(hits.subList(0,Math.min(30,hits.size())));
    }

    // Playback URLs, previews and encrypted streams are never treated as downloadable files.
    static MusicSources.Media download(MusicSources.Track track) throws IOException {
        return file(share(page(track.id)),track);
    }

    static MusicSources.Media file(JSONObject option,MusicSources.Track track) throws IOException {
        if (!track.id.equals(option.optString("track_id"))) throw new IOException("汽水曲目编号不匹配。");
        if ("pay".equals(option.optString("group_download_level")))
            throw new IOException("汽水标注为付费下载，请在汽水音乐里查看账号权限。");
        if (!"free".equals(option.optString("group_download_level")) || option.optBoolean("encrypt",true)
                || !option.optBoolean("allow_download") || option.optBoolean("is_preview")) throw new IOException(RESTRICTED);
        String link=option.optString("download_url","");
        if(link.isEmpty()) throw new IOException(RESTRICTED);
        URL url=new URL(link);
        if(!Douyin.allowed(url,true)) throw new IOException(RESTRICTED);
        String format=option.optString("download_format","").toLowerCase(Locale.ROOT);
        if(format.isEmpty()) format=url.getPath().substring(url.getPath().lastIndexOf('.')+1).toLowerCase(Locale.ROOT);
        if (!format.matches("mp3|m4a|flac")) throw new IOException(RESTRICTED);
        String mime=format.equals("mp3")?"audio/mpeg":format.equals("m4a")?"audio/mp4":"audio/flac";
        return new MusicSources.Media(Collections.singletonList(link),headers(),mime,"."+format,track.seconds);
    }
}
