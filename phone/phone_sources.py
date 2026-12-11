import json
import os
from hashlib import sha256
from html import unescape
from html.parser import HTMLParser
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Lock
from urllib.parse import urlsplit

_audio_lock = Lock()
_audio_limit = 96 * 1024 * 1024


class TitleText(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []

    def handle_data(self, text):
        self.parts.append(text)


class SearchLog:
    def __init__(self):
        self.failure = ""

    def info(self, message, **kwargs):
        pass

    warning = debug = info

    def error(self, message, **kwargs):
        if "timed out" in str(message).lower() or "timeout" in str(message).lower():
            self.failure = "手机请求超时。"
        elif not self.failure:
            self.failure = "来源没有返回可用结果，可能遇到网络或接口限制。"


def _text(value):
    parser = TitleText()
    parser.feed(str(value or ""))
    parser.close()
    return " ".join(unescape("".join(parser.parts)).split())


def _https(value):
    if isinstance(value, str) and value.startswith("https://"):
        try:
            if urlsplit(value).hostname:
                return value
        except ValueError:
            pass
    return ""


def _audio_urls(song):
    urls = []
    if song.source == "JamendoMusicClient":
        for entry in (song.raw_data.get("search"), song.raw_data.get("download")):
            if not isinstance(entry, dict):
                continue
            for group, formats in (("stream", ("mp33", "mp32", "mp3")), ("download", ("mp3",))):
                if isinstance(encodings := entry.get(group), dict):
                    urls.extend(encodings.get(f) for f in formats)
    urls.append(song.download_url)
    return list(dict.fromkeys(url for value in urls if (url := _media_url(value))))


def _media_url(value):
    if isinstance(value, str) and value.startswith("http://"):
        value = "https://" + value[7:]
    return _https(value)


def _source_page(song):
    info = song.raw_data.get("search")
    if isinstance(info, dict):
        for key in ("webpage_url", "permalink_url", "shareUrl", "trackViewUrl", "page_url"):
            if page := _https(info.get(key)):
                return page
    return ""


def _client(source, work_dir, log):
    from musicdl.modules import BuildMusicClient, MusicClientBuilder

    if source not in MusicClientBuilder.REGISTERED_MODULES:
        raise ValueError("unknown source")
    return BuildMusicClient(module_cfg={
        "type": source,
        "work_dir": work_dir,
        "disable_print": True,
        "logger_handle": log,
        "search_size_per_source": 5,
        "search_size_per_page": 5,
        "max_retries": 1,
    })


def configure(cache_dir, sources_json):
    global _cache_dir, _sources
    _cache_dir = Path(cache_dir)
    _cache_dir.mkdir(parents=True, exist_ok=True)
    (_cache_dir / "audio").mkdir(exist_ok=True)
    os.environ["XDG_STATE_HOME"] = str(_cache_dir)
    _sources = {row["id"] for row in json.loads(sources_json) if row["id"].endswith("MusicClient")}
    from musicdl.modules import MusicClientBuilder

    if not _sources <= MusicClientBuilder.REGISTERED_MODULES.keys():
        raise ValueError("The bundled source catalog does not match musicdl")


def search(source, query):
    if source not in _sources:
        return json.dumps({"error": "找不到这个来源。"}, ensure_ascii=False)
    try:
        log = SearchLog()
        with TemporaryDirectory(dir=_cache_dir) as work_dir:
            client = _client(source, work_dir, log)
            songs = client.search(keyword=query, num_threadings=1, request_overrides={"timeout": (5, 9)})
            rows = {}
            unavailable = False
            for group in songs:
                for song in group.episodes or [group]:
                    row = _row(source, song)
                    if row:
                        if not (row["urls"] or row["cached"]):
                            unavailable = True
                            continue
                        rows.setdefault(row["id"], row)
                    if len(rows) >= 12:
                        return json.dumps({"rows": list(rows.values())}, ensure_ascii=False)
        if not rows and unavailable:
            return json.dumps({"error": "来源有匹配结果，但没有提供当前手机版可用的音轨。"}, ensure_ascii=False)
        if not rows and log.failure:
            return json.dumps({"error": log.failure}, ensure_ascii=False)
        return json.dumps({"rows": list(rows.values())}, ensure_ascii=False)
    except Exception as error:
        from requests.exceptions import ConnectionError, Timeout

        if isinstance(error, Timeout):
            reason = "手机请求超时。"
        elif isinstance(error, ConnectionError):
            reason = "手机连不上这个来源。"
        elif isinstance(error, (ImportError, FileNotFoundError, NotImplementedError)):
            reason = "这个来源依赖的组件暂不支持 Android。"
        else:
            reason = "这个来源暂时没能完成搜索。"
        return json.dumps({"error": reason, "type": type(error).__name__}, ensure_ascii=False)


def _row(source, song):
    title = _text(song.song_name)
    urls = _audio_urls(song)
    reference = song.identifier or (urls[0] if urls else None)
    if not (title and reference):
        return None
    try:
        seconds = max(0, int(float(song.duration_s or 0)))
    except (ValueError, TypeError, OverflowError):
        seconds = 0
    identifier = sha256(f"{source}:{reference}".encode()).hexdigest()[:24]
    cached = _cache_audio(identifier, song.downloaded_contents)
    return {
        "id": identifier,
        "title": title,
        "artist": _text(song.singers),
        "seconds": seconds,
        "page": _source_page(song),
        "urls": urls,
        "cached": cached,
        "headers": {str(k): str(v) for k, v in (song.default_download_headers or {}).items() if v is not None},
        "extension": str(song.ext or "").lower().lstrip("."),
        "hls": str(song.protocol or "").upper() == "HLS",
    }


def _cache_audio(identifier, contents):
    if not isinstance(contents, (bytes, bytearray)) or not 0 < len(contents) <= _audio_limit:
        return False
    directory = _cache_dir / "audio"
    final = directory / identifier
    with _audio_lock:
        try:
            files = [(p, p.stat()) for p in directory.iterdir() if p.is_file() and p != final]
            size = sum(info.st_size for _, info in files) + len(contents)
            for path, info in sorted(files, key=lambda entry: entry[1].st_mtime):
                if size <= _audio_limit:
                    break
                path.unlink(missing_ok=True)
                size -= info.st_size
            temporary = directory / (identifier + ".part")
            try:
                temporary.write_bytes(contents)
                temporary.replace(final)
            finally:
                temporary.unlink(missing_ok=True)
            return True
        except OSError:
            return False
