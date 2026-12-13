import json
import time
from pathlib import Path
from urllib.parse import urljoin

import m3u8
import requests
from musicdl.modules.utils.hls import HLSDownloader


def save(url, headers_json, destination, cancellation):
    """Assemble a finite public HLS playlist for Android's media extractor."""
    headers = json.loads(headers_json)
    deadline = time.monotonic() + 75
    remaining = 100 * 1024 * 1024

    def fetch(session, address, byte_range=None, manifest=False):
        request_headers = {"Accept-Encoding": "identity"}
        if byte_range:
            length, start = map(int, byte_range.split("@"))
            request_headers["Range"] = f"bytes={start}-{start + length - 1}"
        for _ in range(6):
            if cancellation.getAsBoolean() or time.monotonic() > deadline:
                raise TimeoutError()
            if not address.startswith("https://"):
                raise ValueError("HLS requires HTTPS")
            with session.get(address, headers=request_headers, timeout=(5, 10), stream=True, allow_redirects=False) as reply:
                if reply.is_redirect:
                    address = urljoin(reply.url, reply.headers["Location"])
                    continue
                reply.raise_for_status()
                if (byte_range and reply.status_code != 206) or (not byte_range and reply.status_code != 200):
                    raise ValueError("Incomplete HLS response")
                data = bytearray()
                for chunk in reply.iter_content(64 * 1024):
                    if cancellation.getAsBoolean() or time.monotonic() > deadline:
                        raise TimeoutError()
                    data.extend(chunk)
                    if len(data) > min(remaining, 1024 * 1024 if manifest else remaining):
                        raise ValueError("HLS response is too large")
                if not data or (byte_range and len(data) != length):
                    raise ValueError("Incomplete HLS segment")
                return data, reply.url
        raise ValueError("Too many HLS redirects")

    class PlaylistParser(HLSDownloader):
        def loadm3u8(self, address):
            body, resolved = fetch(session, address, manifest=True)
            return m3u8.loads(body.decode("utf-8-sig"), uri=resolved)

    with requests.Session() as session:
        session.headers.update(headers)
        parser = PlaylistParser(output_dir=str(Path(destination).parent), disable_print=True)
        initial = parser.loadm3u8(url)
        audio = next((entry for entry in initial.media if entry.type == "AUDIO" and entry.uri), None)
        playlist = parser.loadm3u8(audio.absolute_uri) if audio else parser.resolvemediaplaylist(initial, url, "best")[0]
        if not playlist.is_endlist or not playlist.segments:
            raise ValueError("HLS playlist is live or empty")
        segments = parser.buildsegmentplan(playlist)
        if any(segment.key and segment.key.method.upper() != "NONE" for segment in segments):
            raise ValueError("HLS playlist is protected")
        last_map = None
        with open(destination, "wb") as output:
            for index, segment in enumerate(segments, 1):
                if segment.init_map and segment.init_map != last_map:
                    last_map = segment.init_map
                    data, _ = fetch(session, last_map.uri, last_map.byterange)
                    output.write(data)
                    remaining -= len(data)
                data, _ = fetch(session, segment.uri, segment.byterange)
                output.write(data)
                remaining -= len(data)
                cancellation.report(index, len(segments), output.tell())
