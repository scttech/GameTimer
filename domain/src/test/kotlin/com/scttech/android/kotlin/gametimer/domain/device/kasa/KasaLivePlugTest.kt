package com.scttech.android.kotlin.gametimer.domain.device.kasa

import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * Talks to the real plug. It is skipped unless `KASA_HOST` is set, so a normal build never touches the network:
 *
 *     KASA_HOST=192.168.4.61 ./gradlew :domain:test --tests '*KasaLivePlugTest*' -i
 *
 * With only the host, the plug must answer handshake 1 and then refuse our made-up login, which proves the HTTP
 * and handshake format against the real device without any account. Set `KASA_USER` and `KASA_PASS` as well to
 * read the relay state (read only: nothing is switched).
 */
class KasaLivePlugTest {
    private val host: String? = System.getenv("KASA_HOST")
    private val user: String? = System.getenv("KASA_USER")
    private val password: String? = System.getenv("KASA_PASS")

    @Test
    fun `the real plug answers handshake 1 and rejects an unknown login`() {
        assumeNotNull(host)
        if (user != null && password != null) return // covered by the read test below
        val client = KasaPlugClient(KlapTransport(RawHttpClient(host!!), { KasaCredentials("nobody@example.invalid", "wrong") }))
        val error = runCatching { runBlocking { client.isOn() } }.exceptionOrNull()
        println("LIVE: handshake result = ${(error as? DeviceException)?.reason} ${error?.message}")
        assertEquals(DeviceFailure.AuthFailed, (error as DeviceException).reason)
    }

    @Test
    fun `the real plug reports its relay state with the saved login`() {
        assumeNotNull(host, user, password)
        val client = KasaPlugClient(KlapTransport(RawHttpClient(host!!), { KasaCredentials(user!!, password!!) }))
        println("LIVE: relay is on = ${runBlocking { client.isOn() }}")
    }
}
