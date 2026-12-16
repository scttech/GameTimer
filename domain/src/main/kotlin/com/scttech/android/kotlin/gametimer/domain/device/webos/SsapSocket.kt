package com.scttech.android.kotlin.gametimer.domain.device.webos

import java.io.Closeable
import java.io.IOException

/** One open WebSocket to the TV. [receive] throws [IOException] once the connection is closed or has failed. */
interface SsapSocket : Closeable {
    /** SHA-256 of the TV's certificate as hex, for a secure connection, otherwise null. */
    val certSha256: String?

    fun send(text: String): Boolean

    suspend fun receive(): String
}

/** The TV's certificate differs from the one trusted when it was paired. */
class CertificateChangedException(message: String) : IOException(message)

fun interface SsapSocketFactory {
    /**
     * Opens a WebSocket to the TV, secure (`wss`, port 3001) or plain (`ws`, port 3000). A secure connection
     * accepts the TV's self-signed certificate, but if [pinnedCert] is given it must match exactly.
     *
     * @throws IOException if the TV cannot be reached, or [CertificateChangedException] on a pin mismatch.
     * @throws IllegalArgumentException if [host] is not a usable address.
     */
    suspend fun open(host: String, secure: Boolean, pinnedCert: String?): SsapSocket
}
