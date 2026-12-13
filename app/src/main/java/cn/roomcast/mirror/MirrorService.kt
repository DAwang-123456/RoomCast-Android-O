package cn.roomcast.mirror

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import java.util.Locale

class MirrorService : Service() {
    private val worker = HandlerThread("RoomCast-Session")
    private lateinit var queue: Handler
    private var video: VideoEncoder? = null
    private var audio: PlaybackAudio? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var server: LocalMedia? = null
    private var cast: CastControl? = null
    private var window: LiveWindow? = null
    private var ticket: Ticket? = null
    private lateinit var config: Settings
    private var ended = false
    private var controlGeneration = 0
    private var retries = 0
    private var bufferingSinceMs = 0L
    private var startedMs = 0L
    private var loadMs = 0L
    private var lastFrames = 0L
    private var lastBytes = 0L
    private var lastTick = 0L
    private lateinit var bitrateControl: BitrateControl
    private var segmentsAtLoad = 0L
    private var lastCount = 0L
    private var noticeUntilMs = 0L
    private var sampleResult = ""
    private var bits = 0
    private var contentSize = ""
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { finish("系统已结束屏幕分享") }
        override fun onCapturedContentResize(width: Int, height: Int) { contentSize = "${width}×${height}" }
    }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        worker.start()
        queue = Handler(worker.looper)
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START) {
            queue.post { command(intent?.action, intent?.getStringExtra("clipName")) }
            return START_NOT_STICKY
        }
        if (SessionInfo.active) return START_NOT_STICKY
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "屏幕镜像", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, MirrorService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_cast)
            .setContentTitle("正在分享整个屏幕").setContentText("点击停止镜像可结束共享")
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true).setContentIntent(open).addAction(Notification.Action.Builder(null, "停止镜像", stop).build())
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE).build()
        try {
            startForeground(23, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } catch (e: RuntimeException) {
            SessionInfo.status = "前台服务启动失败：${e.message}"
            stopSelf()
            return START_NOT_STICKY
        }
        SessionInfo.active = true
        SessionInfo.status = "正在准备硬件编码器"
        @Suppress("DEPRECATION")
        val grant = intent.getParcelableExtra<Intent>("grant")
        queue.post {
            try { setup(requireNotNull(grant) { "缺少录屏授权，请重新开始" }) }
            catch (e: Exception) { finish("启动失败：${e.message}") }
        }
        return START_NOT_STICKY
    }

    private fun command(action: String?, clipName: String?) {
        if (!SessionInfo.active || ended) { stopSelf(); return }
        when (action) {
            FREEZE -> window?.captureClip()?.let {
                SessionInfo.clip = SampleClip("sample-${java.util.UUID.randomUUID()}.mp4", it)
            }
            SAMPLE -> if (clipName != null && SessionInfo.clip?.name == clipName) connect(sample = true)
            LIVE -> {
                val now = SystemClock.elapsedRealtime()
                if (cast == null || (!SessionInfo.showingSample && now - loadMs < 5000)) return
                retries = 0
                if (SessionInfo.showingSample || cast?.player != "PLAYING") connect()
                else {
                    val sent = cast?.jumpForward(config.mode.segmentMs / 500.0) == true
                    SessionInfo.status = if (sent) "已请求电视向前跳播，请用秒表核对画面"
                        else "电视未提供可向前跳播的位置，继续当前播放"
                    noticeUntilMs = now + 4500
                    SessionInfo.canReload = false
                }
            }
            else -> finish("镜像已停止")
        }
    }

    private fun setup(grant: Intent) {
        val target = requireNotNull(SessionInfo.ticket) { "请先测试房间电视" }
        ticket = target
        check(wifiLink(this, target.device.address) == target.link) { "Wi-Fi 已变化，请重新测试" }
        config = Settings.read(this)
        bits = config.startBits
        bitrateControl = BitrateControl(bits)
        val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(Activity.RESULT_OK, grant)
            ?: error("屏幕录制授权无效")
        projection = p
        p.registerCallback(callback, queue)
        val live = LiveWindow(config.mode.segmentMs, config.sound,
            if (config.mode.classic) null else config.width to config.height, bits)
        window = live
        server = LocalMedia(target.link.address, target.reader) { name ->
            val clip = SessionInfo.clip
            if (SessionInfo.showingSample && clip != null && name == clip.name) LocalMedia.Body(clip.bytes, "video/mp4")
            else live.resource(name)
        }
        val onError: (String) -> Unit = { reason -> queue.post { finish(reason) }; Unit }
        val encoder = VideoEncoder(config.width, config.height, config.fps, bits, config.mode.segmentMs, onError)
        video = encoder
        encoder.start(live)
        if (config.sound) {
            val capture = PlaybackAudio(live, onError)
            audio = capture
            capture.start(p)
        }
        // Android 12L+ centers captured content on one fixed landscape surface throughout rotation.
        display = p.createVirtualDisplay("RoomCast", config.width, config.height, resources.configuration.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, encoder.inputSurface, null, queue)
        startedMs = SystemClock.elapsedRealtime()
        lastTick = startedMs
        SessionInfo.status = "正在编码首批媒体分片"
        tick.run()
    }

    private fun connect(sample: Boolean = false) {
        val t = ticket ?: return
        val baseUrl = server?.url ?: return
        val url = when {
            sample -> baseUrl.substringBeforeLast('/') + "/" + (SessionInfo.clip?.name ?: return)
            config.mode.dash -> baseUrl.substringBeforeLast('/') + "/live.mpd"
            else -> baseUrl
        }
        SessionInfo.showingSample = sample
        val generation = ++controlGeneration
        cast?.close()
        bufferingSinceMs = 0
        segmentsAtLoad = server?.segments?.get() ?: 0
        SessionInfo.canReload = false
        loadMs = SystemClock.elapsedRealtime()
        cast = CastControl(t.device, t.link.network::bindSocket, t.pin, url, false,
            { message -> queue.post { if (!ended && controlGeneration == generation) SessionInfo.status = message } },
            { reason, retry -> queue.post {
                if (!ended && generation == controlGeneration) {
                    if (sample) {
                        sampleResult = "电视样片：$reason"
                        connect()
                    } else if (retry && retries < 2) {
                        retries++
                        SessionInfo.status = "控制连接中断，正在重连（$retries/2）"
                        queue.postDelayed({ if (!ended && generation == controlGeneration) connect() }, 1500L * retries)
                    } else finish("投屏连接结束：$reason")
                }
            } }, fragmented = !config.mode.classic, sample = sample, dash = config.mode.dash).also { it.start() }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (ended) return
            try {
                update()
                if (!ended) queue.postDelayed(this, if (cast == null) 200L else 1000L)
            } catch (e: Exception) { finish("投屏异常：${e.message}") }
        }
    }

    private fun update() {
        val live = window ?: return
        val http = server ?: return
        val now = SystemClock.elapsedRealtime()
        // The numeric LAN address alone can recur in a different hotel or Wi-Fi network.
        val current = ticket ?: return
        val properties = getSystemService(android.net.ConnectivityManager::class.java)
            .getLinkProperties(current.link.network)
        if (properties == null || properties.linkAddresses.none { it.address == current.link.address }) {
            SessionInfo.ticket = null
            finish("投屏 Wi-Fi 已断开或地址已改变，请重新测试电视")
            return
        }
        if (cast == null && live.count() >= (if (config.mode == PlaybackMode.QUICK_TS) 2 else 3)) connect()
        if (cast == null && now - startedMs > 18000) { finish("未生成足够的分片，请降低画质后重试"); return }
        val segments = http.segments.get()
        val player = cast?.player.orEmpty()
        if (player != "BUFFERING") bufferingSinceMs = 0
        else if (bufferingSinceMs == 0L) bufferingSinceMs = now
        if (!SessionInfo.showingSample && cast != null && now - loadMs > 30000 &&
            (segments == segmentsAtLoad || System.nanoTime() - http.lastSegmentNs > 30_000_000_000L)) {
            finish("电视已超过 30 秒没有读取媒体分片。请重新运行彩条测试，并确认仍在酒店 Wi-Fi。")
            return
        }
        SessionInfo.canReload = cast != null && now - loadMs >= 5000 && now >= noticeUntilMs
        SessionInfo.sampleAvailable = !config.mode.classic && live.latestChunk != null && !SessionInfo.showingSample
        if (SessionInfo.showingSample) {
            sampleResult = when (player) {
                "PLAYING" -> "电视报告正在播放样片"
                "IDLE" -> "电视已结束样片播放"
                "BUFFERING" -> "电视正在缓冲样片"
                else -> "正在向电视发送最近画面的 MP4 样片"
            }
            SessionInfo.status = "$sampleResult · 可点返回直播"
            SessionInfo.canReload = true
            if (now - loadMs > 45000) connect()
        } else if (now >= noticeUntilMs && segments > segmentsAtLoad) SessionInfo.status = when (player) {
            "PLAYING" -> "电视报告正在播放"
            "BUFFERING" -> if (now - bufferingSinceMs >= 15000)
                "电视已取片，连续缓冲 ${(now - bufferingSinceMs) / 1000} 秒" else "电视正在缓冲"
            "PAUSED" -> "电视已暂停"
            else -> "电视已回读媒体分片"
        }
        val full = http.fullSegments.get()
        if (!SessionInfo.showingSample && config.auto && full > lastCount && segments > segmentsAtLoad) {
            val target = bitrateControl.sample(now, bits, http.lastTransferRatio, player)
            if (target != bits && runCatching { video?.setBitrate(target) }.isSuccess) bits = target
        }
        val dt = (now - lastTick).coerceAtLeast(1)
        val frames = live.frames
        val bytes = live.encodedBytes
        val sound = when { !config.sound -> "关闭"; audio?.nonSilent == true -> "检测到过非静音样本"; else -> "尚未检测到非静音样本" }
        SessionInfo.details = String.format(Locale.CHINA,
            "编码 %d×%d · %.1f FPS · %.2f Mbps\n目标 %.2f Mbps · 清单 %d 次 · 分片 %d 次\n内部音频：%s%s\n%s",
            config.width, config.height, (frames - lastFrames) * 1000.0 / dt, (bytes - lastBytes) * .008 / dt,
            bits / 1e6, http.playlists.get(), segments, sound, if (contentSize.isEmpty()) "" else "\n采集区域 $contentSize", video?.description.orEmpty())
        live.latestChunk?.let { latest ->
            val end = http.fetchedEndUs.get()
            val lag = cast?.reportedLag()
            val published = String.format(Locale.CHINA, "最近分片 %.2f 秒", latest.durationUs / 1e6)
            val fetched = if (end < 0) "" else String.format(Locale.CHINA,
                " · 取片落后 %.1f 秒", (latest.endUs - end).coerceAtLeast(0) / 1e6)
            val played = if (lag == null) "电视未报告直播距离" else
                String.format(Locale.CHINA, "电视播放距直播边缘 %.1f 秒", lag)
            SessionInfo.details += "\n$published$fetched"
            if (!SessionInfo.showingSample) SessionInfo.details += "\n$played"
            if (!config.mode.classic) {
                SessionInfo.details += "\n${if (config.mode.dash) "DASH" else "HLS"} / fMP4 · 本片 ${latest.pictures} 帧（首帧 IDR） · AAC ${latest.aacFrames} 帧"
                if (config.sound && !live.hasAudioRendition()) SessionInfo.details += "\n起播时缺少 AAC，当前仅发送视频"
            }
            http.newestVideo?.takeIf { !SessionInfo.showingSample && System.nanoTime() - it.writtenNs < 5_000_000_000L }?.let { tx ->
                val seal = tx.frameToPublishMs?.let { String.format(Locale.CHINA, "%.2f 秒", it / 1000) } ?: "未知"
                SessionInfo.details += String.format(Locale.CHINA, "\n片尾帧至封片 %s · 封片至取片 %.2f 秒", seal, tx.publishToRequestMs / 1000)
            }
            if (sampleResult.isNotEmpty()) SessionInfo.details += "\n$sampleResult"
        }
        lastTick = now
        lastFrames = frames
        lastBytes = bytes
        lastCount = full
    }

    private fun finish(message: String) {
        if (ended) return
        ended = true
        queue.removeCallbacksAndMessages(null)
        server?.close()
        cast?.stopPlayback()
        runCatching { display?.release() }
        runCatching { projection?.unregisterCallback(callback) }
        runCatching { projection?.stop() }
        runCatching { audio?.close() }
        runCatching { video?.stop() }
        SessionInfo.status = message
        SessionInfo.canReload = false
        SessionInfo.clip = null
        SessionInfo.sampleAvailable = false
        SessionInfo.showingSample = false
        SessionInfo.active = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        queue.post { if (!ended) finish("投屏服务已退出"); worker.quitSafely() }
        super.onDestroy()
    }
    companion object {
        const val START = "cn.roomcast.START"
        const val LIVE = "cn.roomcast.LIVE"
        const val FREEZE = "cn.roomcast.FREEZE"
        const val SAMPLE = "cn.roomcast.SAMPLE"
        const val STOP = "cn.roomcast.STOP"
        private const val CHANNEL = "mirror-session"
    }
}
