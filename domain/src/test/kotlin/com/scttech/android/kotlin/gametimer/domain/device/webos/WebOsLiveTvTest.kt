package com.scttech.android.kotlin.gametimer.domain.device.webos

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeNotNull
import org.junit.Test

/**
 * Probes the real TV. Skipped unless `TV_HOST` is set, so a normal build never touches the network:
 *
 *     TV_HOST=192.168.x.y ./gradlew :domain:test --tests '*WebOsLiveTvTest*' -i
 *
 * It only says hello (no pairing, so no prompt appears on the TV) and prints which port answered and what the TV
 * reports about itself. That settles the open question of ws://:3000 versus wss://:3001 for this TV.
 */
class WebOsLiveTvTest {
    private val host: String? = System.getenv("TV_HOST")

    @Test
    fun `which port answers and what the TV says about itself`() {
        assumeNotNull(host)
        val factory = OkHttpSsapSocketFactory()
        for (secure in listOf(false, true)) {
            val label = if (secure) "wss://$host:3001" else "ws://$host:3000"
            val outcome = runCatching {
                runBlocking {
                    val session = SsapSession(factory.open(host!!, secure, null))
                    try {
                        session.hello() to session.certSha256
                    } finally {
                        session.close()
                    }
                }
            }
            outcome.onSuccess { (hello, cert) ->
                println("LIVE: $label ANSWERED hello=$hello certSha256=$cert")
            }.onFailure { println("LIVE: $label failed: ${it::class.simpleName}: ${it.message}") }
        }
    }
}
