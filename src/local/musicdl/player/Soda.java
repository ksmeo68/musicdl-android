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
        JSONObject base=info.optJSONObject("base_info");
        if(base!=null) {
            JSONObject related=info.optJSONObject("related_info");
            return trackFields(base,related==null?null:related.optJSONArray("artist_links"),base.optLong("duration_ms"),limited);
        }
        return trackFields(info,info.optJSONArray("artists"),info.optLong("duration"),limited);
    }

    private static MusicSources.Track trackFields(JSONObject info,JSONArray artists,long durationMs,boolean limited) {
        String id=info.optString("id","");
        String title=Douyin.clean(info.optString("name",""),90);
        if (!NUMBER.matcher(id).matches() || title.isEmpty()) return null;
        List<String> names=new ArrayList<>();
        // Both share pages and directory rows provide an array of named artists.
        if (artists!=null) for(int i=0;i<artists.length() && names.size()<6;i++) {
            JSONObject a=artists.optJSONObject(i);
            if (a!=null && !a.optString("name","").isEmpty()) names.add(Douyin.clean(a.optString("name"),40));
        }
        long seconds=Math.max(0,Math.min(86400,durationMs/1000));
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

    // Public track directory used by the in-car catalog. No user ID, credentials or playback requests.
    private static final String DIRECTORY = "https://open.douyin.com/api/luna/v1/platform/search/"
        + "?aid=765213&app_id=765213&app_name=luna_music_car&version_code=101035&version_name=1.1.35"
        + "&channel=byd&sdk_aid=753999&caller_name=luna_open_sdk&luna_sdk_version_code=101033"
        + "&sdk_version_name=1.1.33&sdk_channel=byd&device_platform=android";

    static final class Page extends AbstractList<MusicSources.Track> {
        private final List<MusicSources.Track> songs;
        private final String term, searchId, cursor;
        Page(List<MusicSources.Track> songs,String term,String searchId,String cursor) {
            this.songs=songs; this.term=term; this.searchId=searchId; this.cursor=cursor;
        }
        public int size() { return songs.size(); }
        public MusicSources.Track get(int index) { return songs.get(index); }
        boolean hasMore() { return !cursor.isEmpty(); }
        Page next() throws IOException {
            if (!hasMore()) throw new IOException("没有更多曲目。");
            return directory(term,searchId,cursor);
        }
    }

    static Page parseDirectory(JSONObject response,String term,String searchId,String cursor) throws IOException {
        JSONObject data=response.optJSONObject("data");
        JSONArray groups=data==null?null:data.optJSONArray("result_groups");
        if(response.optInt("err_no",-1)!=0 || groups==null)
            throw new IOException("汽水曲库未返回有效结果。");
        String next="";
        boolean nonempty=false;
        for(int i=0;i<groups.length();i++) {
            JSONObject group=groups.optJSONObject(i);
            if(group==null) continue;
            JSONArray rows=group.optJSONArray("data");
            if(rows==null || rows.length()==0) continue;
            nonempty=true;
            String value=group.optString("next_cursor","");
            if(group.optBoolean("has_more") && value.matches("[1-9][0-9]{0,8}")
                    && Integer.parseInt(value)>Integer.parseInt(cursor)) next=value;
        }
        List<MusicSources.Track> songs=catalog(data);
        if(nonempty && songs.isEmpty()) throw new IOException("汽水曲库返回的曲目格式已变化。");
        return new Page(songs,term,searchId,next);
    }

    private static Page directory(String term,String searchId,String cursor) throws IOException {
        try {
            return requestPage(term,searchId,cursor);
        } catch (UnknownHostException | SocketTimeoutException | SocketException | EOFException transientError) {
            // Retry a dropped connection once, preserving the query and page boundary.
            if (Thread.currentThread().isInterrupted()) throw transientError;
            return requestPage(term,searchId,cursor);
        }
    }

    private static Page requestPage(String term,String searchId,String cursor) throws IOException {
        HttpURLConnection c=(HttpURLConnection)new URL(DIRECTORY).openConnection();
        try {
            byte[] body=new JSONObject().put("common_params",new JSONObject().put("user_id",""))
                .put("q",term).put("search_type","track").put("cursor",cursor)
                .put("search_method","input").put("search_id",searchId).put("from_search_id","")
                .put("search_scene","main").put("scene_name","search").toString().getBytes(StandardCharsets.UTF_8);
            c.setConnectTimeout(6500);
            c.setReadTimeout(8500);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type","application/json; charset=utf-8");
            c.setRequestProperty("User-Agent","musicdl-android/1.13.5");
            c.setFixedLengthStreamingMode(body.length);
            try(OutputStream output=c.getOutputStream()) { output.write(body); }
            if(c.getResponseCode()!=200) throw new IOException("汽水曲库暂时不可用。");
            try(InputStream input=c.getInputStream(); ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                byte[] buf=new byte[16384];
                for(int n;(n=input.read(buf))!=-1;) {
                    if(bytes.size()+n>4*1024*1024) throw new IOException("汽水搜索结果过大。");
                    bytes.write(buf,0,n);
                }
                if (bytes.size()==0) throw new EOFException("汽水曲库返回空响应。");
                return parseDirectory(new JSONObject(bytes.toString("UTF-8")),term,searchId,cursor);
            }
        } catch(JSONException e) { throw new IOException("汽水曲库未返回有效结果。",e); }
        finally { c.disconnect(); }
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
            return directory(text.trim(),UUID.randomUUID().toString(),"0");
        } catch (IOException unavailable) {
            if (Thread.currentThread().isInterrupted()) throw unavailable;
        }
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
            throw new IOException("汽水标注为付费下载。请在汽水音乐内查看账号权限，客户端离线缓存不能直接保存到 MusicDL。");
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
