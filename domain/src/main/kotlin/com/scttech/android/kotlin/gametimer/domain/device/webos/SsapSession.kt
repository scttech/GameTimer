package com.scttech.android.kotlin.gametimer.domain.device.webos

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import java.io.Closeable
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The webOS "SSAP" conversation over an open socket: `hello`, `register`, then `request`s. Requests are used one at
 * a time (the caller holds a lock), so a reply is simply the next message carrying the request's id.
 * I/O trouble is an [IOException] (the caller reconnects); anything the TV said is a [DeviceException].
 */
internal class SsapSession(
    private val socket: SsapSocket,
    private val timeout: Duration = 5.seconds,
) : Closeable {
    private var nextId = 1

    val certSha256: String? get() = socket.certSha256

    /**
     * Says hello and registers. With a valid [clientKey] the TV approves at once. Without one (or with a stale one)
     * the TV shows an approval prompt on screen: that only happens when [allowPrompt] is true, then [onPrompt] is
     * called and we wait up to [promptTimeout] for the viewer. Returns the client key to store.
     */
    suspend fun register(
        clientKey: String?,
        allowPrompt: Boolean,
        onPrompt: () -> Unit = {},
        promptTimeout: Duration = 60.seconds,
    ): String {
        hello()
        send(mapOf("type" to "register", "id" to REGISTER_ID, "payload" to RegistrationManifest.payload(clientKey)))
        var wait = timeout
        while (true) {
            val message = receiveWhere(wait) { it["id"] == REGISTER_ID }
            when (message["type"]) {
                "registered" -> {
                    val key = (message["payload"] as? Map<*, *>)?.get("client-key") as? String
                    return key ?: throw DeviceException(Device.Tv, DeviceFailure.BadResponse, "The TV sent no client key")
                }
                "response" -> {
                    val pairingType = (message["payload"] as? Map<*, *>)?.get("pairingType")
                    if (pairingType != "PROMPT") continue
                    if (!allowPrompt) {
                        throw DeviceException(Device.Tv, DeviceFailure.NotPaired, "The TV does not know this app: pair it first")
                    }
                    onPrompt()
                    wait = promptTimeout
                }
                "error" -> throw DeviceException(
                    Device.Tv,
                    DeviceFailure.NotPaired,
                    "The TV refused the pairing: ${message["error"]}",
                )
                else -> throw DeviceException(Device.Tv, DeviceFailure.BadResponse, "Unexpected reply to register: ${message["type"]}")
            }
        }
    }

    /** Says hello and returns what the TV reports about itself (its webOS release and so on). Needs no approval. */
    suspend fun hello(): Map<String, Any?> {
        send(mapOf("id" to "hello", "type" to "hello"))
        val reply = receiveWhere(timeout) { it["type"] == "hello" }
        @Suppress("UNCHECKED_CAST")
        return reply["payload"] as? Map<String, Any?> ?: emptyMap()
    }

    /** Sends `ssap://[uri]` and returns the reply's payload. */
    suspend fun request(uri: String, payload: Map<String, Any?> = emptyMap()): Map<String, Any?> {
        val id = (nextId++).toString()
        send(mapOf("id" to id, "type" to "request", "uri" to "ssap://$uri", "payload" to payload))
        val reply = receiveWhere(timeout) { it["id"] == id }
        if (reply["type"] == "error") {
            val error = reply["error"]?.toString().orEmpty()
            // 401 is "insufficient permissions", which is what a TV says to a key it no longer knows.
            val reason = if (error.startsWith("401")) DeviceFailure.NotPaired else DeviceFailure.Rejected
            throw DeviceException(Device.Tv, reason, "The TV refused $uri: $error")
        }
        @Suppress("UNCHECKED_CAST")
        val body = reply["payload"] as? Map<String, Any?>
            ?: throw DeviceException(Device.Tv, DeviceFailure.BadResponse, "No payload in the reply to $uri")
        if (body["returnValue"] == false) {
            throw DeviceException(Device.Tv, DeviceFailure.Rejected, "The TV could not do $uri: ${body["errorText"]}")
        }
        return body
    }

    override fun close() = socket.close()

    private fun send(message: Map<String, Any?>) {
        if (!socket.send(Json.write(message))) throw IOException("The connection to the TV is closed")
    }

    private suspend fun receiveWhere(wait: Duration, matches: (Map<String, Any?>) -> Boolean): Map<String, Any?> {
        try {
            return withTimeout(wait) {
                var found: Map<String, Any?>? = null
                while (found == null) {
                    val message = try {
                        Json.parseObject(socket.receive())
                    } catch (e: Json.ParseException) {
                        throw DeviceException(Device.Tv, DeviceFailure.BadResponse, "The TV sent something unreadable", e)
                    }
                    if (matches(message)) found = message
                }
                found
            }
        } catch (e: TimeoutCancellationException) {
            throw IOException("The TV did not answer in time", e)
        }
    }

    private companion object {
        const val REGISTER_ID = "register_0"
    }
}
