# RoomCast Android · 房间投屏社区版

[English](README_EN.md) · [构建安装](#从源码构建) · [实测与排障](docs/TESTING.md) · [更新记录](CHANGELOG.md)

RoomCast 主要帮助**国产 Android 手机用户解决 Google Cast / Chromecast 投屏兼容问题**。在酒店完成配对后，YouTube 可以投屏，小米自带投屏或哔哩哔哩却搜不到同一台电视？RoomCast 可以把整个手机屏幕和允许采集的内部声音送到已配对的电视，无需视频应用支持 Google Cast。

免费、无广告、无需注册或订阅，没有投屏次数或时长限制。无需 Root、Google Home 绑定或在电视上安装应用。

## 版本与实测

| 版本 | 状态 | 用途 |
| --- | --- | --- |
| 原版 1.4（历史测试） | **已在酒店实测成功镜像** | 使用者在小米手机（HyperOS、Android 16）上通过酒店配对，成功投到 Nonius Cast 电视。已有原版可继续使用 |
| 社区版 1.5-beta01 | 源码已提供，尚无正式安装包 | 依据开发记录、1.4 资源和上游代码重建。已通过本地构建和自动化测试，尚未在酒店实测 |

本仓库只提供社区版源码、构建工具和测试素材。原版 1.4 的工程和签名私钥未找回，因此这里不分发原版 APK，也不声称可以从当前源码复现原版。原版实测结果仅适用于当次环境，实际延迟、流畅度和声音取决于网络、接收器及内容限制。

## 安装和使用

1. 使用 Android 12L（API 32）或更高版本。按下方步骤从源码构建并安装调试版。它可以与原版并存。
2. 连接酒店 Wi-Fi，先按酒店流程配对。选择本房间的电视，或输入酒店提供的局域网 IPv4 地址和可选端口（默认 8009）。
3. 看到**本房间电视**显示彩条后再确认。建议先用 720p、30 FPS、自动码率和酒店兼容 HLS。开始镜像，按系统提示共享整个屏幕。
4. 切换到哔哩哔哩等应用。内部音频需要录音权限，使用系统播放捕获接口，麦克风保持关闭。可在镜像设置中关闭音频。
5. 用通知栏或应用内的「停止镜像」结束共享，离开房间前断开设备。

> **投屏前请隐藏私人通知。** 局域网媒体使用明文 HTTP，存在被监听的风险。避免共享密码、支付和私人画面。请先阅读[隐私说明](PRIVACY.md)和[安全边界](SECURITY.md)。

## 画质与兼容性

- 支持横竖屏、后台镜像、自动或手动码率。可选 480p、720p、1080p 和 24、30、60 FPS，实际帧率受内容、编码器和接收器限制。
- 提供 HLS、DASH 和旧版 TS 模式。卡顿时先降低分辨率或码率。延迟较高时可试较短的 DASH 分片，用两端秒表对比实际延迟。
- 电视必须能回读手机上的本地媒体服务。YouTube 可用也不能保证这个方向的网络可达。若彩条不出现，请先检查配对和酒店网络。
- 应用可禁止采集音频，受保护内容可能黑屏或静音。RoomCast 遵守 Android 的屏幕保护限制。

详见 [Nonius Cast 酒店测试步骤、诊断和反馈模板](docs/TESTING.md)。

## 从源码构建

在 Android Studio 打开仓库根目录。使用 JDK 17、Android SDK Platform 36、Build Tools 35.0.0 和自带的 Gradle 8.13 Wrapper。首次构建需下载依赖。Windows 使用 `gradlew.bat`。

```sh
./gradlew :app:assembleDebug
# 可选：手机已连接并授权 USB 调试时安装
./gradlew :app:installDebug
```

| 构建 | 应用 ID | 输出文件（相对于 app/build/outputs/apk/） |
| --- | --- | --- |
| Debug · 重建版 | `cn.roomcast.mirror.recovered` | `debug/app-debug.apk` |
| Release · 社区版 | `cn.roomcast.mirror.community` | `release/app-release-unsigned.apk`，签名后才可安装 |

要构建未签名的发布版，可运行 `./gradlew :app:assembleRelease`。各版本的权限和设置独立。

完整检查请在 Linux 或 WSL 配置 ANDROID_HOME、Python 3 和包含 libx264、AAC 的 FFmpeg，运行 `./scripts/verify.sh`。脚本验证 Gradle 启动器和合成彩条，检查两种构建、Lint、测试、调试签名与 APK 内置许可。跳过测试会导致检查失败。详见[贡献指南](CONTRIBUTING.md)和[实测指南](docs/TESTING.md)。

## 技术路线

通过 Android NSD 或手动地址发现设备，以 Cast V2 控制 Google 默认媒体接收器。MediaProjection 将画面交给 MediaCodec 编码为 H.264，AudioPlaybackCapture 获取允许捕获的音频并编码为 AAC。手机运行本地 HTTP 服务，电视通过 HLS 或 DASH 拉取分片。默认接收器可能需要联网，RoomCast 不使用开发者云端中继。

公开 Cast 媒体接口没有通用的 Android 全屏采集功能。自定义接收器通常需要注册和托管，WebRTC 还需要兼容的接收端与信令，不能假定酒店系统支持。RoomCast 是独立社区项目。Google Cast 和 Chromecast 是 Google LLC 的商标。文中品牌仅用于描述互通场景与已有测试环境，未获厂商认证或背书。

## 许可证与致谢

RoomCast 贡献者有权授权的原创代码和文档采用 [Apache License 2.0](LICENSE)。第三方材料保留各自的授权和声明。

感谢 Dmitry Dagunts 的 [ddagunts/ScreenCast](https://github.com/ddagunts/ScreenCast/tree/60f2e9ab57361c98c3c14accb86db329b84ee546)。设备发现、Cast 消息、视频编码、AVC 拆分和 MPEG-TS 封装部分代码基于该项目修改。详见 [NOTICE](NOTICE)、[逐文件出处与依赖](docs/SOURCES.md)、[上游许可证](docs/licenses/ScreenCast-Apache-2.0.txt)和[重建版内置声明](app/src/main/assets/licenses/NOTICE.txt)。
