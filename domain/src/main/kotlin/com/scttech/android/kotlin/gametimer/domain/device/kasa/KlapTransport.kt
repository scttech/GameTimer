package com.scttech.android.kotlin.gametimer.domain.device.kasa

import com.scttech.android.kotlin.gametimer.domain.device.Device
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom

/**
 * KLAP: the encrypted local protocol of newer Kasa firmware, over HTTP on port 80. Ported from python-kasa's
 * `KlapTransport` and checked against its output. The steps are:
 *
 * 1. `POST /app/handshake1` with 16 random bytes. The reply is 16 bytes from the device plus a 32 byte proof that
 *    it knows the account login. A `TP_SESSIONID` cookie comes back and is sent on every later call.
 * 2. `POST /app/handshake2` with a hash proving we know the login too.
 * 3. `POST /app/request?seq=N` with the AES encrypted JSON command.
 *
 * [credentials] is read at each handshake, so a changed login takes effect without restarting.
 */
class KlapTransport(
    private val http: HttpPost,
    private val credentials: suspend () -> KasaCredentials?,
    private val random: SecureRandom = SecureRandom(),
    private val nanoTime: () -> Long = System::nanoTime,
) : KasaTransport {
    private val lock = Mutex()
    private var session: KlapSession? = null
    private var cookie: String? = null
    private var expiresAtNanos = 0L

    /** Sends [request] (a JSON string) and returns the device's JSON reply. */
    override suspend fun send(request: String): String = lock.withLock {
        try {
            exchange(request)
        } catch (e: SessionRejected) {
            // The device dropped our session (it expires, and the device may restart): handshake again, once.
            reset()
            try {
                exchange(request)
            } catch (again: SessionRejected) {
                throw DeviceException(Device.Plug, DeviceFailure.Rejected, "The plug keeps rejecting the session", again)
            }
        }
    }

    override fun close() {
        reset()
        http.close()
    }

    private fun reset() {
        session = null
        cookie = null
    }

    private suspend fun exchange(request: String): String {
        if (session == null || nanoTime() >= expiresAtNanos) handshake()
        val active = checkNotNull(session)
        val (body, sequence) = active.encrypt(request.toByteArray())
        val response = http.post("/app/request", "seq=$sequence", body, cookie)
        if (response.status == HTTP_FORBIDDEN) throw SessionRejected()
        if (response.status != HTTP_OK) {
            throw DeviceException(Device.Plug, DeviceFailure.Rejected, "The plug answered ${response.status} to a command")
        }
        return try {
            String(active.decrypt(response.body, sequence), Charsets.UTF_8)
        } catch (e: java.security.GeneralSecurityException) {
            throw DeviceException(Device.Plug, DeviceFailure.BadResponse, "Could not decrypt the plug's reply", e)
        } catch (e: IllegalArgumentException) {
            throw DeviceException(Device.Plug, DeviceFailure.BadResponse, "The plug's reply was too short", e)
        }
    }

    private suspend fun handshake() {
        reset()
        val localSeed = ByteArray(SEED_BYTES).also(random::nextBytes)
        val first = http.post("/app/handshake1", null, localSeed, null)
        if (first.status != HTTP_OK) {
            throw DeviceException(Device.Plug, DeviceFailure.Rejected, "The plug answered ${first.status} to handshake 1")
        }
        if (first.body.size != SEED_BYTES + PROOF_BYTES) {
            throw DeviceException(Device.Plug, DeviceFailure.BadResponse, "Unexpected handshake 1 reply of ${first.body.size} bytes")
        }
        val remoteSeed = first.body.copyOfRange(0, SEED_BYTES)
        val serverProof = first.body.copyOfRange(SEED_BYTES, first.body.size)

        val configured = credentials()
        val candidates = listOfNotNull(configured, KasaCredentials.SetupDefault)
        val authHash = candidates.map(KlapCrypto::authHash).firstOrNull {
            KlapCrypto.handshake1Hash(localSeed, it).contentEquals(serverProof)
        } ?: throw DeviceException(
            Device.Plug,
            if (configured == null) DeviceFailure.NotConfigured else DeviceFailure.AuthFailed,
            "The plug did not accept the login",
        )

        val sessionCookie = first.setCookies.firstNotNullOfOrNull { SESSION_COOKIE.find(it)?.groupValues?.get(1) }
        val sessionSeconds = first.setCookies.firstNotNullOfOrNull { TIMEOUT_COOKIE.find(it)?.groupValues?.get(1)?.toLongOrNull() }
        val cookieHeader = sessionCookie?.let { "TP_SESSIONID=$it" }

        val second = http.post("/app/handshake2", null, KlapCrypto.handshake2Hash(remoteSeed, authHash), cookieHeader)
        if (second.status != HTTP_OK) {
            throw DeviceException(Device.Plug, DeviceFailure.Rejected, "The plug answered ${second.status} to handshake 2")
        }
        cookie = cookieHeader
        session = KlapSession(localSeed, remoteSeed, authHash)
        // The device's clock is not always accurate, so renew a little early (as python-kasa does).
        val lifetime = (sessionSeconds ?: ONE_DAY_SECONDS) - RENEW_EARLY_SECONDS
        expiresAtNanos = nanoTime() + lifetime.coerceAtLeast(0) * NANOS_PER_SECOND
    }

    private class SessionRejected : Exception()

    private companion object {
        const val SEED_BYTES = 16
        const val PROOF_BYTES = 32
        const val HTTP_OK = 200
        const val HTTP_FORBIDDEN = 403
        const val ONE_DAY_SECONDS = 86_400L
        const val RENEW_EARLY_SECONDS = 1_200L
        const val NANOS_PER_SECOND = 1_000_000_000L
        val SESSION_COOKIE = Regex("TP_SESSIONID=([^;\\s]+)")
        val TIMEOUT_COOKIE = Regex("TIMEOUT=(\\d+)")
    }
}
