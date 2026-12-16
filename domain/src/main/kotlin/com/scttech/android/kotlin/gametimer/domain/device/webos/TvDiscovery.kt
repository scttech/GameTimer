package com.scttech.android.kotlin.gametimer.domain.device.webos

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import kotlin.time.Duration

/** An LG webOS TV that answered the search. */
data class DiscoveredTv(
    val host: String,
    /** The `SERVER` header the TV sent (for example `WebOS/4.1.0 UPnP/1.0`), if any. */
    val server: String?,
    /** The TV's UPnP identifier from the `USN` header, which stays the same when its address changes. */
    val id: String? = null,
)

fun interface TvDiscovery {
    /** Looks for webOS TVs on the local network for up to [timeout]. Never throws for "found nothing". */
    suspend fun discover(timeout: Duration): List<DiscoveredTv>
}

/**
 * Finds LG webOS TVs with an SSDP search for `urn:lge-com:service:webos-second-screen:1`, the service a webOS TV
 * advertises while it is on (community documentation: Gladys, openHAB, Home Assistant's SSDP discovery). A TV in
 * standby generally does not answer. The search is sent twice because UDP can be lost.
 */
class SsdpTvDiscovery(
    private val searchAddress: InetAddress = InetAddress.getByName("239.255.255.250"),
    private val searchPort: Int = 1900,
) : TvDiscovery {
    override suspend fun discover(timeout: Duration): List<DiscoveredTv> = withContext(Dispatchers.IO) {
        val found = LinkedHashMap<String, DiscoveredTv>()
        try {
            DatagramSocket().use { socket ->
                socket.soTimeout = POLL_MS
                val request = searchMessage().toByteArray()
                val deadline = System.nanoTime() + timeout.inWholeNanoseconds
                var nextSend = 0L
                var sent = 0
                val buffer = ByteArray(4096)
                while (System.nanoTime() < deadline) {
                    currentCoroutineContext().ensureActive()
                    if (sent < SENDS && System.nanoTime() >= nextSend) {
                        socket.send(DatagramPacket(request, request.size, searchAddress, searchPort))
                        sent++
                        nextSend = System.nanoTime() + RESEND_MS * 1_000_000L
                    }
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: SocketTimeoutException) {
                        continue
                    }
                    parse(String(packet.data, 0, packet.length, Charsets.UTF_8), packet.address.hostAddress)
                        ?.let { found.putIfAbsent(it.host, it) }
                }
            }
        } catch (e: IOException) {
            // No network, or sending is not allowed: report what we have (nothing) and let the caller explain.
        }
        found.values.toList()
    }

    internal companion object {
        const val SERVICE = "urn:lge-com:service:webos-second-screen:1"
        private const val POLL_MS = 250
        private const val SENDS = 2
        private const val RESEND_MS = 500L

        fun searchMessage(): String =
            "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $SERVICE\r\n\r\n"

        /** Returns the TV a reply describes, or null if it is not a webOS TV's answer. */
        fun parse(reply: String, sender: String?): DiscoveredTv? {
            val lines = reply.split("\r\n")
            if (!lines.first().startsWith("HTTP/1.1 200")) return null
            val headers = lines.drop(1).mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon > 0) line.substring(0, colon).trim().uppercase() to line.substring(colon + 1).trim() else null
            }.toMap()
            if (headers["ST"] != SERVICE && headers["USN"]?.contains(SERVICE) != true) return null
            val host = headers["LOCATION"]?.let { runCatching { URI(it).host }.getOrNull() } ?: sender ?: return null
            val id = headers["USN"]?.substringBefore("::")?.removePrefix("uuid:")?.takeIf { it.isNotBlank() }
            return DiscoveredTv(host, headers["SERVER"], id)
        }
    }
}
