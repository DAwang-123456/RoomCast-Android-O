// SPDX-License-Identifier: Apache-2.0
// Upstream copyright 2026 Dmitry Dagunts.
// Adapted and modified for RoomCast (2026), Apache-2.0.
// https://github.com/ddagunts/ScreenCast/blob/60f2e9ab57361c98c3c14accb86db329b84ee546/app/src/main/java/io/github/ddagunts/screencast/media/VideoEncoder.kt
package cn.roomcast.mirror

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import java.nio.ByteBuffer
import kotlin.concurrent.thread

class VideoEncoder(
    private val width: Int,
    private val height: Int,
    private val fps: Int = 30,
    private val bitrate: Int = 3_000_000,
    private val intervalMs: Int,
    private val failure: (String) -> Unit,
) {
    interface Sink {
        fun onFormat(sps: ByteArray, pps: ByteArray)
        fun onSample(nalUnits: List<ByteArray>, ptsUs: Long, isKeyFrame: Boolean)
    }

    var description = ""
        private set
    private lateinit var codec: MediaCodec
    lateinit var inputSurface: Surface; private set
    @Volatile private var running = false
    private var sink: Sink? = null
    private var drainThread: Thread? = null
    private var syncThread: Thread? = null

    fun start(sink: Sink) {
        this.sink = sink
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            if (intervalMs < 1000) setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, intervalMs / 1000f)
            else setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, intervalMs / 1000)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
            setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / fps)
        }
        val candidates = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter {
            it.isEncoder && it.supportedTypes.contains("video/avc") &&
                runCatching { it.getCapabilitiesForType("video/avc").isFormatSupported(format) }.getOrDefault(false)
        }
        val selected = candidates.firstOrNull { it.isHardwareAccelerated }
            ?: candidates.firstOrNull { height <= 720 && fps <= 30 }
            ?: error("编码器不支持当前设置，请试 720p / 30 FPS 或 480p / 24 FPS")
        description = "${if (selected.isHardwareAccelerated) "硬件" else "系统软件"} · ${selected.name}"
        codec = MediaCodec.createByCodecName(selected.name)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = codec.createInputSurface()
        codec.start()
        running = true
        drainThread = thread(name = "video-encoder-drain", isDaemon = true) {
            try { drain() } catch (e: Exception) { if (running) failure("视频编码异常：${e.message}") }
        }
        syncThread = thread(name = "video-encoder-sync", isDaemon = true) { syncFrameLoop() }
    }

    fun stop() {
        running = false
        runCatching { syncThread?.interrupt() }
        runCatching { drainThread?.join(500) }
        runCatching { syncThread?.join(500) }
        runCatching { codec.signalEndOfInputStream() }
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { inputSurface.release() }
    }

    // KEY_I_FRAME_INTERVAL is a *hint* and vendor encoders miss it by up to a
    // second either way. LiveWindow only flushes at IDR boundaries, so we force
    // a sync frame on a fixed wall-clock cadence to keep segment durations —
    // and therefore the playlist's TARGETDURATION — predictable.
    private fun syncFrameLoop() {

        while (running) {
            try { Thread.sleep(intervalMs.toLong()) } catch (_: InterruptedException) { return }
            if (!running) return
            runCatching {
                codec.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                })
            }
        }
    }

    fun setBitrate(bits: Int) {
        codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bits) })
    }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        fun accept(nals: List<ByteArray>, timeUs: Long) {
            val newSps = nals.firstOrNull { it[0].toInt() and 31 == 7 } ?: sps
            val newPps = nals.firstOrNull { it[0].toInt() and 31 == 8 } ?: pps
            if (newSps != null && newPps != null &&
                (!newSps.contentEquals(sps) || !newPps.contentEquals(pps) || !formatSent)) {
                sink?.onFormat(newSps, newPps)
                formatSent = true
            }
            sps = newSps
            pps = newPps
            if (nals.any { it[0].toInt() and 31 in 1..5 }) {
                sink?.onSample(nals, timeUs, nals.any { it[0].toInt() and 31 == 5 })
            }
        }
        while (running) {
            val id = codec.dequeueOutputBuffer(info, 10000)
            if (id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val fmt = codec.outputFormat
                for (key in listOf("csd-0", "csd-1")) {
                    val buf = fmt.getByteBuffer(key) ?: continue
                    accept(AvcUnits.parameters(ByteArray(buf.remaining()).also { buf.get(it) }), 0)
                }
            } else if (id >= 0) {
                try {
                    if (info.size > 0) {
                        val bytes = ByteArray(info.size)
                        checkNotNull(codec.getOutputBuffer(id)).apply {
                            position(info.offset)
                            limit(info.offset + info.size)
                            get(bytes)
                        }
                        val nals = if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0)
                            AvcUnits.parameters(bytes) else AvcUnits.unpack(bytes)
                        check(nals.isNotEmpty()) { "编码输出缺少有效的 AVC 单元" }
                        accept(nals, info.presentationTimeUs)
                    }
                } finally { codec.releaseOutputBuffer(id, false) }
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
            }
        }
    }
    private var formatSent = false
}
