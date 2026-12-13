package cn.roomcast.mirror

import android.annotation.SuppressLint
import android.media.*
import android.media.projection.MediaProjection
import kotlin.concurrent.thread

class PlaybackAudio(private val live: LiveWindow, private val failure: (String) -> Unit) {
    private val rate = 48000
    private var recorder: AudioRecord? = null
    private var encoder: MediaCodec? = null
    @Volatile private var running = false
    @Volatile var nonSilent = false
        private set
    private var worker: Thread? = null

    @SuppressLint("MissingPermission")
    fun start(projection: MediaProjection) {
        val mask = AudioFormat.CHANNEL_IN_STEREO
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).build()
        val record = AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(AudioFormat.Builder().setChannelMask(mask).setSampleRate(rate)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(32768, AudioRecord.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT)))
            .build()
        recorder = record
        check(record.state == AudioRecord.STATE_INITIALIZED) { "内部音频采集初始化失败" }
        val codec = MediaCodec.createEncoderByType("audio/mp4a-latm")
        encoder = codec
        val fmt = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, 2).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 128000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        record.startRecording()
        check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "系统未开始内部音频采集" }
        running = true
        worker = thread(name = "RoomCast-AAC") {
            try { pump(record, codec) }
            catch (e: Exception) { if (running) failure("内部音频采集异常：${e.message}") }
        }
    }

    private fun pump(record: AudioRecord, codec: MediaCodec) {
        val pcm = ByteArray(4096)
        val info = MediaCodec.BufferInfo()
        val stamp = AudioTimestamp()
        var frame = 0L
        var origin = System.nanoTime() / 1000
        var lastStampUs = 0L
        var lastPts = 0L
        while (running) {
            val i = codec.dequeueInputBuffer(10000)
            if (i >= 0) {
                val n = record.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                if (!running) break
                check(n > 0) { "AudioRecord 返回 $n" }
                if (!nonSilent) nonSilent = (0 until n).any { pcm[it].toInt() != 0 }
                val now = System.nanoTime() / 1000
                if (now - lastStampUs > 500000 && record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    origin = stamp.nanoTime / 1000 - stamp.framePosition * 1000000 / rate
                    lastStampUs = now
                }
                val pts = maxOf(lastPts + 1, origin + frame * 1000000 / rate)
                codec.getInputBuffer(i)!!.apply { clear(); put(pcm, 0, n) }
                codec.queueInputBuffer(i, 0, n, pts, 0)
                frame += n / 4
                lastPts = pts
            }
            while (running) {
                val o = codec.dequeueOutputBuffer(info, 0)
                if (o < 0) break
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    val bytes = ByteArray(info.size)
                    codec.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size); get(bytes) }
                    live.aac(bytes, info.presentationTimeUs)
                }
                codec.releaseOutputBuffer(o, false)
            }
        }
    }

    fun close() {
        running = false
        runCatching { recorder?.stop() }
        worker?.join(1500)
        runCatching { recorder?.release() }
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
    }
}
