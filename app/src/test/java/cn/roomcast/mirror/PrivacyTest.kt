package cn.roomcast.mirror

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

class PrivacyTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test fun previousSessionUrlCannotReadNewSession() {
        val original = LocalMedia(loopback, loopback) { null }.use { URI(it.url) }
        val calls = AtomicInteger()
        LocalMedia(loopback, loopback) {
            calls.incrementAndGet()
            LocalMedia.Body("new".toByteArray(), LocalMedia.HLS)
        }.use { server ->
            val current = URI(server.url)
            assertNotEquals(original.path, current.path)
            val conn = current.resolve(original.path).toURL().openConnection(Proxy.NO_PROXY) as HttpURLConnection
            try {
                conn.connectTimeout = 2000
                conn.readTimeout = 2000
                assertEquals(404, conn.responseCode)
                assertEquals(0, calls.get())
            } finally { conn.disconnect() }
        }
    }

    @Test fun onlyConfirmedReaderCanFetchMedia() {
        val calls = AtomicInteger()
        val differentReader = InetAddress.getByName("192.168.10.2")
        LocalMedia(loopback, differentReader) {
            calls.incrementAndGet()
            LocalMedia.Body(byteArrayOf(1), "video/mp4")
        }.use { server ->
            val target = URI(server.url)
            Socket(loopback, target.port).use { client ->
                client.soTimeout = 2000
                try {
                    client.getOutputStream().write("GET ${target.path} HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                    assertEquals(-1, client.getInputStream().read())
                } catch (_: java.net.SocketException) {
                    // A reset is also a valid close before any response data.
                }
            }
            assertEquals(0, calls.get())
            assertNull(server.confirmedReader())
        }
    }

    @Test fun hotelEndpointsRemainLocal() {
        for (ip in listOf("10.0.0.2", "172.20.1.1", "192.168.1.5", "100.64.1.2", "169.254.1.7"))
            assertTrue(ip, isLocalEndpoint(InetAddress.getByName(ip)))
        for (ip in listOf("127.0.0.1", "0.0.0.0", "224.0.0.1", "192.0.2.1", "100.128.0.1", "::1"))
            assertFalse(ip, isLocalEndpoint(InetAddress.getByName(ip)))
    }
}
