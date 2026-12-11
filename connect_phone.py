from __future__ import annotations

import json
import os
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import time
import urllib.request

ADB = Path(
    os.environ.get("MUSICDL_ADB")
    or shutil.which("adb")
    or "D:/edge/platform-tools-latest-windows/platform-tools/adb.exe"
)
FINDER = Path(__file__).resolve().parent / "finder" / "finder.py"
PACKAGE = "local.musicdl.player"
PORT = 49362
BRIDGE_VERSION = 4
ROOT = Path(os.environ["LOCALAPPDATA"]) / "musicdl-finder"
STATE = ROOT / "phone-bridge.txt"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def run_adb(*args):
    result = subprocess.run([str(ADB), *args], check=True, capture_output=True,
                            encoding="utf-8", errors="replace", timeout=16)
    return result.stdout


def find_phone():
    lines = run_adb("devices", "-l").splitlines()
    usb = []
    for line in lines:
        match = re.match(r"^(\S+)\s+device\s", line)
        if match and ":" not in match[1] and not match[1].startswith("emulator-"):
            usb.append(match[1])
    if len(usb) != 1:
        raise RuntimeError("请用 USB 连接一台安卓手机并允许 USB 调试。")
    return usb[0]


def live_address(minimum_version=BRIDGE_VERSION):
    try:
        with STATE.open(encoding="utf-8") as log:
            address = log.readline().strip()
        if not re.fullmatch(rf"http://127\.0\.0\.1:{PORT}/[a-f0-9]{{36}}/", address):
            return None
        with OPENER.open(address + "api/ping", timeout=1.2) as reply:
            payload = json.load(reply)
        if payload.get("app") == "musicdl-finder" and payload.get("version", 0) >= minimum_version:
            return address
    except (OSError, ValueError):
        pass
    return None


def upgrade_running_bridge():
    if not live_address(3):
        return
    script = r"""
      $bridgeOwners = @(Get-NetTCPConnection -LocalAddress '127.0.0.1' -LocalPort 49362 -State Listen |
        Select-Object -ExpandProperty OwningProcess -Unique)
      if ($bridgeOwners.Count -ne 1) { exit 2 }
      $bridgeProcess = Get-CimInstance Win32_Process -Filter ('ProcessId = ' + $bridgeOwners[0])
      if (-not $bridgeProcess -or -not $bridgeProcess.CommandLine -or $bridgeProcess.Name -notmatch '^python(?:w)?\.exe$') { exit 2 }
      if ($bridgeProcess.CommandLine.IndexOf($env:MUSICDL_BRIDGE_FINDER, [StringComparison]::OrdinalIgnoreCase) -lt 0 -or
          $bridgeProcess.CommandLine -notmatch '--no-window\s+--port\s+49362(?:\s|$)') { exit 2 }
      Stop-Process -Id $bridgeProcess.ProcessId -ErrorAction Stop
    """
    result = subprocess.run(
        ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script],
        env={**os.environ, "MUSICDL_BRIDGE_FINDER": str(FINDER)},
        capture_output=True, timeout=12, creationflags=subprocess.CREATE_NO_WINDOW,
    )
    if result.returncode:
        raise RuntimeError("旧版连接助手仍在运行。关闭占用端口 49362 的旧连接助手后再试。")


def start_server():
    address = live_address()
    if address:
        return address
    upgrade_running_bridge()
    with socket.socket() as check:
        try:
            check.bind(("127.0.0.1", PORT))
        except OSError as exc:
            raise RuntimeError(f"本机端口 {PORT} 已有其他程序占用。") from exc
    ROOT.mkdir(parents=True, exist_ok=True)
    error_path = ROOT / "phone-bridge-error.txt"
    with STATE.open("w", encoding="utf-8") as out, error_path.open("w", encoding="utf-8") as err:
        process = subprocess.Popen(
            [sys.executable, str(FINDER), "--no-window", "--port", str(PORT)],
            cwd=FINDER.parent, stdout=out, stderr=err,
            creationflags=subprocess.CREATE_NO_WINDOW,
        )
    for _ in range(30):
        if process.poll() is not None:
            break
        address = live_address()
        if address:
            return address
        time.sleep(0.4)
    if process.poll() is None:
        process.terminate()
    raise RuntimeError(f"电脑来源没有启动。错误记录在 {error_path}")


def main():
    if not ADB.is_file() or not FINDER.is_file():
        raise RuntimeError("找不到电脑上的 musicdl 或 Android USB 工具。")
    phone = find_phone()
    install = run_adb("-s", phone, "shell", "dumpsys", "package", PACKAGE)
    version = re.search(r"\bversionName=(\d+)\.(\d+)\b", install)
    if not version or tuple(map(int, version.groups())) < (1, 1):
        raise RuntimeError("请先在手机上安装 musicdl 音乐 1.1 或更新版。")
    url = start_server()
    token = url.rstrip("/").rsplit("/", 1)[-1]
    socket_spec = f"tcp:{PORT}"
    routing = run_adb("-s", phone, "reverse", "--list")
    existing = [line.split() for line in routing.splitlines() if line]
    if any(len(item) >= 2 and item[-2] == socket_spec and item[-1] != socket_spec for item in existing):
        raise RuntimeError("手机上该 USB 端口已用于其他连接。")
    if not any(len(item) >= 2 and item[-2:] == [socket_spec, socket_spec] for item in existing):
        run_adb("-s", phone, "reverse", "--no-rebind", socket_spec, socket_spec)
    run_adb("-s", phone, "shell", "am", "start", "-n", PACKAGE + "/.MainActivity",
            "--es", "musicdl_bridge", token)
    print("连接成功。现在在手机的「来源」菜单点「全选」。")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, subprocess.SubprocessError) as exc:
        print("连接未完成 · " + str(exc))
    if sys.stdin.isatty():
        try:
            input("按回车关闭窗口。")
        except EOFError:
            pass



