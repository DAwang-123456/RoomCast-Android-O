# RoomCast

[中文](README.md) · [Build from source](#build-and-verification) · [License](LICENSE)

RoomCast helps users of Android phones from Chinese manufacturers mirror their screens to Google Cast / Chromecast TVs. In some hotels, YouTube can see the paired TV while the phone’s built-in casting feature or apps such as Bilibili cannot. RoomCast shares the entire screen and eligible playback audio, so the video app itself does not need Cast support.

RoomCast is free and ad-free. It requires no account, subscription, root access, Google Home enrollment or additional TV app. The interface is in Chinese.

## Which version should I use?

- **Original 1.4** is a historical build. This repository does not distribute its APK. A user successfully mirrored a Xiaomi phone running HyperOS on Android 16 to a Nonius Cast hotel TV after hotel pairing. This single test does not establish latency or audio performance on other devices.
- **Community 1.5-beta01** is available as source code. The current source was reconstructed from development records, APK resources and credited upstream code. It builds and passes local tests. Hotel playback remains unverified. The original source tree and signing key were unavailable, so the original APK cannot be reproduced or updated in place from this tree.

## Getting started

1. On Android 12L (API 32) or later, install a local debug build using Android Studio or `./gradlew :app:installDebug`. Join hotel Wi-Fi and complete the hotel’s pairing procedure.
2. Select your room’s TV or enter the local IPv4 address supplied by the hotel. Only confirm when you see the test pattern on your own TV.
3. Start with 720p, 30 FPS, automatic bitrate and HLS. Select “开始镜像” and approve Android’s screen-sharing prompt. Recording permission is used for eligible internal audio. The microphone stays off.
4. Switch to your video app. Stop through the notification or “停止镜像”. Disconnect before leaving the room.

**Privacy:** Local media travels over unencrypted HTTP. Hide notifications and avoid sensitive screens. The initial test pins a certificate after user confirmation but cannot authenticate the TV independently. RoomCast does not relay screen or audio through a developer server. The Google receiver may require internet access.

The receiver must be able to fetch data from the phone. Hotel isolation may block this even when YouTube works. Protected content can appear black or silent. HLS and DASH buffer differently. Compare the stopwatch on the phone and TV to measure actual delay.

## Build and verification

Open the root in Android Studio with JDK 17, SDK Platform 36 and Build Tools 35.0.0. The Gradle 8.13 wrapper is included.

```sh
./gradlew :app:assembleDebug :app:assembleRelease :app:lintRelease :app:testDebugUnitTest
```

The debug APK uses `cn.roomcast.mirror.recovered`. The unsigned release uses `cn.roomcast.mirror.community`. Both have separate IDs from the original. Find the outputs in `app/build/outputs/apk/`. For full verification, set ANDROID_HOME and run `./scripts/verify.sh` on Linux with Python 3 and FFmpeg including libx264 and AAC.

## License and credits

Original contributions are licensed under [Apache-2.0](LICENSE) to the extent contributors can license them. Third-party materials retain their own license terms and notices. Portions of the Cast protocol, discovery, AVC encoder and transport stream muxer are adapted from Dmitry Dagunts’ [ScreenCast](https://github.com/ddagunts/ScreenCast/tree/60f2e9ab57361c98c3c14accb86db329b84ee546). See [NOTICE](NOTICE) and [file-level attribution](docs/SOURCES.md).

[Privacy](PRIVACY.md) · [Security](SECURITY.md) · [Contributing](CONTRIBUTING.md) · [Testing](docs/TESTING.md) · [Changelog](CHANGELOG.md)

RoomCast is an independent community project. Google Cast and Chromecast are trademarks of Google LLC. Product names describe compatibility and test environments only. No official endorsement or certification is implied.
