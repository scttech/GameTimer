package com.scttech.android.kotlin.gametimer.domain.device.kasa

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A fake KLAP plug on a local port. It is written from the protocol, but uses the golden-vector-tested
 * [KlapCrypto] and [KlapSession], so it is only as right as those. It exists to test the HTTP and handshake flow.
 */
class FakeKlapPlug(private val accepts: KasaCredentials, var relayOn: Boolean = true) : Closeable {
    private val server = ServerSocket(0)
    val port: Int = server.localPort
    val handshakes = AtomicInteger()
    val requests = AtomicInteger()

    /** The next command is answered 403, as a device that dropped our session would. */
    @Volatile
    var rejectNextCommand = false

    /** Answer handshake 1 with the wrong size, as a device that is not a Kasa plug would. */
    @Volatile
    var garbledHandshake = false

    /** The cookie header each command arrived with. */
    val cookies = mutableListOf<String?>()

    private val remoteSeed = ByteArray(16) { (it + 100).toByte() }
    private var session: KlapSession? = null
    private var localSeed: ByteArray = ByteArray(0)
    private val auth = KlapCrypto.authHash(accepts)

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { serve(socket) }
            }
        }
    }

    private fun serve(socket: Socket): Unit = socket.use {
        val input = it.getInputStream().buffered()
        while (true) {
            val requestLine = readLine(input) ?: return
            val (path, query) = requestLine.split(' ')[1].let { target ->
                target.substringBefore('?') to target.substringAfter('?', "")
            }
            var length = 0
            var cookie: String? = null
            while (true) {
                val line = readLine(input) ?: return
                if (line.isEmpty()) break
                val name = line.substringBefore(':').lowercase()
                val value = line.substringAfter(':').trim()
                if (name == "content-length") length = value.toInt()
                if (name == "cookie") cookie = value
            }
            val body = input.readNBytes(length)
            val (status, reply, headers) = handle(path, query, body, cookie)
            val head = buildString {
                append("HTTP/1.1 $status OK\r\nContent-Length: ${reply.size}\r\n")
                headers.forEach { header -> append("$header\r\n") }
                append("\r\n")
            }
            it.getOutputStream().apply {
                write(head.toByteArray())
                write(reply)
                flush()
            }
        }
    }

    private data class Reply(val status: Int, val body: ByteArray, val headers: List<String> = emptyList())

    @Synchronized
    private fun handle(path: String, query: String, body: ByteArray, cookie: String?): Reply = when (path) {
        "/app/handshake1" -> {
            handshakes.incrementAndGet()
            localSeed = body
            if (garbledHandshake) {
                Reply(200, ByteArray(5))
            } else {
                Reply(
                    200,
                    remoteSeed + KlapCrypto.handshake1Hash(localSeed, auth),
                    listOf("Set-Cookie: TP_SESSIONID=ABC123;TIMEOUT=86400"),
                )
            }
        }
        "/app/handshake2" -> {
            if (cookie == "TP_SESSIONID=ABC123" && body.contentEquals(KlapCrypto.handshake2Hash(remoteSeed, auth))) {
                session = KlapSession(localSeed, remoteSeed, auth)
                Reply(200, ByteArray(0))
            } else {
                Reply(403, ByteArray(0))
            }
        }
        "/app/request" -> command(query, body, cookie)
        else -> Reply(404, ByteArray(0))
    }

    private fun command(query: String, body: ByteArray, cookie: String?): Reply {
        val active = session
        requests.incrementAndGet()
        cookies += cookie
        if (active == null || cookie != "TP_SESSIONID=ABC123" || rejectNextCommand) {
            rejectNextCommand = false
            session = null
            return Reply(403, ByteArray(0))
        }
        val sequence = query.removePrefix("seq=").toInt()
        val request = String(active.decrypt(body, sequence))
        val reply = when {
            "get_sysinfo" in request ->
                """{"system":{"get_sysinfo":{"model":"EP10(US)","relay_state":${if (relayOn) 1 else 0},"err_code":0}}}"""
            "set_relay_state" in request -> {
                relayOn = """"state":1""" in request
                """{"system":{"set_relay_state":{"err_code":0}}}"""
            }
            else -> """{"err_code":-1}"""
        }
        return Reply(200, active.encryptFor(reply.toByteArray(), sequence))
    }

    override fun close() = server.close()

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1)
            if (b == '\n'.code) return out.toString(Charsets.ISO_8859_1).trimEnd('\r')
            out.write(b)
        }
    }
}

/** A fake legacy (port 9999) plug. */
class FakeLegacyPlug(var relayOn: Boolean = true) : Closeable {
    private val server = ServerSocket(0)
    val port: Int = server.localPort

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    socket.use {
                        val input = it.getInputStream()
                        val length = ByteBuffer.wrap(input.readNBytes(4)).int
                        val request = LegacyTransport.decrypt(input.readNBytes(length))
                        val reply = when {
                            "get_sysinfo" in request -> """{"system":{"get_sysinfo":{"relay_state":${if (relayOn) 1 else 0}}}}"""
                            else -> {
                                relayOn = """"state":1""" in request
                                """{"system":{"set_relay_state":{"err_code":0}}}"""
                            }
                        }
                        it.getOutputStream().write(LegacyTransport.encrypt(reply))
                    }
                }
            }
        }
    }

    override fun close() = server.close()
}
