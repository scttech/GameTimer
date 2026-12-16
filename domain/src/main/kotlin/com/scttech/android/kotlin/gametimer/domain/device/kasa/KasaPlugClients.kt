package com.scttech.android.kotlin.gametimer.domain.device.kasa

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.PlugClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer

/** Sends one JSON command to a Kasa device and returns its JSON reply. */
fun interface KasaTransport {
    suspend fun send(request: String): String

    /** Releases any connection. */
    fun close() {}
}

/**
 * The Kasa smart plug over whichever [KasaTransport] it speaks. The commands are from python-kasa's `IotPlug`:
 * `system.set_relay_state` to switch and `system.get_sysinfo` (field `relay_state`) to read.
 */
class KasaPlugClient(private val transport: KasaTransport) : PlugClient {
    override suspend fun turnOn() = setRelay(1)

    override suspend fun turnOff() = setRelay(0)

    override suspend fun isOn(): Boolean {
        val reply = transport.send(GET_SYSINFO)
        checkErrorCode(reply, required = false)
        val state = intField(reply, "relay_state")
            ?: throw DeviceException(Device.Plug, DeviceFailure.BadResponse, "The plug's reply has no relay state")
        return state != 0
    }

    private suspend fun setRelay(state: Int) {
        val reply = transport.send("""{"system":{"set_relay_state":{"state":$state}}}""")
        checkErrorCode(reply, required = true)
    }

    /** A reply carries `err_code`: 0 is success. */
    private fun checkErrorCode(reply: String, required: Boolean) {
        val code = intField(reply, "err_code")
        if (code == null && required) {
            throw DeviceException(Device.Plug, DeviceFailure.BadResponse, "The plug's reply has no error code")
        }
        if (code != null && code != 0) {
            throw DeviceException(Device.Plug, DeviceFailure.Rejected, "The plug reported error $code")
        }
    }

    /** The replies are small flat JSON objects, so a field lookup avoids a JSON library dependency. */
    private fun intField(json: String, name: String): Int? =
        Regex("\"$name\"\\s*:\\s*(-?\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()

    private companion object {
        const val GET_SYSINFO = """{"system":{"get_sysinfo":{}}}"""
    }
}

/**
 * The older Kasa protocol: obfuscated JSON over TCP port 9999 (python-kasa's `XorTransport`). A 4 byte big-endian
 * length, then each byte XORed with the previous cipher byte, starting from 171. One connection per command.
 */
class LegacyTransport(
    private val host: String,
    private val port: Int = DEFAULT_PORT,
    private val connectTimeoutMs: Int = 3_000,
    private val readTimeoutMs: Int = 5_000,
) : KasaTransport {
    override suspend fun send(request: String): String = withContext(Dispatchers.IO) {
        try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                socket.soTimeout = readTimeoutMs
                socket.getOutputStream().apply {
                    write(encrypt(request))
                    flush()
                }
                val input = socket.getInputStream()
                val length = ByteBuffer.wrap(input.readNBytes(LENGTH_BYTES)).int
                if (length < 0 || length > MAX_REPLY_BYTES) {
                    throw DeviceException(Device.Plug, DeviceFailure.BadResponse, "Unexpected reply length $length")
                }
                decrypt(input.readNBytes(length))
            }
        } catch (e: IOException) {
            throw DeviceException(Device.Plug, DeviceFailure.Unreachable, "Cannot reach $host:$port", e)
        }
    }

    companion object {
        const val DEFAULT_PORT = 9999
        private const val INITIALIZATION_VECTOR = 171
        private const val LENGTH_BYTES = 4
        private const val MAX_REPLY_BYTES = 64 * 1024

        internal fun encrypt(request: String): ByteArray {
            val plain = request.toByteArray()
            var key = INITIALIZATION_VECTOR
            val out = ByteArray(LENGTH_BYTES + plain.size)
            ByteBuffer.wrap(out).putInt(plain.size)
            plain.forEachIndexed { index, byte ->
                key = key xor (byte.toInt() and 0xFF)
                out[LENGTH_BYTES + index] = key.toByte()
            }
            return out
        }

        internal fun decrypt(cipherText: ByteArray): String {
            var key = INITIALIZATION_VECTOR
            val out = ByteArray(cipherText.size)
            cipherText.forEachIndexed { index, byte ->
                val cipherByte = byte.toInt() and 0xFF
                out[index] = (key xor cipherByte).toByte()
                key = cipherByte
            }
            return String(out, Charsets.UTF_8)
        }
    }
}
