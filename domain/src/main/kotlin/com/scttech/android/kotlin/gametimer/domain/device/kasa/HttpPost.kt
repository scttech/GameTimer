package com.scttech.android.kotlin.gametimer.domain.device.kasa

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

class HttpResult(val status: Int, val body: ByteArray, val setCookies: List<String>)

/** The one HTTP call KLAP needs. A port so the protocol can be tested without a network. */
interface HttpPost {
    /** Throws [DeviceException] with [DeviceFailure.Unreachable] if the device cannot be reached. */
    suspend fun post(path: String, query: String?, body: ByteArray, cookie: String?): HttpResult

    /** Drops any kept-alive connection. */
    fun close()
}

/**
 * A minimal HTTP/1.1 client over a plain socket, kept alive between calls.
 *
 * It is a raw socket on purpose. Android refuses cleartext HTTP from its HTTP stacks unless the host is listed in
 * the network security config, but the plug's address is a setting and a global allowance is not acceptable. The
 * body is encrypted by KLAP, and the socket only ever connects to the host the parent configured.
 */
class RawHttpClient(
    private val host: String,
    private val port: Int = 80,
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 5_000,
) : HttpPost {
    private var socket: Socket? = null
    private var input: BufferedInputStream? = null

    override suspend fun post(path: String, query: String?, body: ByteArray, cookie: String?): HttpResult =
        withContext(Dispatchers.IO) {
            synchronized(this@RawHttpClient) {
                val reused = socket != null
                try {
                    exchange(path, query, body, cookie)
                } catch (e: IOException) {
                    closeQuietly()
                    // A kept-alive connection the device already closed fails at once: try a fresh one.
                    if (!reused) throw unreachable(e)
                    try {
                        exchange(path, query, body, cookie)
                    } catch (second: IOException) {
                        closeQuietly()
                        throw unreachable(second)
                    }
                }
            }
        }

    override fun close() = synchronized(this) { closeQuietly() }

    private fun unreachable(cause: IOException) =
        DeviceException(Device.Plug, DeviceFailure.Unreachable, "Cannot reach $host:$port", cause)

    private fun connection(): Pair<Socket, BufferedInputStream> {
        val existing = socket
        val existingInput = input
        if (existing != null && existingInput != null) return existing to existingInput
        val created = Socket()
        try {
            created.tcpNoDelay = true
            created.connect(InetSocketAddress(host, port), connectTimeoutMs)
            created.soTimeout = readTimeoutMs
        } catch (e: IOException) {
            created.close()
            throw e
        }
        val stream = BufferedInputStream(created.getInputStream())
        socket = created
        input = stream
        return created to stream
    }

    private fun exchange(path: String, query: String?, body: ByteArray, cookie: String?): HttpResult {
        val (sock, stream) = connection()
        val target = if (query == null) path else "$path?$query"
        val head = buildString {
            append("POST $target HTTP/1.1\r\n")
            append("Host: $host\r\n")
            append("Accept: */*\r\n")
            append("Content-Type: application/octet-stream\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: keep-alive\r\n")
            if (cookie != null) append("Cookie: $cookie\r\n")
            append("\r\n")
        }
        sock.getOutputStream().apply {
            write(head.toByteArray(Charsets.ISO_8859_1))
            write(body)
            flush()
        }
        return readResponse(stream)
    }

    private fun readResponse(stream: InputStream): HttpResult {
        val statusLine = readLine(stream) ?: throw IOException("Connection closed before a response")
        val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Bad status line")
        var contentLength: Int? = null
        var chunked = false
        var closeAfter = false
        val cookies = mutableListOf<String>()
        while (true) {
            val line = readLine(stream) ?: throw IOException("Connection closed in headers")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon < 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            when (name) {
                "content-length" -> contentLength = value.toIntOrNull()
                "transfer-encoding" -> chunked = value.lowercase().contains("chunked")
                "connection" -> closeAfter = value.lowercase().contains("close")
                "set-cookie" -> cookies += value
            }
        }
        val body = when {
            chunked -> readChunked(stream)
            contentLength != null -> stream.readNBytes(contentLength)
            else -> {
                closeAfter = true
                stream.readAllBytes()
            }
        }
        if (contentLength != null && body.size != contentLength) throw IOException("Truncated response")
        if (closeAfter) closeQuietly()
        return HttpResult(status, body, cookies)
    }

    private fun readChunked(stream: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val size = readLine(stream)?.substringBefore(';')?.trim()?.toIntOrNull(16)
                ?: throw IOException("Bad chunk size")
            if (size == 0) {
                var trailer = readLine(stream)
                while (!trailer.isNullOrEmpty()) trailer = readLine(stream)
                return out.toByteArray()
            }
            out.write(stream.readNBytes(size))
            readLine(stream) // the CRLF after the chunk
        }
    }

    private fun readLine(stream: InputStream): String? {
        val line = StringBuilder()
        while (true) {
            val next = stream.read()
            if (next < 0) return if (line.isEmpty()) null else line.toString()
            if (next == '\n'.code) return line.toString().trimEnd('\r')
            line.append(next.toChar())
        }
    }

    private fun closeQuietly() {
        runCatching { socket?.close() }
        socket = null
        input = null
    }
}
