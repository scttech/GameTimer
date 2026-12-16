package com.scttech.android.kotlin.gametimer.domain.device.webos

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

/** A fake network: answers searches on a local UDP port with the replies it is given. */
private class FakeSsdpResponder(private val replies: List<String>) : AutoCloseable {
    private val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
    val port: Int = socket.localPort
    val searches = mutableListOf<String>()

    init {
        thread(isDaemon = true) {
            val buffer = ByteArray(2048)
            while (!socket.isClosed) {
                val packet = DatagramPacket(buffer, buffer.size)
                runCatching { socket.receive(packet) }.getOrNull() ?: break
                synchronized(searches) { searches += String(packet.data, 0, packet.length) }
                for (reply in replies) {
                    val bytes = reply.toByteArray()
                    socket.send(DatagramPacket(bytes, bytes.size, packet.address, packet.port))
                }
            }
        }
    }

    override fun close() = socket.close()
}

private fun reply(st: String = SsdpTvDiscovery.SERVICE, location: String = "http://192.168.4.77:1234/desc.xml", server: String? = "WebOS/4.1.0 UPnP/1.0") =
    buildString {
        append("HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\n")
        append("ST: $st\r\nUSN: uuid:abc::$st\r\nLOCATION: $location\r\n")
        if (server != null) append("SERVER: $server\r\n")
        append("\r\n")
    }

class SsdpTvDiscoveryTest {
    private val responders = mutableListOf<FakeSsdpResponder>()

    @After
    fun tearDown() = responders.forEach { it.close() }

    private fun discover(vararg replies: String): List<DiscoveredTv> {
        val responder = FakeSsdpResponder(replies.toList()).also { responders += it }
        return runBlocking {
            SsdpTvDiscovery(InetAddress.getByName("127.0.0.1"), responder.port).discover(1.seconds)
        }
    }

    @Test
    fun `finds a TV and reads its address from the location`() {
        assertEquals(listOf(DiscoveredTv("192.168.4.77", "WebOS/4.1.0 UPnP/1.0", "abc")), discover(reply()))
    }

    @Test
    fun `the same TV answering twice is listed once, and two TVs are both listed`() {
        val found = discover(reply(), reply(), reply(location = "http://192.168.4.88:1/d.xml", server = null))
        assertEquals(listOf("192.168.4.77", "192.168.4.88"), found.map { it.host })
        assertNull(found[1].server)
    }

    @Test
    fun `other devices that answer are ignored`() {
        assertTrue(discover(reply(st = "upnp:rootdevice"), "NOTIFY * HTTP/1.1\r\n\r\n", "garbage").isEmpty())
    }

    @Test
    fun `nothing answering is an empty list, not an error`() {
        assertTrue(discover().isEmpty())
    }

    @Test
    fun `the search names the LG service`() {
        val responder = FakeSsdpResponder(emptyList()).also { responders += it }
        runBlocking { SsdpTvDiscovery(InetAddress.getByName("127.0.0.1"), responder.port).discover(1.seconds) }
        val search = synchronized(responder.searches) { responder.searches.toList() }
        assertTrue(search.size >= 2) // sent twice, in case one is lost
        assertTrue(search.first().startsWith("M-SEARCH * HTTP/1.1\r\n"))
        assertTrue(search.first().contains("ST: urn:lge-com:service:webos-second-screen:1\r\n"))
        assertTrue(search.first().contains("MAN: \"ssdp:discover\""))
    }

    @Test
    fun `parse falls back to the sender when there is no usable location`() {
        assertEquals("10.0.0.5", SsdpTvDiscovery.parse(reply(location = "not a url"), "10.0.0.5")?.host)
        assertNotNull(SsdpTvDiscovery.parse(reply(), null))
        assertNull(SsdpTvDiscovery.parse("HTTP/1.1 404 Not Found\r\n\r\n", "10.0.0.5"))
    }
}
