from __future__ import annotations

from collections import OrderedDict
from contextlib import suppress
from functools import lru_cache
from hashlib import sha256
from html import unescape
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse
from urllib.request import ProxyHandler, build_opener
import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import webbrowser

import av
import requests

ROOT = Path(__file__).resolve().parent
OUTPUT = ROOT.parent / "musicdl_outputs" / "图形界面"
RUNTIME = Path(os.environ.get("LOCALAPPDATA", tempfile.gettempdir())) / "musicdl-finder"
STATE = RUNTIME / "server.json"
UI_VERSION = 4
KUGOU_ACCOUNT = RUNTIME / "kugou-cookies.json"
SOURCES = {
    "kugou": ("酷狗音乐", "KugouMusicClient"),
    "kuwo": ("酷我音乐", "KuwoMusicClient"),
    "bili": ("哔哩哔哩", "BilibiliMusicClient"),
}
REFERERS = {
    "kugou": "https://www.kugou.com/",
    "kuwo": "https://www.kuwo.cn/",
    "bili": "https://www.bilibili.com/",
}
UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"


class FinderError(Exception):
    pass


def clean(value):
    return unescape(re.sub(r"<[^>]*>", "", str(value or ""))).strip()


def seconds(value):
    try:
        result = 0
        for part in str(value or 0).split(":"):
            result = result * 60 + int(float(part))
        return result // 1000 if result > 20000 else result
    except ValueError:
        return 0


def headers(source):
    return {"User-Agent": UA, "Referer": REFERERS[source]}


def get_json(url, source, params=None):
    for attempt in range(2):
        try:
            response = requests.get(url, params=params, headers=headers(source), timeout=(6, 12))
            if response.status_code == 412:
                raise FinderError("哔哩哔哩暂时限制了这次搜索，可以换一个来源，或稍后重试。")
            response.raise_for_status()
            break
        except (requests.ConnectionError, requests.Timeout, requests.HTTPError):
            if attempt:
                raise
            time.sleep(0.5)
    try:
        payload = response.json()
    except ValueError as exc:
        raise FinderError("平台返回了网页或验证页，请稍后重试，或换一个来源。") from exc
    if not isinstance(payload, dict):
        raise FinderError("平台没有返回可读取的结果。")
    if source == "bili" and payload.get("code", 0) != 0:
        raise FinderError("哔哩哔哩暂时没有返回结果，请稍后重试。")
    return payload


@lru_cache(maxsize=1)
def source_options():
    from musicdl import musicdl

    names = {
        "QQ": "QQ 音乐", "StreetVoice": "StreetVoice 街声", "Soda": "汽水音乐",
        "FiveSing": "5sing", "Netease": "网易云音乐", "Qianqian": "千千音乐",
        "Migu": "咪咕音乐", "Bodian": "波点音乐", "Joox": "JOOX", "ITunes": "iTunes",
        "AppleMusic": "Apple Music", "YouTube": "YouTube Music",
        "FMA": "Free Music Archive", "OpenGameArt": "OpenGameArt", "WikimediaCommons": "维基共享资源",
        "CCMixter": "ccMixter", "Ximalaya": "喜马拉雅", "Lizhi": "荔枝 FM",
        "Qingting": "蜻蜓 FM", "LRTS": "懒人听书", "MP3Juice": "MP3Juice",
        "GDStudio": "GD 音乐台", "MyFreeMP3": "MyFreeMP3", "JBSou": "聚合搜",
        "Gequbao": "歌曲宝", "Yinyuedao": "音乐岛", "Xiageba": "下歌吧",
        "Fangpi": "放屁音乐", "Gequhai": "歌曲海", "Yinyueku": "音乐库",
        "Gequke": "歌曲客", "Sgogo": "搜歌网",
    }
    other_names = {module for _, module in SOURCES.values()}
    options = dict(SOURCES)
    for key in musicdl.MusicClientBuilder.REGISTERED_MODULES:
        if key in other_names:
            continue
        name = key.removesuffix("MusicClient")
        options[key] = (names.get(name, name), key)
    return options


def client_for(source):
    from musicdl import musicdl

    name = source_options()[source][1]
    result_size = 20 if source in SOURCES else 8
    return musicdl.MusicClient(
        music_sources=[name],
        init_music_clients_cfg={
            name: {"search_size_per_source": result_size, "search_size_per_page": result_size,
                   "max_retries": 1, "auto_set_proxies": False},
        },
    ).music_clients[name]


