package com.scttech.android.kotlin.gametimer.domain.device.webos

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * A fake webOS TV: a real WebSocket server on a local port that speaks the SSAP conversation as written in the
 * `aiowebostv` source (hello, register with an approval prompt, requests answered by id). Plain `ws` only.
 */
class FakeWebOsTv(
    private val knownKey: String = "KEY-123",
    /** When true the viewer presses OK on the prompt at once; when false the prompt is never answered. */
    @Volatile var approvePrompt: Boolean = true,
    @Volatile var foregroundAppId: String = "com.webos.app.hdmi2",
    @Volatile var muted: Boolean = false,
) : Closeable {
    private val server = ServerSocket(0)
    val port: Int = server.localPort

    /** Every `ssap://` request received, as uri to payload. */
    val requests = CopyOnWriteArrayList<Pair<String, Map<String, Any?>>>()
    val connections = AtomicInteger()
    val registrations = CopyOnWriteArrayList<Map<String, Any?>>()

    /** Alerts currently on screen. */
    val openAlerts = CopyOnWriteArrayList<Any?>()
    private val alertCounter = AtomicInteger()

    /** A TV that answers createAlert with a refusal. */
    @Volatile var rejectAlerts = false

    /** The next request is answered with this error instead. */
    @Volatile var failNextWith: Map<String, Any?>? = null

    /** The next request's connection is cut without an answer, as a TV that went to standby would do. */
    @Volatile var dropNextRequest = false

    private val clients = CopyOnWriteArrayList<Socket>()

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                clients += socket
                connections.incrementAndGet()
                thread(isDaemon = true) { runCatching { serve(socket) } }
            }
        }
    }

    fun disconnectAll() = clients.forEach { runCatching { it.close() } }

    private fun serve(socket: Socket): Unit = socket.use {
        val input = it.getInputStream().buffered()
        val output = it.getOutputStream()
        // The HTTP upgrade.
        var key: String? = null
        while (true) {
            val line = readLine(input) ?: return
            if (line.isEmpty()) break
            if (line.startsWith("Sec-WebSocket-Key:", ignoreCase = true)) key = line.substringAfter(':').trim()
        }
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray()),
        )
        output.write(
            ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n\r\n").toByteArray(),
        )
        output.flush()

        while (true) {
            val text = readFrame(input, output) ?: return
            val message = Json.parseObject(text)
            when (message["type"]) {
                "hello" -> send(output, mapOf("type" to "hello", "id" to "hello", "payload" to mapOf("os" to "webOS")))
                "register" -> register(message, output)
                "request" -> if (!request(message, output)) return
            }
        }
    }

    private fun register(message: Map<String, Any?>, output: OutputStream) {
        @Suppress("UNCHECKED_CAST")
        val payload = message["payload"] as Map<String, Any?>
        registrations += payload
        if (payload["client-key"] == knownKey) {
            send(output, mapOf("type" to "registered", "id" to "register_0", "payload" to mapOf("client-key" to knownKey)))
            return
        }
        send(output, mapOf("type" to "response", "id" to "register_0", "payload" to mapOf("pairingType" to "PROMPT", "returnValue" to true)))
        if (approvePrompt) {
            send(output, mapOf("type" to "registered", "id" to "register_0", "payload" to mapOf("client-key" to knownKey)))
        }
    }

    /** Returns false if the connection should be dropped. */
    private fun request(message: Map<String, Any?>, output: OutputStream): Boolean {
        val id = message["id"]
        val uri = (message["uri"] as String).removePrefix("ssap://")
        @Suppress("UNCHECKED_CAST")
        val payload = message["payload"] as Map<String, Any?>
        requests += uri to payload
        if (dropNextRequest) {
            dropNextRequest = false
            return false
        }
        failNextWith?.let {
            failNextWith = null
            send(output, mapOf("type" to "error", "id" to id, "error" to it["error"], "payload" to emptyMap<String, Any?>()))
            return true
        }
        val body: Map<String, Any?> = when (uri) {
            "audio/setMute" -> {
                muted = payload["mute"] as Boolean
                mapOf("returnValue" to true)
            }
            "tv/switchInput" -> if (payload["inputId"].toString().matches(Regex("HDMI_[1-4]"))) {
                mapOf("returnValue" to true)
            } else {
                mapOf("returnValue" to false, "errorText" to "bad input")
            }
            "system.notifications/createToast" -> mapOf("returnValue" to true, "toastId" to "t1")
            "system.notifications/createAlert" ->
                if (rejectAlerts) mapOf("returnValue" to false, "errorText" to "no alerts") else {
                    val id = "alert-${alertCounter.incrementAndGet()}"
                    openAlerts += id
                    mapOf("returnValue" to true, "alertId" to id)
                }
            "system.notifications/closeAlert" ->
                if (openAlerts.remove(payload["alertId"])) mapOf("returnValue" to true)
                else mapOf("returnValue" to false, "errorText" to "no such alert")
            "com.webos.applicationManager/getForegroundAppInfo" ->
                mapOf("returnValue" to true, "appId" to foregroundAppId)
            else -> mapOf("returnValue" to false, "errorText" to "unknown")
        }
        send(output, mapOf("type" to "response", "id" to id, "payload" to body))
        return true
    }

    override fun close() {
        server.close()
        disconnectAll()
    }

    // ---- WebSocket framing (RFC 6455), just enough for text frames ----

    private fun send(output: OutputStream, message: Map<String, Any?>) {
        val data = Json.write(message).toByteArray()
        val frame = ByteArrayOutputStream()
        frame.write(0x81)
        when {
            data.size < 126 -> frame.write(data.size)
            data.size < 65536 -> {
                frame.write(126)
                frame.write(data.size shr 8)
                frame.write(data.size and 0xff)
            }
            else -> error("too big")
        }
        frame.write(data)
        synchronized(output) {
            output.write(frame.toByteArray())
            output.flush()
        }
    }

    private fun readFrame(input: InputStream, output: OutputStream): String? {
        while (true) {
            val first = input.read()
            if (first < 0) return null
            val opcode = first and 0x0f
            val second = input.read()
            var length = (second and 0x7f).toLong()
            if (length == 126L) length = ((input.read() shl 8) or input.read()).toLong()
            if (length == 127L) length = (0 until 8).fold(0L) { acc, _ -> (acc shl 8) or input.read().toLong() }
            val mask = if (second and 0x80 != 0) input.readNBytes(4) else ByteArray(4)
            val data = input.readNBytes(length.toInt())
            for (i in data.indices) data[i] = (data[i].toInt() xor mask[i % 4].toInt()).toByte()
            when (opcode) {
                0x1 -> return String(data)
                0x8 -> return null
                0x9 -> synchronized(output) { // ping
                    output.write(byteArrayOf(0x8A.toByte(), data.size.toByte()) + data)
                    output.flush()
                }
            }
        }
    }

    private fun readLine(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) return null
            if (b == '\n'.code) return out.toString(Charsets.ISO_8859_1).trimEnd('\r')
            out.write(b)
        }
    }
}
