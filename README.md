<div align="center">
  <img src="docs/icon.svg" width="80" height="80" alt="musicdl 音乐图标">
  <h1>musicdl 音乐</h1>
  <p>在安卓手机上试听不同版本，按歌单收藏，为每首歌记住合适的音量和倍速。</p>
  <p><strong>Android 10+</strong>　·　手机独立运行　·　可选 Windows 助手</p>
  <p><a href="https://github.com/ksmeo68/musicdl-android/releases/latest"><strong>下载最新版 APK</strong></a>　 · 　<a href="docs/guide.md">使用指南</a>　 · 　<a href="https://github.com/ksmeo68/musicdl-android/issues/new/choose">反馈问题</a></p>
</div>

## 安装到手机

打开 [最新发布页](https://github.com/ksmeo68/musicdl-android/releases/latest)，展开 **Assets**，点文件名下载。只想装播放器时，选 APK 即可，跳过 Source code。

| 设备 | 选择哪个文件 |
| --- | --- |
| 大多数近年的安卓手机、平板 | **文件名以 `-arm64.apk` 结尾的手机版** |
| x86_64 模拟器或 ARM64 设备 | 文件名不带 `-arm64` 的通用版 |

下载后打开 APK，按系统提示安装。只支持 32 位的设备无法安装。更新时用本仓库发布的同签名 APK 直接覆盖，保留歌单和设置。如果提示签名冲突，先备份歌单，避免直接卸载造成数据丢失。

## 从一首歌开始

1. **先听再选。** 在「搜歌」输入歌名和歌手，点「来源」选平台。想找现场版或混音版，可以把版本名也写进去。对比试听后，点下载并勾选一个或多个歌单。
2. **边下边找。** 从右上角「下载」查看队列、速度和剩余时间。离开搜索页也能继续下载。加入几个歌单都只保存一份文件，统一放在 `Music/musicdl/`。
3. **调好这首歌。** 点底部播放栏展开播放器，再点右下角「⋯」。单曲音量和倍速可以分别保存，下次播放同一文件会自动应用。睡前可以把定时关闭设为到点后播完当前歌曲。

已有音乐可以直接从「本地音乐」按文件夹浏览，长按多选，再加入歌单。播放本地文件无需连接电脑。

<details>
<summary>查看下载管理界面（模拟器静音测试）</summary>

<img src="docs/downloads.png" width="320" alt="下载管理界面。上方显示当前单曲的进度、速度和预计剩余时间，下方是分享歌单、等待队列和最近记录。">

</details>

## 常用功能

| 想做什么 | 从哪里开始 |
| --- | --- |
| 把歌单发给朋友 | [分享歌单](docs/guide.md#分享歌单)导出曲目清单。对方导入后可批量匹配，也能给未完成的歌曲换版本 |
| 下载中途失败 | [下载管理](docs/guide.md#下载管理)里单独重试。分享歌单点「查看未完成」，成功的歌曲会保留 |
| 剪前奏、去掉喊麦 | 在歌曲旁点「⋯」→ [音频剪辑](docs/guide.md#音频剪辑)，按波形剪掉或压低多段，试听后另存 WAV |
| 一首太响、下一首太轻 | [单曲音量和倍速](docs/guide.md#单曲音量和倍速)按 1% 和 0.01× 微调，不改系统音量 |
| 找歌词或校准时间 | [歌词设置](docs/guide.md#定时关闭和歌词)支持导入 LRC、TXT 和调整时间，也可以选用[离线听写](docs/guide.md#在手机上离线听写) |
| 开车或锁屏时听歌 | [播放队列](docs/guide.md#收藏播放队列和歌单)支持插播、顺序、随机和单曲循环。也可以添加[桌面小组件](docs/guide.md#桌面播放卡片) |

## 常见问题

**为什么能搜到，却无法下载？**

应用列出 57 个可选来源。能否搜索、试听或保存完整音频，取决于平台提供的内容、账号权限和网络状况。试听片段不会作为完整歌曲保存。请只下载、使用和分享你有权使用的内容。

**进度条为什么有时没有百分比？**

有的来源没有返回文件总大小，应用只显示收到的数据量和速度。传输结束后还要校验并保存，看到「已保存」才算完成。

**歌单分享和备份有什么区别？**

分享文件只含歌单名和曲目信息，不含音频。接收方需要自行匹配可用版本。备份用于恢复歌单，请另行保管原音乐文件。

## 权限与隐私

读取本地曲库需要音频访问权限，后台下载进度可通过通知查看。听歌识曲使用麦克风，在本机计算音频指纹后向 Shazam 查询。在线歌词查询默认关闭，开启后可能向 LRCLIB 发送歌名和歌手。离线听写模型按需下载，约 239 MB，听写在手机上完成。

[提交反馈](https://github.com/ksmeo68/musicdl-android/issues/new/choose)时请注明应用版本、手机型号、Android 版本和复现步骤。公开截图前请遮住个人信息，切勿上传登录凭据或连接令牌。

## 构建与致谢

本仓库是独立的 Android 应用，集成了 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 音源库。该库使用 [PolyForm Noncommercial 1.0.0](https://polyformproject.org/licenses/noncommercial/1.0.0)。各组件的许可和署名见[第三方声明](assets/third-party-notice.txt)和[音频指纹实现说明](assets/NOTICE-goshazam.txt)。

[Windows 构建步骤](docs/guide.md#在-windows-构建-apk) · [可选的 USB 连接助手](docs/guide.md#通过-windows-接入音源)
