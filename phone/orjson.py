"""The loads/dumps subset used by musicdl's QQ client."""

import json

loads = json.loads


def dumps(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), allow_nan=False).encode("utf-8")
