# RoomCast 第三方代码出处

## 改编自 ScreenCast 的源码

下表列出 RoomCast 源码目录 `app/src/main/java/cn/roomcast/mirror/` 中的改编文件。上游项目为 **ddagunts/ScreenCast**，版权声明为 Copyright 2026 Dmitry Dagunts，使用 **Apache License 2.0**。来源固定到提交 `60f2e9ab57361c98c3c14accb86db329b84ee546`。[上游提交](https://github.com/ddagunts/ScreenCast/commit/60f2e9ab57361c98c3c14accb86db329b84ee546) · [上游许可](https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/LICENSE) · [许可文本副本](licenses/ScreenCast-Apache-2.0.txt)

| RoomCast 文件 | 复用内容 | 上游文件 |
| --- | --- | --- |
| `CastMessage.kt` | Cast V2 消息的序列化和解析 | [cast/CastMessage.kt](https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/cast/CastMessage.kt) |
| `NsdBrowser.kt` | Android NSD 设备发现与解析 | [util/NsdBrowser.kt](https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/util/NsdBrowser.kt) |
| `TsMuxer.kt` | MPEG-TS 封装，包括节目表、时间戳与音视频数据包 | [media/TsMuxer.kt](https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/media/TsMuxer.kt) |
| `VideoEncoder.kt` | 使用 MediaCodec 与输入 Surface 编码 H.264 视频 | [media/VideoEncoder.kt](https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/media/VideoEncoder.kt) |
| `AvcUnits.kt` | Annex B NAL 单元拆分，RoomCast 将相关逻辑拆到独立文件并扩展了格式处理 | [media/VideoEncoder.kt](https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/media/VideoEncoder.kt) |

RoomCast 对这些代码做过修改，包括编码器选择、关键帧请求、音频关闭时的节目表、AVC 数据拆分和错误处理。每个改编文件开头均有修改说明和固定版本链接。应用内的 `assets/licenses/` 同时包含 NOTICE 和上游许可全文。

## 依赖与验证工具

| 组件 | 在工程中的用途 | 出处 |
| --- | --- | --- |
| Kotlin 标准库 2.1.21、JetBrains annotations 13.0 | 发布版的运行时依赖，均使用 Apache-2.0 | [Kotlin](https://github.com/JetBrains/kotlin/tree/v2.1.21) · [JetBrains Java Annotations](https://github.com/JetBrains/java-annotations) |
| Gradle Wrapper 8.13 | 工程内的构建启动器，使用 Apache-2.0 | [Gradle 8.13](https://github.com/gradle/gradle/tree/v8.13.0) |
| Android Gradle Plugin 8.11.1、Kotlin Gradle Plugin 2.1.21 | Android 工程构建 | [Android 构建工具](https://android.googlesource.com/platform/tools/base/) · [Kotlin](https://github.com/JetBrains/kotlin/tree/v2.1.21) |
| JUnit 4.13.2、Hamcrest Core 1.3、JSON-java 20250107 | JVM 测试依赖 | [JUnit 4](https://github.com/junit-team/junit4) · [Hamcrest](https://github.com/hamcrest/JavaHamcrest) · [JSON-java](https://github.com/stleary/JSON-java/tree/20250107) |
| FFmpeg、x264 | 合成彩条与测试音、编码测试输入、验证音视频解码 | [FFmpeg](https://ffmpeg.org/) · [x264](https://www.videolan.org/developers/x264.html) |
| Chromium、Shaka Player 4.16.0 | 桌面端的延迟对照实验 | [Chromium](https://www.chromium.org/) · [Shaka Player](https://github.com/shaka-project/shaka-player/tree/v4.16.0) |

APK 的彩条与正弦测试音由工具合成。桌面验证工具只用于开发测试。上游 Apache-2.0 授权覆盖相应的上游代码及其使用，本仓库中 RoomCast 贡献者有权授权的原创代码和文档采用 [Apache-2.0](../LICENSE)，详见 [NOTICE](../NOTICE)。第三方材料继续按各自条款授权。

## 重建和素材来源

- 工程依据 RoomCast 开发记录、原版资源配置、程序行为和已注明来源的代码重建。使用 [Apktool 2.12.1](https://github.com/iBotPeaches/Apktool/tree/v2.12.1) 核对原版配置，仅用于开发。此处不包含历史 APK、反汇编输出或原签名材料。
- [矢量图标](../app/src/main/res/drawable/ic_cast.xml)用屏幕、手机和箭头的几何路径为本项目绘制。界面使用 Android 系统字体和主题，无内嵌字体。图标、界面配置和合成测试素材随项目采用 Apache-2.0。
- [测试片生成脚本](../scripts/generate-test-card.sh)用 FFmpeg 的纯色画面、几何色块和 440 Hz 正弦波生成[两秒测试片](../app/src/main/res/raw/colour_bars.ts)，没有外部影像、音乐、酒店或手机录制内容。生成输出已随工程提供，不要求开发者重跑脚本。编码器版本变化可能导致二进制差异。
- CI 使用固定提交的 [actions/checkout](https://github.com/actions/checkout) 和 [actions/setup-java](https://github.com/actions/setup-java)，两者仅在构建环境中使用。Gradle Wrapper 的校验值来自 [Gradle 官方发布页](https://services.gradle.org/distributions/gradle-8.13-wrapper.jar.sha256)。
- 表中 5 个改编文件在源码头部也注明了上游路径和修改标记。ScreenCast 许可全文同时保存在仓库和应用资产中。重建工程没有引入上游项目的整套应用或自定义接收器。
- Gradle Wrapper 脚本和 JAR 由 Gradle 8.13 生成，见[随附许可](licenses/Gradle.txt)和 [Gradle NOTICE](licenses/Gradle-NOTICE.txt)。JUnit 4 使用 EPL-1.0，Hamcrest Core 使用 BSD-3-Clause，JSON-java 使用其[项目许可](https://github.com/stleary/JSON-java/blob/20250107/LICENSE)。它们仅用于测试。Chromium 与 Shaka Player 是早期对照实验所用工具，本次恢复未复跑该实验。
- [MediaProjection](https://developer.android.com/media/grow/media-projection)、[音频播放捕获](https://developer.android.com/media/platform/av-capture)、[默认媒体接收器](https://developers.google.com/cast/docs/web_receiver)为平台接口或服务。工程未打包 Google Cast SDK、FFmpeg、x264 或 Apktool。
