package cn.roomcast.mirror

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(Parameterized::class)
class MediaTest(private val mode: PlaybackMode) {
    companion object {
        @JvmStatic @Parameterized.Parameters(name = "{0}")
        fun modes() = PlaybackMode.entries.toList()
    }
    @get:Rule val folder = TemporaryFolder()

    private fun ffmpeg(vararg args: String) {
        val log = File(folder.root, "ffmpeg.log")
        val proc = ProcessBuilder("ffmpeg", "-nostdin", "-v", "error", "-xerror", *args)
            .directory(folder.root).redirectErrorStream(true).redirectOutput(log).start()
        if (!proc.waitFor(30, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            fail("FFmpeg timeout")
        }
        assertEquals(log.readText(), 0, proc.exitValue())
    }

    @Test fun decodePublishedMedia() {
        assumeTrue("Install ffmpeg with libx264 for media tests",
            runCatching { ProcessBuilder("ffmpeg", "-version").start().waitFor() == 0 }.getOrDefault(false))
        ffmpeg("-f","lavfi","-i","testsrc2=s=160x96:r=24","-t","9","-c:v","libx264","-threads","1",
            "-profile:v","baseline","-x264-params","aud=1:keyint=12:min-keyint=12:scenecut=0","-f","h264","frames.264")
        ffmpeg("-f","lavfi","-i","sine=frequency=440:sample_rate=48000","-ac","2","-t","9",
            "-c:a","aac","-b:a","96k","-f","adts","sound.aac")
        val nals = AvcUnits.unpack(File(folder.root, "frames.264").readBytes())
        fun type(nal: ByteArray) = nal[0].toInt() and 31
        val frames = mutableListOf<MutableList<ByteArray>>()
        for (nal in nals) {
            if (type(nal) == 9) frames.add(mutableListOf())
            frames.last().add(nal)
        }
        assertEquals(216, frames.size)
        val audio = File(folder.root, "sound.aac").readBytes()
        val window = LiveWindow(mode.segmentMs, true, if (mode.classic) null else 160 to 96)
        window.onFormat(nals.first { type(it) == 7 }, nals.first { type(it) == 8 })
        val base = System.nanoTime() / 1000
        var offset = 0
        var samples = 0L
        frames.forEachIndexed { index, frame ->
            val t = index * 1000000L / 24
            // Deliver the AAC encoder output 150 ms late, preserving its original timestamps.
            while (offset + 7 < audio.size && samples * 1000000 / 48000 <= t - 150000) {
                val len = ((audio[offset+3].toInt() and 3) shl 11) or
                    ((audio[offset+4].toInt() and 255) shl 3) or ((audio[offset+5].toInt() and 255) ushr 5)
                require(len > 7 && offset + len <= audio.size)
                window.aac(audio.copyOfRange(offset+7, offset+len), base + samples * 1000000 / 48000)
                offset += len
                samples += 1024
            }
            window.onSample(frame, base + t, frame.any { type(it) == 5 })
        }
        assertTrue(window.count() >= 4)
        fun fetch(name: String) = requireNotNull(window.resource(name)) { name }.bytes
        fun append(path: String, name: String) = File(folder.root, path).appendBytes(fetch(name))
        fun playlist(name: String) = fetch(name).decodeToString().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.also { assertTrue(it.isNotEmpty()) }
        if (mode.classic) {
            playlist("live.m3u8").forEach { append("live.ts", it) }
            ffmpeg("-i","live.ts","-map","0:v:0","-map","0:a:0","-f","null","-")
            return
        }
        assertTrue(window.hasAudioRendition())
        if (mode.dash) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(fetch("live.mpd").inputStream())
            val templates = doc.getElementsByTagName("SegmentTemplate")
            assertEquals(2, templates.length)
            repeat(templates.length) { index ->
                val template = templates.item(index) as Element
                val init = template.getAttribute("initialization")
                append(init, init)
                val segments = template.getElementsByTagName("S")
                assertTrue(segments.length >= 3)
                val first = template.getAttribute("startNumber").toIntOrNull() ?: 1
                repeat(segments.length) { i ->
                    val time = (segments.item(i) as Element).getAttribute("t")
                    val name = template.getAttribute("media").replace("\$Time\$", time)
                        .replace("\$Number\$", (first+i).toString())
                    append(init, name)
                }
            }
        } else {
            assertTrue(fetch("live.m3u8").decodeToString().contains("audio.m3u8"))
            for (track in listOf("video","audio")) {
                append("$track.mp4", "$track.mp4")
                playlist("$track.m3u8").forEach { append("$track.mp4", it) }
            }
        }
        ffmpeg("-i","video.mp4","-map","0:v:0","-f","null","-")
        ffmpeg("-i","audio.mp4","-map","0:a:0","-f","null","-")
        File(folder.root, "sample.mp4").writeBytes(requireNotNull(window.captureClip()))
        ffmpeg("-i","sample.mp4","-map","0:v:0","-f","null","-")
    }
}