def resolve_kugou(provider, raw):
    cookies = None
    if KUGOU_ACCOUNT.is_file():
        try:
            cookies = json.loads(KUGOU_ACCOUNT.read_text(encoding="utf-8-sig"))
            if not isinstance(cookies, dict) or not cookies.get("token") or not cookies.get("userid"):
                raise ValueError("incomplete account data")
        except (OSError, ValueError) as error:
            raise FinderError("电脑端酷狗登录文件无效，请检查自己的会员登录信息。") from error
    official = {"timeout": (5, 10)}
    if cookies:
        official["cookies"] = cookies
    song = None
    with suppress(Exception):
        song = provider._parsewithofficialapiv1(dict(raw), request_overrides=official)
    if getattr(song, "with_valid_download_url", False):
        return song
    if not cookies:
        with suppress(Exception):
            song = provider._parsewiththirdpartapis(dict(raw), {})
        if getattr(song, "with_valid_download_url", False):
            return song
    raise FinderError("电脑端已尝试从上游 musicdl 获取这个酷狗版本，暂时没有拿到可用的完整音频。")


def search_library_source(source, query):
    provider = client_for(source)
    tracks = provider.search(keyword=query, num_threadings=1, request_overrides={"timeout": (6, 12)})
    result = []
    seen = set()
    for track in tracks:
        candidates = track.episodes or [track]
        for item in candidates:
            title, artist, album = clean(item.song_name), clean(item.singers), clean(item.album)
            reference = str(item.identifier or item.download_url or "").strip()
            if not title or not reference or reference in seen:
                continue
            seen.add(reference)
            identifier = sha256(f"{source}:{reference}".encode()).hexdigest()[:24]
            result.append(({
                "id": identifier, "title": title, "artist": artist, "album": album,
                "seconds": seconds(item.duration_s), "source": source,
                "sourceLabel": source_options()[source][0], "url": "",
            }, item))
    return result


def search_catalog(source, query):
    if source not in SOURCES:
        return search_library_source(source, query)
    found = []
    if source == "bili":
        payload = get_json(
            "https://api.bilibili.com/x/web-interface/search/type",
            source,
            {"keyword": query, "search_type": "video", "page": 1},
        )
        for raw in (payload.get("data") or {}).get("result", []):
            if not isinstance(raw, dict) or not re.fullmatch(r"BV[a-zA-Z0-9]+", str(raw.get("bvid", ""))):
                continue
            found.append((raw.get("title"), raw.get("author"), "", raw.get("duration"), raw["bvid"],
                          "https://www.bilibili.com/video/" + raw["bvid"], raw))
    else:
        provider = client_for(source)
        url = provider._constructsearchurls(query)[0]
        payload = get_json(url, source)
        rows = (payload.get("data") or {}).get("lists", []) if source == "kugou" else payload.get("abslist", [])
        for raw in rows or []:
            if source == "kugou":
                key = raw.get("FileHash") or raw.get("FileHash".lower()) or raw.get("hash")
                found.append((raw.get("SongName") or raw.get("songname"),
                              raw.get("SingerName") or raw.get("singername"),
                              raw.get("AlbumName") or raw.get("album_name"),
                              raw.get("Duration") or raw.get("duration"), key, "", raw))
            else:
                key = str(raw.get("MUSICRID") or "").removeprefix("MUSIC_")
                found.append((raw.get("SONGNAME"), raw.get("ARTIST"), raw.get("ALBUM"), raw.get("DURATION"), key,
                              f"https://www.kuwo.cn/play_detail/{key}" if key else "", raw))

    result = []
    seen = set()
    for title, artist, album, secs, key, url, raw in found:
        title, artist, album = clean(title), clean(artist), clean(album)
        if not title or not key or key in seen:
            continue
        seen.add(key)
        identifier = sha256(f"{source}:{key}".encode()).hexdigest()[:24]
        result.append(({
            "id": identifier, "title": title, "artist": artist, "album": album,
            "seconds": seconds(secs), "source": source, "sourceLabel": SOURCES[source][0], "url": url,
        }, raw))
    return result


