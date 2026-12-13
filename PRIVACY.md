# 隐私说明

本文描述仓库中的 RoomCast 社区版源码。社区版不包含过去的 1.4 安装包。使用时都请把局域网投屏视为可能被旁观或监听的共享操作。

## 哪些信息会离开手机

- **发现和测试**。应用在局域网查找 Cast 服务，读取设备名称、IP 和端口。测试时向所选接收端提供内置彩条和测试音。只有在自己的电视看到彩条才应继续。若检测到不同来源地址读取测试片，应用会取消本次确认。
- **开始镜像后**。系统录屏授权允许捕获整个屏幕，包括其他应用、通知和输入内容。开启内部音频后，应用也可获取同一用户下允许采集的媒体或游戏声音。Android 可能限制某些内容。RoomCast 在请求共享和镜像时隐藏自己的设备列表，投屏通知不显示电视名称。其他应用中的私人内容仍可能出现在电视上。
- **诊断样片**。点击「对比最近画面」会从近期分片生成短暂无声样片。选择「电视播放样片」后，接收器会读取该样片。手机上的预览本身也可能通过正在进行的整屏镜像显示在电视上。
- **接收端**。手机在 Wi-Fi 地址上临时提供 HTTP 媒体服务。网络中的接收器或酒店代理会看到手机 IP 和请求内容。媒体没有端到端加密，详情见[安全说明](SECURITY.md)。

RoomCast 没有账号系统、广告 SDK、使用统计或开发者中继。不会主动把屏幕和音频上传给开发者。Google 的默认接收器和酒店配对系统由各自运营者管理，可能需要联网。RoomCast 无法控制其日志、缓存或数据保留。

## Android 权限

| 权限 | 用途 |
| --- | --- |
| INTERNET、ACCESS_NETWORK_STATE | 选择 Wi-Fi 网络、发现和控制电视、提供本地媒体服务 |
| RECORD_AUDIO | Android 播放音频捕获所需。当前实现没有麦克风输入源。关闭内部音频后可以不授予此权限 |
| FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PROJECTION | 在切换应用后维持经用户授权的录屏会话 |
| POST_NOTIFICATIONS | 在受支持的版本上展示状态与停止操作，可通过应用界面停止 |

每次新建录屏会话均需 Android 系统授权。首次隐私提示仅记录已阅读状态，不能代替系统授权。

## 本地保存与停止

画质、音频、播放模式和隐私提示确认状态保存在应用私有偏好设置中。设备信息、会话凭据和诊断状态在进程内使用，部分信息可保留到断开或进程结束。媒体分片和样片由内存缓冲，应用不主动写入相册或生成录屏文件。

通过通知、系统录屏控件或应用停止共享。停止会关闭媒体服务并释放采集资源，电视可能短暂播放已缓冲内容。离开前断开设备并确认电视已退出。可在 Android 设置中撤销权限或清除应用数据。

## English summary

The community build uses Android screen capture and optional playback capture. It does not record microphone input. Local HTTP media is unencrypted. The app keeps settings on the phone and holds recent media in memory. It has no ads, analytics service or developer-operated relay. Stop sharing and disconnect before leaving. Google and hotel services may have separate privacy practices.
