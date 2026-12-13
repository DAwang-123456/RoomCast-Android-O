package cn.roomcast.mirror

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

class LocalMedia(address: InetAddress, private val allowedReader: InetAddress?,
                 private val resource: (String) -> Body?) : AutoCloseable {
    data class Body(val bytes: ByteArray, val type: String, val mediaUs: Long = 0, val endUs: Long = -1,
        val videoPublishedNs: Long? = null, val lastFrameNs: Long? = null)
    data class VideoTransfer(val endUs: Long, val writtenNs: Long, val frameToPublishMs: Double?,
        val publishToRequestMs: Double)
    @Volatile var newestVideo: VideoTransfer? = null
        private set
    private val token = UUID.randomUUID().toString()
    private val listener = ServerSocket(0, 8, address)
    private val workers = ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, ArrayBlockingQueue(8))
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    val url = "http://${address.hostAddress}:${listener.localPort}/$token/live.m3u8"
    val playlists = AtomicLong()
    val segments = AtomicLong()
    val fullSegments = AtomicLong()
    val fetchedEndUs = AtomicLong(-1)
    @Volatile var lastReader: InetAddress? = null
        private set
    @Volatile var multipleReaders = false
        private set

    @Synchronized private fun recordReader(reader: InetAddress) {
        if (lastReader == null) lastReader = reader
        else if (lastReader != reader) multipleReaders = true
    }

    @Synchronized fun confirmedReader(): InetAddress? =
        lastReader?.takeUnless { multipleReaders }

    @Volatile var lastTransferRatio = 0.0
        private set
    @Volatile var lastSegmentNs = 0L
        private set

    init {
        thread(name = "RoomCast-HTTP", isDaemon = true) {
            while (!listener.isClosed) {
                val client = try { listener.accept() } catch (_: java.io.IOException) { break }
                sockets.add(client)
                try {
                    workers.execute {
                        try {
                            client.use {
                                // Only the synthetic test card is served before reader confirmation.
                                val accepted = if (allowedReader != null) allowedReader == it.inetAddress
                                    else isLocalEndpoint(it.inetAddress)
                                if (accepted) handle(it)
                            }
                        }
                        catch (_: java.io.IOException) { /* Receiver closed or timed out. */ }
                        finally { sockets.remove(client) }
                    }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    sockets.remove(client)
                    client.close()
                }
            }
        }
    }

    private fun handle(client: Socket) {
        client.soTimeout = 4000
        val input = BufferedInputStream(client.getInputStream())
        val header = ByteArrayOutputStream()
        var marker = 0
        while (header.size() < 8192) {
            val b = input.read()
            if (b < 0) return
            header.write(b)
            marker = (marker shl 8) or b
            if (marker == 0x0d0a0d0a) break
        }
        if (marker != 0x0d0a0d0a) return
        val lines = header.toString("ISO-8859-1").split("\r\n")
        val request = lines.first().split(" ")
        if (request.size != 3) return
        val (method, path) = request
        val output = client.getOutputStream()
        val cors = "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Private-Network: true\r\n" +
            "Access-Control-Allow-Methods: GET, HEAD, OPTIONS\r\nAccess-Control-Allow-Headers: Range, Content-Type\r\n" +
            "Access-Control-Expose-Headers: Content-Length, Content-Range, Accept-Ranges\r\n"
        fun headers(status: String, size: Int, extra: String = "") {
            output.write(("HTTP/1.1 $status\r\n${cors}Cache-Control: no-store\r\nConnection: close\r\nContent-Length: $size\r\n$extra\r\n").toByteArray(Charsets.US_ASCII))
        }
        if (!path.startsWith("/$token/")) { headers("404 Not Found", 0); return }
        if (method == "OPTIONS") { headers("204 No Content", 0); return }
        if (method != "GET" && method != "HEAD") { headers("405 Method Not Allowed", 0); return }
        val name = path.removePrefix("/$token/").substringBefore('?')
        val requestedNs = System.nanoTime()
        val body = resource(name) ?: run { headers("404 Not Found", 0); return }
        val size = body.bytes.size
        val range = lines.firstOrNull { it.startsWith("Range:", true) }?.substringAfter(':')?.trim()
        val span = range?.let { parseRange(it, size) }
        if (range != null && span == null) { headers("416 Range Not Satisfiable", 0, "Content-Range: bytes */$size\r\n"); return }
        val start = span?.first ?: 0
        val end = span?.last ?: size - 1
        val count = end - start + 1
        val content = "Content-Type: ${body.type}\r\nAccept-Ranges: bytes\r\n"
        if (span == null) headers("200 OK", count, content)
        else headers("206 Partial Content", count, content + "Content-Range: bytes $start-$end/$size\r\n")
        if (method == "HEAD") return
        val begin = System.nanoTime()
        output.write(body.bytes, start, count)
        output.flush()
        if (body.mediaUs > 0) {
            recordReader(client.inetAddress)
            val writtenNs = System.nanoTime()
            lastSegmentNs = writtenNs
            if (count == size) {
                recordVideo(body, requestedNs, writtenNs)
                lastTransferRatio = (writtenNs - begin) / (1000.0 * body.mediaUs)
                fullSegments.incrementAndGet()
            }
            if (body.endUs >= 0) fetchedEndUs.accumulateAndGet(body.endUs, ::maxOf)
            segments.incrementAndGet()
        } else if (body.type == HLS || body.type == DASH) playlists.incrementAndGet()
    }

    @Synchronized private fun recordVideo(body: Body, requestedNs: Long, writtenNs: Long) {
        val published = body.videoPublishedNs ?: return
        if (body.endUs <= (newestVideo?.endUs ?: -1L)) return
        val captureMs = body.lastFrameNs?.takeIf { it <= published }?.let { (published - it) / 1e6 }
        newestVideo = VideoTransfer(body.endUs, writtenNs, captureMs, (requestedNs - published).coerceAtLeast(0) / 1e6)
    }

    override fun close() {
        listener.close()
        workers.shutdownNow()
        sockets.forEach { runCatching { it.close() } }
        sockets.clear()
    }

    companion object {
        const val DASH = "application/dash+xml"
        const val HLS = "application/vnd.apple.mpegurl"
        fun parseRange(text: String, size: Int): IntRange? {
            val match = Regex("bytes=([0-9]*)-([0-9]*)").matchEntire(text) ?: return null
            val (lo, hi) = match.destructured
            if (size == 0) return null
            if (lo.isEmpty()) {
                val count = hi.toLongOrNull()?.takeIf { it > 0 } ?: return null
                return (size - minOf(size.toLong(), count).toInt()) until size
            }
            val start = lo.toIntOrNull()?.takeIf { it in 0 until size } ?: return null
            val end = if (hi.isEmpty()) size - 1 else hi.toLongOrNull()?.coerceAtMost(size - 1L)?.toInt() ?: return null
            return if (end >= start) start..end else null
        }
    }
}
