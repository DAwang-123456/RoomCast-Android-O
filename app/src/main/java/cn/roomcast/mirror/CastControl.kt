package cn.roomcast.mirror

import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.Socket
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.*
import kotlin.concurrent.thread

/** Only the public test card may use an unpinned leaf certificate. */
class CastControl(
    private val device: Device, private val bindSocket: (Socket) -> Unit, private val expectedPin: ByteArray?,
    private val url: String, private val probe: Boolean,
    private val onState: (String) -> Unit, private val onFailure: (String, Boolean) -> Unit,
    private val fragmented: Boolean = false, private val sample: Boolean = false, private val dash: Boolean = false,
) : AutoCloseable {
    @Volatile var pin: ByteArray? = null
        private set
    @Volatile var player = ""
        private set
    @Volatile private var closed = false
    @Volatile private var socket: Socket? = null
    @Volatile private var out: DataOutputStream? = null
    @Volatile private var transport = ""
    @Volatile private var mediaId = 0
    @Volatile private var lastReceive = 0L
    private val heartbeat = Executors.newSingleThreadScheduledExecutor()
    private val sender = "sender-" + java.util.UUID.randomUUID().toString()
    private var lastRequest = 0
    private var loaded = false
    private val position = LivePosition()
    private val optionalRequests = LinkedHashMap<Int, String>()
    fun reportedLag() = position.reportedLag(System.nanoTime() / 1_000_000)

    fun jumpForward(margin: Double): Boolean {
        val target = position.seekTarget(System.nanoTime() / 1_000_000, margin) ?: return false
        if (closed || mediaId <= 0 || player != "PLAYING") return false
        return runCatching {
            send(transport, MEDIA, json("SEEK").put("mediaSessionId", mediaId).put("currentTime", target))
            true
        }.getOrDefault(false)
    }

    fun start() {
        thread(name = "RoomCast-Control") {
            try {
                check(probe || expectedPin != null)
                val trust = object : X509TrustManager {
                    override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
                    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                        throw CertificateException("不接受客户端证书")
                    }
                    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                        val leaf = chain.firstOrNull() ?: throw CertificateException("没有设备证书")
                        leaf.checkValidity()
                        val digest = MessageDigest.getInstance("SHA-256").digest(leaf.encoded)
                        if (expectedPin != null && !MessageDigest.isEqual(expectedPin, digest))
                            throw CertificateException("设备证书已更改，请重新测试电视")
                        pin = digest
                    }
                }
                val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
                val raw = Socket()
                socket = raw
                if (closed) { raw.close(); return@thread }
                bindSocket(raw)
                raw.connect(InetSocketAddress(device.address, device.port), 6000)
                val s = tls.socketFactory.createSocket(raw, device.address.hostAddress, device.port, true) as SSLSocket
                socket = s
                if (closed) { s.close(); return@thread }
                s.soTimeout = 15000
                s.startHandshake()
                out = DataOutputStream(s.outputStream)
                lastReceive = System.nanoTime()
                send(ROOT, CONNECTION, json("CONNECT"))
                send(ROOT, RECEIVER, json("LAUNCH").put("appId", APP))
                onState("控制通道已连接，正在打开默认接收器")
                heartbeat.scheduleWithFixedDelay({
                    try {
                        if (System.nanoTime() - lastReceive > 17_000_000_000L) throw IOException("心跳超时")
                        send(ROOT, HEARTBEAT, json("PING"))
                        val id = mediaId
                        if (!probe && id > 0) send(transport, MEDIA, json("GET_STATUS").put("mediaSessionId", id))
                    } catch (e: Exception) { fail(e.message ?: "心跳中断", true) }
                }, 4, 4, TimeUnit.SECONDS)
                val input = DataInputStream(s.inputStream)
                while (!closed) {
                    val size = input.readInt()
                    require(size in 1..65536) { "无效的 Cast 消息长度" }
                    val bytes = ByteArray(size)
                    input.readFully(bytes)
                    lastReceive = System.nanoTime()
                    receive(CastMessage.decode(bytes))
                }
            } catch (e: Exception) {
                fail(e.message ?: e.javaClass.simpleName, e is IOException && e !is SSLHandshakeException)
            }
        }
    }

    private fun receive(msg: CastMessage) {
        if (msg.destinationId != sender && msg.destinationId != "*") return
        val data = JSONObject(msg.payloadUtf8)
        val type = data.optString("type")
        when {
            msg.namespace == HEARTBEAT && type == "PING" -> send(msg.sourceId, HEARTBEAT, json("PONG"))
            msg.namespace == CONNECTION && type == "CLOSE" -> fail("接收器已关闭会话", false)
            msg.namespace == RECEIVER && type == "LAUNCH_ERROR" ->
                fail("电视拒绝默认接收器：${data.optString("reason")}", false)
            msg.namespace == RECEIVER && type == "RECEIVER_STATUS" -> {
                val apps = data.optJSONObject("status")?.optJSONArray("applications") ?: return
                val app = (0 until apps.length()).mapNotNull { apps.optJSONObject(it) }.firstOrNull { it.optString("appId") == APP }
                if (app == null) {
                    if (loaded) fail("电视已切换到其他接收器", false)
                    return
                }
                if (loaded) return
                transport = app.getString("transportId")
                send(transport, CONNECTION, json("CONNECT"))
                val mime = if (sample) "video/mp4" else if (dash) LocalMedia.DASH else LocalMedia.HLS
                val title = if (probe) "房间投屏 · 彩条测试" else if (sample) "房间投屏 · 最近画面" else "房间投屏"
                val media = JSONObject().put("contentId", url).put("contentType", mime)
                    .put("streamType", if (probe || sample) "BUFFERED" else "LIVE")
                    .put("metadata", JSONObject().put("metadataType", 0).put("title", title))
                if (!sample && !dash) media.put("hlsSegmentFormat", if (fragmented) "fmp4" else "ts")
                    .put("hlsVideoSegmentFormat", if (fragmented) "fmp4" else "mpeg2_ts")
                send(transport, MEDIA, json("LOAD").put("sessionId", app.getString("sessionId"))
                    .put("media", media).put("autoplay", true))
                loaded = true
                onState("电视已启动接收器，等待回读播放列表和分片")
            }
            msg.namespace == MEDIA && msg.sourceId == transport -> {
                val optional = synchronized(this) { optionalRequests.remove(data.optInt("requestId", -1)) }
                if (optional != null && type in setOf("INVALID_REQUEST", "ERROR", "INVALID_PLAYER_STATE")) return
                when (type) {
                    "LOAD_FAILED", "INVALID_REQUEST", "LOAD_CANCELLED", "ERROR" -> fail("电视媒体错误 $type", false)
                    "MEDIA_STATUS" -> {
                        val status = data.optJSONArray("status")?.optJSONObject(0) ?: return
                        val contentId = status.optJSONObject("media")?.optString("contentId").orEmpty()
                        if (contentId.isNotEmpty() && contentId != url) {
                            if (mediaId > 0) fail("电视已切换媒体", false)
                            return
                        }
                        val id = status.optInt("mediaSessionId")
                        if (mediaId > 0 && id != mediaId && contentId != url) return
                        if (contentId == url || mediaId == id || (loaded && data.optInt("requestId") == loadRequest)) mediaId = id
                        if (mediaId <= 0 || mediaId != id) return
                        player = status.optString("playerState")
                        if (!probe) position.update(status, System.nanoTime() / 1_000_000)
                        val reason = status.optString("idleReason")
                        if (player == "IDLE" && reason.isNotEmpty() && !((probe || sample) && reason == "FINISHED"))
                            fail("电视停止播放：$reason", false)
                    }
                }
            }
        }
    }
    @Volatile private var loadRequest = -1
    @Synchronized private fun send(to: String, ns: String, payload: JSONObject) {
        if (ns == MEDIA || ns == RECEIVER) {
            payload.put("requestId", ++lastRequest)
            when (val type = payload.optString("type")) {
                "LOAD" -> loadRequest = lastRequest
                "GET_STATUS", "SEEK" -> {
                    if (optionalRequests.size == 16) optionalRequests.remove(optionalRequests.keys.first())
                    optionalRequests[lastRequest] = type
                }
            }
        }
        val data = CastMessage(sender, to, ns, payload.toString()).encode()
        out?.apply { writeInt(data.size); write(data); flush() } ?: throw IOException("控制通道未连接")
    }
    @Synchronized private fun fail(reason: String, retryable: Boolean) {
        if (closed) return
        close()
        onFailure(reason, retryable)
    }
    fun stopPlayback() {
        thread(name = "RoomCast-Disconnect") {
            try {
                if (!closed && mediaId > 0) send(transport, MEDIA, json("STOP").put("mediaSessionId", mediaId))
            } catch (_: Exception) {} finally { close() }
        }
    }
    override fun close() {
        closed = true
        heartbeat.shutdownNow()
        runCatching { socket?.close() }
    }
    private fun json(type: String) = JSONObject().put("type", type)
    companion object {
        private const val APP = "CC1AD845"
        private const val ROOT = "receiver-0"
        private const val CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val MEDIA = "urn:x-cast:com.google.cast.media"
    }
}
