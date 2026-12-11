# musicdl 音乐

Android 10 及以上可用的搜歌、试听、下载和本地音乐播放器。可以为单首歌保存播放倍速，选中的音源也会在重启后保留。

点底部播放栏展开，可以拖进度、切歌、设置倍速，并在顺序播放、随机播放和单曲循环之间切换。播放模式会记住。

在「本地音乐」里点「选择文件夹」可以切换手机上已识别的音乐文件夹，也可以点「全部音乐」浏览整库。

长按一首本地歌曲进入多选，再点其他歌曲勾选。点「删除」并确认后，会从手机移除所选文件。

首次下载时可以选择默认的 `Music/musicdl/`、系统下载文件夹，或通过系统文件夹选择器指定其他位置。应用会保存这个选择，之后可在「搜歌」页点「下载位置」更改。

## 安装

在 [GitHub Releases](https://github.com/ksmeo68/musicdl-android/releases) 下载 APK，在手机上安装。日常更新使用同一签名，可直接覆盖安装。

## 音源

- 手机上的应用可以直接使用酷我、酷狗和哔哩哔哩。B 站可粘贴视频链接或 BV 号，多分 P 的视频可单独选一集试听或下载。
- 另外 54 个音源通过 Windows 电脑用 USB 接入。各平台是否能搜索和试听取决于平台接口及网络情况。

## 通过 Windows 接入音源

需要 Python、Android Platform Tools 中的 ADB，以及已开启 USB 调试的安卓手机。建议在 Python 虚拟环境中运行以下命令。

```powershell
python -m pip install -r finder/requirements.txt
python .\connect_phone.py
```

连接一台手机并在手机上允许 USB 调试。脚本从 PATH 查找 `adb`，也支持用环境变量 `MUSICDL_ADB` 指定 `adb.exe` 的完整路径。连接后应用会打开，在「来源」里可以选择音源或点「全选」。电脑端服务通过 USB 转发。

电脑端找歌工具也可以单独用 `python .\finder\finder.py` 启动。音乐来源的 Python 库由上游 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 提供。

## 在 Windows 构建 APK

需要 JDK 17、Android SDK Build Tools 34 及 Android 35 的 `android.jar`。构建脚本当前在 `D:\X` 下准备临时文件。已经配好本机默认路径时，在项目目录中运行 `.\build.ps1`。也可以传入 `-Jdk`、`-BuildTools` 和 `-AndroidJar` 使用其他安装位置。

输出文件为 `musicdl-音乐.apk`。构建签名使用本地 `dev-signing.p12`，首次构建时会自动生成。覆盖升级时需使用之前的签名文件。