def media_locations(row, raw):
    source = row["source"]
    if source not in SOURCES:
        urls = [raw.download_url]
        if source == "JamendoMusicClient":
            # Jamendo's catalog includes several encodings of the same recording.
            preferred = []
            for entry in (raw.raw_data.get("download") or {}, raw.raw_data.get("search") or {}):
                for group, formats in (("stream", ("mp33", "mp32", "mp3")), ("download", ("mp3",))):
                    encodings = entry.get(group) or {}
                    if isinstance(encodings, dict):
                        preferred.extend(encodings.get(fmt) for fmt in formats)
            urls = preferred + urls
        music_headers = getattr(raw, "default_download_headers", None) or {"User-Agent": UA}
        return urls, music_headers, row["seconds"]
    if source == "bili":
        bvid = raw["bvid"]
        detail = get_json("https://api.bilibili.com/x/web-interface/view", source, {"bvid": bvid}).get("data") or {}
        pages = detail.get("pages") or []
        if len(pages) != 1:
            raise FinderError("这是多分集视频。可以点「打开来源」选分集，或在这里换一条单曲结果。")
        play = get_json("https://api.bilibili.com/x/player/playurl", source,
                        {"bvid": bvid, "cid": pages[0]["cid"], "fnval": 16}).get("data") or {}
        streams = (play.get("dash") or {}).get("audio") or []
        streams = sorted(streams, key=lambda x: x.get("bandwidth", 0), reverse=True)
        urls = []
        for stream in streams[:2]:
            urls.append(stream.get("baseUrl") or stream.get("base_url"))
            urls.extend(stream.get("backupUrl") or stream.get("backup_url") or [])
        return urls, dict(headers(source), Referer=row["url"]), seconds(pages[0].get("duration"))
    provider = client_for(source)
    if source == "kugou":
        track = resolve_kugou(provider, raw)
    else:
        track = provider._parsewithofficialapiv1(dict(raw), request_overrides={"timeout": (5, 11)})
    if not getattr(track, "with_valid_download_url", False):
        return [], headers(source), row["seconds"]
    return [track.download_url], getattr(track, "default_download_headers", None) or provider.default_download_headers, row["seconds"]


def encode_mp3(source, output, row):
    measured = 0
    with av.open(str(source)) as input_audio:
        if not input_audio.streams.audio:
            raise FinderError("这个链接返回的内容没有音轨。")
        with av.open(str(output), mode="w", format="mp3") as target:
            target.metadata["title"] = row["title"]
            if row["source"] != "bili" and row["artist"]:
                target.metadata["artist"] = row["artist"]
            encoder = target.add_stream("libmp3lame", rate=44100)
            encoder.layout = "stereo"
            encoder.bit_rate = 256000
            resampler = av.AudioResampler(format="fltp", layout="stereo", rate=44100)
            for frame in input_audio.decode(audio=0):
                measured += frame.samples / frame.sample_rate
                for samples in resampler.resample(frame):
                    target.mux(encoder.encode(samples))
            for samples in resampler.resample(None):
                target.mux(encoder.encode(samples))
            target.mux(encoder.encode(None))
    if measured <= 0:
        raise FinderError("没有读到可以试听的音频。")
    return measured


