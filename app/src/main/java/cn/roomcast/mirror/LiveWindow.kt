package cn.roomcast.mirror

import java.util.ArrayDeque
import java.util.Locale

/** The encoder and audio pump share this lock. Published fragments are immutable. */
class LiveWindow(private val segmentMs: Int, private val withAudio: Boolean,
                 private val dimensions: Pair<Int, Int>? = null, private val bandwidth: Int = 3_000_000) : VideoEncoder.Sink {
    data class Chunk(val number: Long, val durationUs: Long, val endUs: Long, val bytes: ByteArray,
        val audioBytes: ByteArray? = null, val audioDurationUs: Long = 0, val pictures: Int = 0,
        val aacFrames: Int = 0, val audioStartTick: Long = 0, val lastVideoPtsNs: Long? = null,
        val audioNumber: Long = 0, val publishedNs: Long = System.nanoTime()) {
        val size get() = bytes.size + (audioBytes?.size ?: 0)
    }
    private var mp4: Mp4Media? = null
    private var videoSamples = ArrayList<Mp4Media.Sample>()
    private var audioSamples = ArrayList<Mp4Media.Sample>()
    private val recentRuns = ArrayDeque<Mp4Media.Run>()
    private var recentBytes = 0
    private var audioOffered = false
    private var audioNumber = 0L
    private var audioNextTick = -1L
    private data class Aac(val timeUs: Long, val bytes: ByteArray)
    private val mux = TsMuxer(48000, 2, withAudio)
    private data class Video(val nals: List<ByteArray>, val timeUs: Long, val key: Boolean)
    private val video = ArrayDeque<Video>()
    private var latestAacUs = Long.MIN_VALUE
    @Volatile var latestChunk: Chunk? = null
        private set
    private val audio = ArrayDeque<Aac>()
    private val chunks = ArrayDeque<Chunk>()
    private var originMs = 0L
    private var audioLayoutLocked = false
    private var ready = false
    private var firstUs = -1L
    private var startUs = -1L
    private var number = 0L
    private var shiftUs = 0L
    private var heldBytes = 0
    @Volatile var frames = 0L
        private set
    @Volatile var encodedBytes = 0L
        private set

    @Synchronized override fun onFormat(sps: ByteArray, pps: ByteArray) {
        dimensions?.let { (width, height) ->
            val old = mp4
            if (old == null) mp4 = Mp4Media(width, height, sps, pps)
            else check(old.sps.contentEquals(sps) && old.pps.contentEquals(pps)) { "视频编码参数已改变，请重新开始镜像" }
        }
        mux.setSpsPps(sps, pps)
        ready = true
    }

    @Synchronized fun aac(bytes: ByteArray, monotonicUs: Long) {
        if (audio.size >= 192) audio.removeFirst()
        audio.addLast(Aac(monotonicUs, bytes))
        latestAacUs = monotonicUs
        drainVideo()
    }

    @Synchronized override fun onSample(nalUnits: List<ByteArray>, ptsUs: Long, isKeyFrame: Boolean) {
        if (!ready || (firstUs < 0 && !isKeyFrame)) return
        if (firstUs < 0) {
            val now = System.nanoTime() / 1000
            if (kotlin.math.abs(now - ptsUs) > 5_000_000) shiftUs = now - ptsUs
            firstUs = ptsUs + shiftUs
            originMs = System.currentTimeMillis() - (now - firstUs) / 1000
        }
        val frame = Video(nalUnits, ptsUs + shiftUs - firstUs, isKeyFrame)
        if ((dimensions == null && segmentMs == 2000) || !withAudio) muxFrame(frame)
        else {
            video.addLast(frame)
            drainVideo()
        }
        encodedBytes += nalUnits.sumOf { it.size.toLong() }
        frames++
    }

    private fun drainVideo() {
        // Delay sealing briefly to include AAC samples emitted after the matching video frame.
        while (video.isNotEmpty()) {
            val head = video.first
            if (withAudio && latestAacUs < firstUs + head.timeUs &&
                video.last.timeUs - head.timeUs < 250_000 && video.size < 24) break
            muxFrame(video.removeFirst())
        }
    }

    private fun muxFrame(frame: Video) {
        val (nalUnits, time, isKeyFrame) = frame
        while (audio.isNotEmpty() && audio.first.timeUs < firstUs + time) {
            val item = audio.removeFirst()
            if (startUs >= 0 && item.timeUs >= firstUs + startUs) {
                val relative = item.timeUs - firstUs
                if (mp4 == null) mux.writeAudioFrame(item.bytes, relative)
                else {
                    val tick = relative * 48 / 1000
                    if (audioNextTick < 0 || (audioSamples.isEmpty() && kotlin.math.abs(audioNextTick - tick) > 4800)) {
                        audioNextTick = tick
                    }
                    audioSamples.add(Mp4Media.Sample(item.bytes, audioNextTick, true))
                    audioNextTick += 1024
                }
            }
        }
        if (isKeyFrame && (startUs < 0 || time - startUs >= segmentMs * 750L)) {
            if (startUs >= 0) {
                val chunk = mp4?.let { sealMp4(it, time) } ?: Chunk(number, time - startUs, time, mux.drainTo())
                number++
                chunks.addLast(chunk)
                latestChunk = chunk
                heldBytes += chunk.size
                val maxChunks = if (segmentMs == 500) 16 else 9
                while (chunks.size > maxChunks || (heldBytes > 24 * 1024 * 1024 && chunks.size > 4)) {
                    heldBytes -= chunks.removeFirst().size
                }
            }
            startUs = time
            if (mp4 == null) mux.writeTablesAndKeyframe(nalUnits, time)
        } else {
            check(time - startUs < 8_000_000) { "硬件编码器未按时生成关键帧" }
            if (mp4 == null) mux.writeFrame(nalUnits, time, isKeyFrame)
        }
        mp4?.let { videoSamples.add(it.videoSample(nalUnits, time, isKeyFrame)) }
    }

    private fun sealMp4(pack: Mp4Media, end: Long): Chunk {
        check(videoSamples.first().sync)
        val videoRun = Mp4Media.Run(videoSamples, videoSamples.indices.map {
            val next = videoSamples.getOrNull(it + 1)?.time ?: end
            (next - videoSamples[it].time).toInt().also { delta -> check(delta > 0) { "编码画面时间戳未递增" } }
        })
        recentRuns.addLast(videoRun)
        recentBytes += videoRun.samples.sumOf { it.data.size }
        while (recentRuns.size > 1 && (recentRuns.size > 3 || recentBytes > 6 * 1024 * 1024)) {
            recentBytes -= recentRuns.removeFirst().samples.sumOf { it.data.size }
        }
        val audioRun = audioSamples.takeIf { it.isNotEmpty() }?.let { Mp4Media.Run(it, List(it.size) { 1024 }) }
        if (!audioLayoutLocked && audioRun != null) audioOffered = withAudio
        videoSamples = ArrayList()
        audioSamples = ArrayList()
        return Chunk(number, end - startUs, end, pack.fragment(number, videoRun),
            audioRun?.let { pack.fragment(number, it) }, (audioRun?.duration ?: 0) * 1000000L / 48000,
            videoRun.samples.size, audioRun?.samples?.size ?: 0, audioRun?.samples?.first()?.time ?: 0,
            if (shiftUs == 0L) (firstUs + videoRun.samples.last().time) * 1000 else null,
            if (audioRun != null) ++audioNumber else 0)
    }

    @Synchronized fun captureClip(): ByteArray? {
        if (recentRuns.isEmpty()) return null
        return mp4?.clip(Mp4Media.Run(recentRuns.flatMap { it.samples }, recentRuns.flatMap { it.durations }))
    }
    @Synchronized fun hasAudioRendition() = audioOffered
    @Synchronized fun count() = chunks.size
    @Synchronized fun get(id: Long) = chunks.firstOrNull { it.number == id }

    @Synchronized fun resource(name: String): LocalMedia.Body? {
        val pack = mp4
        fun manifest(text: String) = LocalMedia.Body(text.toByteArray(), LocalMedia.HLS)
        if (pack == null) {
            if (name == "live.m3u8") return manifest(playlist())
            return name.takeIf { it.endsWith(".ts") }?.removeSuffix(".ts")?.toLongOrNull()?.let { get(it) }
                ?.let { LocalMedia.Body(it.bytes, "video/mp2t", it.durationUs, it.endUs) }
        }
        if (name == "live.m3u8" || name == "live.mpd") audioLayoutLocked = true
        if (name == "live.mpd") {
            val compact = segmentMs == 500
            val listed = if (compact) chunks.filter { it.endUs > chunks.last.endUs - 3_000_000L }
                else chunks.toList().takeLast(6)
            val xml = DashManifest.render(originMs, System.currentTimeMillis(), listed,
                dimensions!!.first, dimensions.second, bandwidth, pack.codec, audioOffered, compact)
            return LocalMedia.Body(xml.toByteArray(), LocalMedia.DASH)
        }
        val sound = audioOffered
        if (name == "live.m3u8") return manifest(buildString {
            append("#EXTM3U\n#EXT-X-VERSION:7\n#EXT-X-INDEPENDENT-SEGMENTS\n")
            if (sound) append("#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"Internal audio\",DEFAULT=YES,AUTOSELECT=YES,URI=\"audio.m3u8\"\n")
            append("#EXT-X-STREAM-INF:BANDWIDTH=${bandwidth + 256000},RESOLUTION=${dimensions!!.first}x${dimensions.second},CODECS=\"${pack.codec}")
            if (sound) append(",mp4a.40.2")
            append('"')
            if (sound) append(",AUDIO=\"audio\"")
            append("\nvideo.m3u8\n")
        })
        val audio = name.startsWith("audio")
        if (audio && !sound) return null
        val prefix = if (audio) "audio" else "video"
        val type = if (audio) "audio/mp4" else "video/mp4"
        if (name == "$prefix.mp4") return LocalMedia.Body(if (audio) pack.audioInit else pack.videoInit, type)
        if (name == "$prefix.m3u8") return manifest(playlist(prefix))
        if (!name.startsWith("$prefix-")) return null
        val id = name.removePrefix("$prefix-").removePrefix("t").removePrefix("n").substringBefore('.').toLongOrNull() ?: return null
        val chunk = when (name) {
            "$prefix-$id.m4s" -> get(id)
            "$prefix-n$id.m4s" -> if (audio) chunks.firstOrNull { it.audioNumber == id && it.audioBytes != null }
                else get(id - 1)
            "$prefix-t$id.m4s" -> chunks.firstOrNull {
                if (audio) it.audioBytes != null && it.audioStartTick == id else it.endUs - it.durationUs == id
            }
            else -> null
        } ?: return null
        val bytes = if (audio) chunk.audioBytes ?: return null else chunk.bytes
        return LocalMedia.Body(bytes, type, if (audio) chunk.audioDurationUs else chunk.durationUs, chunk.endUs,
            if (audio) null else chunk.publishedNs, if (audio) null else chunk.lastVideoPtsNs)
    }

    @Synchronized fun playlist(prefix: String? = null): String = buildString {
        val listed = chunks.toList().takeLast(if (segmentMs <= 1000) 4 else 6)
        append("#EXTM3U\n#EXT-X-VERSION:${if (prefix == null) 3 else 7}\n")
        append("#EXT-X-TARGETDURATION:${(segmentMs + 999) / 1000 + 1}\n")
        append("#EXT-X-MEDIA-SEQUENCE:${listed.firstOrNull()?.number ?: 0}\n")
        if (prefix != null) append("#EXT-X-MAP:URI=\"$prefix.mp4\"\n")
        for (chunk in listed) {
            val audio = prefix == "audio"
            val duration = if (audio && chunk.audioDurationUs > 0) chunk.audioDurationUs else chunk.durationUs
            if (audio && chunk.audioBytes == null) append("#EXT-X-GAP\n")
            if (prefix == null) append(String.format(Locale.US, "#EXTINF:%.3f,\n%d.ts\n", duration / 1e6, chunk.number))
            else append(String.format(Locale.US, "#EXTINF:%.6f,\n%s-%d.m4s\n", duration / 1e6, prefix, chunk.number))
        }
    }
}
