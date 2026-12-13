package cn.roomcast.mirror

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.nio.ByteBuffer

class RoomCastTest {
    @Test fun restorePreferences() {
        assertEquals(PlaybackMode.HLS, PlaybackMode.restore(null, false, false))
        assertEquals(PlaybackMode.QUICK_TS, PlaybackMode.restore(null, true, true))
        for (mode in PlaybackMode.entries) assertEquals(mode, PlaybackMode.restore(mode.name, false, false))
    }

    @Test fun bitrateFollowsLinkPressure() {
        val c = BitrateControl(3_000_000)
        assertEquals(3_000_000, c.sample(20000, 3_000_000, 0.05, "BUFFERING"))
        assertEquals(3_000_000, c.sample(21000, 3_000_000, 0.8, "PLAYING"))
        assertEquals(2_250_000, c.sample(22000, 3_000_000, 0.8, "PLAYING"))
        assertEquals(2_250_000, c.sample(23000, 2_250_000, 0.9, "BUFFERING"))
        assertEquals(2_500_000, c.sample(43000, 2_250_000, 0.1, "PLAYING"))
    }

    @Test fun onlySeekWhenRecentAndSupported() {
        val position = LivePosition()
        val state = JSONObject("""{"liveSeekableRange":{"start":3,"end":20},"currentTime":12,"playerState":"PLAYING"}""")
        position.update(state, 1)
        assertEquals(8.0, position.reportedLag(2))
        assertNull(position.seekTarget(2, 1.5))
        position.update(state.put("supportedMediaCommands", 2), 3)
        assertEquals(18.5, position.seekTarget(4, 1.5))
        assertNull(position.seekTarget(7000, 1.5))
        assertNull(position.reportedLag(13000))
        position.update(state.put("currentTime", 22), 14000)
        assertNull(position.reportedLag(14000))
    }

    @Test fun castUnicodeRoundTrip() {
        val msg = CastMessage("sender-0", "receiver-0", "test", "投屏".repeat(50))
        assertEquals(msg, CastMessage.decode(msg.encode()))
        assertThrows(IllegalArgumentException::class.java) { CastMessage.decode(msg.encode().dropLast(1).toByteArray()) }
    }

    @Test fun avcLengthCanResembleStartCode() {
        val nal = ByteArray(300) { 0x65 }
        val bytes = ByteBuffer.allocate(304).putInt(nal.size).put(nal).array()
        assertArrayEquals(nal, AvcUnits.unpack(bytes).single())
        assertArrayEquals(nal, AvcUnits.unpack(byteArrayOf(0,0,0,1) + nal).single())
        assertTrue(AvcUnits.parameters(byteArrayOf(1,2,3,4,5,1,1)).isEmpty())
    }

    @Test fun manualAddressRequiresLocalIPv4() {
        assertEquals(8009, manualDevice("192.168.10.2").port)
        assertEquals(9000, manualDevice("100.64.1.1:9000").port)
        for (address in listOf("127.0.0.1", "8.8.8.8", "192.168.0.1:65536", "host", "10.0.0.256")) {
            assertThrows(IllegalArgumentException::class.java) { manualDevice(address) }
        }
    }

    @Test fun rangeLimits() {
        assertEquals(1..9, LocalMedia.parseRange("bytes=1-99", 10))
        assertEquals(5..9, LocalMedia.parseRange("bytes=-5", 10))
        assertNull(LocalMedia.parseRange("bytes=10-", 10))
        assertNull(LocalMedia.parseRange("bytes=2-1", 10))
    }

    @Test fun loopbackSessionAndByteRanges() {
        val loopback = InetAddress.getByName("127.0.0.1")
        LocalMedia(loopback, loopback) { LocalMedia.Body("012345".toByteArray(), LocalMedia.HLS) }.use { server ->
            fun request(url: String, expected: Int, range: String? = null) {
                val c = URI(url).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try {
                    c.connectTimeout = 3000
                    c.readTimeout = 3000
                    if (range != null) c.setRequestProperty("Range", range)
                    assertEquals(expected, c.responseCode)
                    if (expected == 206) assertEquals("123", c.inputStream.bufferedReader().use { it.readText() })
                } finally { c.disconnect() }
            }
            request(server.url.replace(Regex("/[^/]+/live"), "/unknown/live"), 404)
            request(server.url, 416, "bytes=10-")
            request(server.url, 206, "bytes=1-3")
        }
    }
}