class Library:
    def __init__(self, cache):
        self.cache = cache
        self.rows = OrderedDict()
        self.lock = threading.Lock()
        self.save_lock = threading.Lock()
        self.audio_slots = threading.BoundedSemaphore(3)

    def search(self, source, query):
        matches = search_catalog(source, query)
        with self.lock:
            for row, raw in matches:
                key = row["id"]
                if key not in self.rows:
                    self.rows[key] = (row, raw, threading.Lock())
                self.rows.move_to_end(key)
            while len(self.rows) > 1400:
                self.rows.popitem(last=False)
        return [row for row, _ in matches]

    def prepare_kugou(self, song_hash, title, artist, duration):
        if not re.fullmatch(r"[0-9a-fA-F]{32}", song_hash) or not 0 <= duration <= 20000:
            raise FinderError("酷狗歌曲标识无效。")
        song_hash = song_hash.upper()
        key = sha256(f"kugou:{song_hash}".encode()).hexdigest()[:24]
        title = clean(title)[:150] or "酷狗歌曲"
        artist = clean(artist)[:150]
        row = {"id": key, "title": title, "artist": artist, "seconds": duration, "source": "kugou"}
        raw = {"FileHash": song_hash, "SongName": title, "SingerName": artist, "Duration": duration}
        with self.lock:
            self.rows.setdefault(key, (row, raw, threading.Lock()))
            self.rows.move_to_end(key)
            while len(self.rows) > 1400:
                self.rows.popitem(last=False)
        _, _, measured = self.prepare(key)
        return {"id": key, "seconds": round(measured, 1)}

    def prepare(self, key):
        with self.lock:
            entry = self.rows.get(key)
        if not entry:
            raise FinderError("这条搜索结果已过期，请重新搜索。")
        row, raw, track_lock = entry
        output = self.cache / (key + ".mp3")
        with track_lock:
            if output.is_file():
                return row, output, self.info(output)
            with self.audio_slots:
                urls, media_headers, expected = media_locations(row, raw)
                urls = list(dict.fromkeys(u for u in urls if isinstance(u, str) and urlparse(u).scheme in ("http", "https")))
                if not urls:
                    raise FinderError("找到曲目信息了，但这个来源没有返回可用音频。可以选同曲的其他版本。")
                source_file = self.cache / (key + ".source")
                partial = self.cache / (key + ".tmp")
                deadline = time.monotonic() + 75
                last_error = FinderError("音频服务器下载太慢了。")
                for url in urls[:5]:
                    if time.monotonic() >= deadline:
                        break
                    try:
                        with requests.get(url, headers=media_headers, timeout=(6, 13), stream=True) as response:
                            response.raise_for_status()
                            with source_file.open("wb") as handle:
                                for chunk in response.iter_content(256 * 1024):
                                    if time.monotonic() > deadline:
                                        raise FinderError("音频服务器下载太慢了。")
                                    handle.write(chunk)
                        duration = encode_mp3(source_file, partial, row)
                        if expected and duration + 4 < expected * 0.87:
                            raise FinderError("音频比标注时长短很多，可能只有试听片段。")
                        partial.replace(output)
                        return row, output, duration
                    except (requests.RequestException, av.error.FFmpegError, FinderError, OSError) as error:
                        last_error = error
                    finally:
                        source_file.unlink(missing_ok=True)
                        partial.unlink(missing_ok=True)
                if isinstance(last_error, FinderError):
                    raise last_error
                raise FinderError("音频暂时读不到或下载超时，请换一条结果再试。") from last_error

    @staticmethod
    def info(path):
        with av.open(str(path)) as container:
            return (container.duration or 0) / av.time_base

    def save(self, key):
        row, audio, duration = self.prepare(key)
        artist = row["artist"] if row["source"] != "bili" else ""
        name = " - ".join(part for part in (row["title"], artist) if part)
        name = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", name).strip(" .")[:112] or "歌曲"
        if name.split(".")[0].upper() in {"CON","PRN","AUX","NUL",*(f"{c}{i}" for c in ("COM","LPT") for i in range(1,10))}:
            name = "_" + name
        with self.save_lock:
            OUTPUT.mkdir(parents=True, exist_ok=True)
            destination = OUTPUT / (name + ".mp3")
            suffix = 2
            while destination.exists():
                if destination.stat().st_size == audio.stat().st_size:
                    with destination.open("rb") as a, audio.open("rb") as b:
                        if sha256(a.read()).digest() == sha256(b.read()).digest():
                            return destination
                destination = OUTPUT / f"{name} ({suffix}).mp3"
                suffix += 1
            temporary = OUTPUT / (".saving-" + secrets.token_hex(8))
            try:
                shutil.copyfile(audio, temporary)
                temporary.rename(destination)
            finally:
                temporary.unlink(missing_ok=True)
        return destination


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def send_data(self, status, data, media_type):
        self.send_response(status)
        self.send_header("Content-Type", media_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        with suppress(BrokenPipeError, ConnectionResetError):
            self.wfile.write(data)

    def json(self, value, status=200):
        self.send_data(status, json.dumps(value, ensure_ascii=False).encode(), "application/json; charset=utf-8")

    def route(self):
        address = urlparse(self.path)
        expected_host = f"127.0.0.1:{self.server.server_port}"
        prefix = "/" + self.server.token
        if self.headers.get("Host") != expected_host or not address.path.startswith(prefix + "/"):
            raise FinderError("这个本地链接已失效，请重新打开桌面快捷方式。")
        return address.path[len(prefix):], parse_qs(address.query)

    def do_GET(self):
        self.run_request("GET")

    def do_POST(self):
        self.run_request("POST")

    def run_request(self, method):
        try:
            route, params = self.route()
            library = self.server.library
            value = lambda key: params.get(key, [""])[0]
            if method == "GET" and route == "/":
                self.send_data(200, (ROOT / "index.html").read_bytes(), "text/html; charset=utf-8")
            elif method == "GET" and route in ("/style.css", "/app.js"):
                kind = "text/css" if route.endswith("css") else "text/javascript"
                self.send_data(200, (ROOT / route[1:]).read_bytes(), kind + "; charset=utf-8")
            elif method == "GET" and route == "/api/ping":
                self.json({"app": "musicdl-finder", "version": UI_VERSION})
            elif method == "GET" and route == "/api/sources":
                self.json({"sources": [{"id": key, "label": label} for key, (label, _) in source_options().items()]})
            elif method == "GET" and route == "/api/search":
                query, source = value("q").strip(), value("source")
                if not query or len(query) > 200 or (source not in SOURCES and source not in source_options()):
                    raise FinderError("请输入歌名，或加上歌手和版本再试。")
                self.json({"rows": library.search(source, query)})
            elif method == "POST" and route == "/api/prepare":
                _, _, duration = library.prepare(value("id"))
                self.json({"seconds": round(duration, 1)})
            elif method == "POST" and route == "/api/kugou":
                duration = value("seconds")
                if not re.fullmatch(r"[0-9]{1,5}", duration):
                    raise FinderError("酷狗歌曲时长无效。")
                self.json(library.prepare_kugou(value("hash"), value("title"), value("artist"), int(duration)))
            elif method == "GET" and route == "/api/audio":
                _, path, _ = library.prepare(value("id"))
                self.send_audio(path)
            elif method == "POST" and route == "/api/save":
                path = library.save(value("id"))
                self.json({"filename": path.name, "folder": str(OUTPUT)})
            elif method == "POST" and route == "/api/folder":
                OUTPUT.mkdir(parents=True, exist_ok=True)
                os.startfile(str(OUTPUT))
                self.json({"ok": True})
            else:
                self.json({"error": "找不到这个页面。"}, 404)
        except requests.Timeout:
            self.json({"error": "平台请求超时，请稍后重试或换一个来源。"}, 502)
        except requests.RequestException:
            self.json({"error": "连接音乐来源失败，请稍后重试。"}, 502)
        except FinderError as error:
            self.json({"error": str(error)}, 400)
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception:
            import traceback
            with (RUNTIME / "error.log").open("a", encoding="utf-8") as log:
                traceback.print_exc(file=log)
            self.json({"error": "处理音频时遇到错误，可以换一条搜索结果重试。"}, 500)

    def send_audio(self, path):
        size = path.stat().st_size
        start, end = 0, size - 1
        requested = self.headers.get("Range")
        if requested:
            match = re.fullmatch(r"bytes=(\d*)-(\d*)", requested)
            if match and (match[1] or match[2]):
                if match[1]:
                    start = int(match[1])
                    if match[2]:
                        end = min(end, int(match[2]))
                else:
                    start = max(0, size - int(match[2]))
            else:
                start = size
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.send_header("Content-Length", "0")
                self.end_headers()
                return
        self.send_response(206 if requested else 200)
        self.send_header("Content-Type", "audio/mpeg")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Cache-Control", "private, no-store")
        if requested:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        with path.open("rb") as handle:
            handle.seek(start)
            remaining = end - start + 1
            while remaining:
                chunk = handle.read(min(128 * 1024, remaining))
                if not chunk:
                    break
                self.wfile.write(chunk)
                remaining -= len(chunk)


def open_window(url):
    candidates = (
        Path(os.environ.get("ProgramFiles(x86)", "")) / "Microsoft/Edge/Application/msedge.exe",
        Path(os.environ.get("ProgramFiles", "")) / "Google/Chrome/Application/chrome.exe",
    )
    for browser in candidates:
        if browser.is_file():
            subprocess.Popen([str(browser), "--app=" + url], creationflags=subprocess.CREATE_NO_WINDOW)
            return
    webbrowser.open(url)


def main():
    import argparse

    parser = argparse.ArgumentParser()
    parser.add_argument("--no-window", action="store_true")
    parser.add_argument("--port", type=int, default=0)
    args = parser.parse_args()
    RUNTIME.mkdir(parents=True, exist_ok=True)
    if sys.stdout is None or sys.stderr is None:
        log = (RUNTIME / "startup.log").open("a", encoding="utf-8", buffering=1)
        sys.stdout = sys.stdout or log
        sys.stderr = sys.stderr or log
    if not args.no_window:
        with suppress(OSError, ValueError, KeyError):
            url = json.loads(STATE.read_text(encoding="utf-8"))["url"]
            if re.fullmatch(r"http://127\.0\.0\.1:\d+/[a-f0-9]{36}/", url):
                local = build_opener(ProxyHandler({}))
                with local.open(url + "api/ping", timeout=1) as response:
                    if json.load(response) == {"app": "musicdl-finder", "version": UI_VERSION}:
                        open_window(url)
                        return
    with tempfile.TemporaryDirectory(prefix="musicdl-preview-") as directory:
        with ThreadingHTTPServer(("127.0.0.1", args.port), Handler) as server:
            server.token = secrets.token_hex(18)
            server.library = Library(Path(directory))
            url = f"http://127.0.0.1:{server.server_port}/{server.token}/"
            if args.no_window:
                print(url, flush=True)
            else:
                STATE.write_text(json.dumps({"url": url}), encoding="utf-8")
                open_window(url)
            server.serve_forever()


if __name__ == "__main__":
    main()





