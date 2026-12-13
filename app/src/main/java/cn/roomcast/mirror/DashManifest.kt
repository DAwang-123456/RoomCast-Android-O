package cn.roomcast.mirror

import java.time.Instant

internal object DashManifest {
    fun render(originMs: Long, nowMs: Long, chunks: List<LiveWindow.Chunk>, width: Int, height: Int,
               bandwidth: Int, avc: String, audio: Boolean, compact: Boolean): String = buildString {
        val origin = Instant.ofEpochMilli(originMs)
        val now = Instant.ofEpochMilli(nowMs)
        val refresh = if (compact) "PT0.5S" else "PT1S"
        val delay = if (compact) "PT1.5S" else "PT3S"
        val window = if (compact) "PT3S" else "PT6S"
        append("""<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-live:2011" type="dynamic" availabilityStartTime="$origin" publishTime="$now" minimumUpdatePeriod="$refresh" minBufferTime="$refresh" suggestedPresentationDelay="$delay" timeShiftBufferDepth="$window">""")
        if (compact) append("""<ServiceDescription id="0"><Latency target="1500" min="1000" max="3000"/></ServiceDescription>""")
        append("""<Period id="mirror" start="PT0S">""")
        fun track(sound: Boolean) {
            val prefix = if (sound) "audio" else "video"
            val scale = if (sound) 48000 else 1_000_000
            append("""<AdaptationSet id="${if (sound) 2 else 1}" contentType="$prefix" mimeType="$prefix/mp4" startWithSAP="1">""")
            append("""<Representation id="$prefix" codecs="${if (sound) "mp4a.40.2" else avc}" bandwidth="${if (sound) 128000 else bandwidth}"""")
            if (sound) append(""" audioSamplingRate="48000"><AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="2"/>""")
            else append(""" width="$width" height="$height">""")
            val first = chunks.firstOrNull { !sound || it.audioBytes != null }
            val start = if (sound) first?.audioNumber else first?.number?.plus(1)
            if (compact) {
                append("""<SegmentTemplate timescale="$scale" startNumber="${start ?: 1}" initialization="$prefix.mp4" media="$prefix-n${'$'}Number${'$'}.m4s"><SegmentTimeline>""")
            } else {
                append("""<SegmentTemplate timescale="$scale" initialization="$prefix.mp4" media="$prefix-t${'$'}Time${'$'}.m4s"><SegmentTimeline>""")
            }
            for (chunk in chunks) {
                val duration = if (sound) chunk.aacFrames * 1024L else chunk.durationUs
                if (duration == 0L) continue
                val time = if (sound) chunk.audioStartTick else chunk.endUs - chunk.durationUs
                append("""<S t="$time" d="$duration"/>""")
            }
            append("</SegmentTimeline></SegmentTemplate></Representation></AdaptationSet>")
        }
        track(false)
        if (audio) track(true)
        append("""</Period><UTCTiming schemeIdUri="urn:mpeg:dash:utc:direct:2014" value="$now"/></MPD>""")
    }
}
