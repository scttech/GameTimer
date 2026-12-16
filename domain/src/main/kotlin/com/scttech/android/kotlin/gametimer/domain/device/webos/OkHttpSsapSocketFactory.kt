package com.scttech.android.kotlin.gametimer.domain.device.webos

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Trusts exactly one TV, and only inside the client built for it (never installed globally).
 *
 * webOS serves a self-signed certificate on port 3001, so normal validation always fails. Instead the certificate
 * is pinned: the first one seen is recorded when pairing succeeds, and later connections must present the same
 * certificate. With no pin yet (an unpaired TV) any certificate is accepted and its fingerprint is recorded.
 */
internal class PinningTrustManager(private val pinned: String?) : X509TrustManager {
    val seen = AtomicReference<String?>(null)

    @Volatile
    var mismatch = false
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("The TV sent no certificate")
        val fingerprint = fingerprint(leaf)
        seen.set(fingerprint)
        if (pinned != null && !pinned.equals(fingerprint, ignoreCase = true)) {
            mismatch = true
            throw CertificateException("The TV's certificate is not the one it was paired with")
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Client certificates are not used")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    companion object {
        fun fingerprint(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
    }
}

/** Opens WebSockets to a webOS TV with OkHttp: `ws://host:3000` or `wss://host:3001`. */
class OkHttpSsapSocketFactory(
    private val connectTimeoutMs: Long = 5_000,
    private val plainPort: Int = PLAIN_PORT,
    private val securePort: Int = SECURE_PORT,
) : SsapSocketFactory {
    override suspend fun open(host: String, secure: Boolean, pinnedCert: String?): SsapSocket {
        val url = HttpUrl.Builder()
            .scheme(if (secure) "https" else "http")
            .host(host)
            .port(if (secure) securePort else plainPort)
            .build()

        val trust = if (secure) PinningTrustManager(pinnedCert) else null
        val builder = OkHttpClient.Builder()
            .connectTimeout(connectTimeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(30, TimeUnit.SECONDS)
        if (trust != null) {
            val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
            // Only this client, and only to the one TV address it is built for, skips name checks: the pin is
            // what authenticates the TV.
            builder.sslSocketFactory(context.socketFactory, trust).hostnameVerifier { _, _ -> true }
        }
        val client = builder.build()

        return suspendCancellableCoroutine { continuation ->
            val incoming = Channel<String>(Channel.UNLIMITED)
            var socket: OkHttpSocket? = null
            val webSocket = client.newWebSocket(
                Request.Builder().url(url).build(),
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val opened = OkHttpSocket(webSocket, client, incoming, trust?.seen?.get())
                        socket = opened
                        continuation.resume(opened)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        incoming.trySend(text)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(NORMAL_CLOSE, null)
                        incoming.close(IOException("The TV closed the connection"))
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val failure: IOException = when {
                            trust?.mismatch == true -> CertificateChangedException(
                                "The TV's certificate changed since it was paired",
                            )
                            t is IOException -> t
                            else -> IOException(t)
                        }
                        if (socket == null && continuation.isActive) {
                            client.shutdown()
                            continuation.resumeWithException(failure)
                        } else {
                            incoming.close(failure)
                        }
                    }
                },
            )
            continuation.invokeOnCancellation {
                webSocket.cancel()
                client.shutdown()
            }
        }
    }

    private class OkHttpSocket(
        private val webSocket: WebSocket,
        private val client: OkHttpClient,
        private val incoming: Channel<String>,
        override val certSha256: String?,
    ) : SsapSocket {
        override fun send(text: String): Boolean = webSocket.send(text)

        override suspend fun receive(): String = try {
            incoming.receive()
        } catch (e: kotlinx.coroutines.channels.ClosedReceiveChannelException) {
            throw IOException("The connection to the TV is closed", e)
        }

        override fun close() {
            webSocket.close(NORMAL_CLOSE, null)
            incoming.close(IOException("closed"))
            client.shutdown()
        }
    }

    companion object {
        const val PLAIN_PORT = 3000
        const val SECURE_PORT = 3001
        private const val NORMAL_CLOSE = 1000

        private fun OkHttpClient.shutdown() {
            dispatcher.executorService.shutdown()
            connectionPool.evictAll()
        }
    }
}
