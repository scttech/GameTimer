package com.scttech.android.kotlin.gametimer.domain.device.webos

import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.InMemoryTvPairingStore
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.TvConnectionMode
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import com.scttech.android.kotlin.gametimer.domain.settings.TvSettings
import com.scttech.android.kotlin.gametimer.domain.settings.WarningStyle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun failure(block: suspend () -> Unit): DeviceException {
    try {
        runBlocking { block() }
    } catch (e: DeviceException) {
        return e
    }
    throw AssertionError("Expected a DeviceException")
}

class WebOsTvClientTest {
    private val tvs = mutableListOf<FakeWebOsTv>()

    @After
    fun tearDown() = tvs.forEach { it.close() }

    private fun tv(approve: Boolean = true) = FakeWebOsTv(approvePrompt = approve).also { tvs += it }

    /** Real OkHttp sockets, but with the plain port moved to the fake TV's. TLS is not available in the fake. */
    private fun sockets(port: Int, secureAttempts: AtomicInteger? = null): SsapSocketFactory {
        val plain = OkHttpSsapSocketFactory(plainPort = port)
        return SsapSocketFactory { host, secure, pin ->
            if (secure) {
                secureAttempts?.incrementAndGet()
                throw java.io.IOException("no TLS in the fake")
            }
            plain.open(host, false, pin)
        }
    }

    private fun client(
        port: Int,
        pairing: InMemoryTvPairingStore = InMemoryTvPairingStore(),
        tvSettings: TvSettings = TvSettings(host = "127.0.0.1"),
        secureAttempts: AtomicInteger? = null,
    ) = WebOsTvClient(
        InMemorySettingsStore(AppSettings(tv = tvSettings)),
        pairing,
        sockets(port, secureAttempts),
        promptTimeout = 3.seconds,
    )

    private fun paired(tv: FakeWebOsTv) = InMemoryTvPairingStore("127.0.0.1" to TvPairing("KEY-123", null))

    @Test
    fun `pairing shows the prompt, stores the key and registers with LG's sample manifest`() = runBlocking {
        val tv = tv()
        val store = InMemoryTvPairingStore()
        val client = client(tv.port, store)
        var prompted = false
        client.pair { prompted = true }
        assertTrue(prompted)
        assertEquals("KEY-123", store.load("127.0.0.1")?.clientKey)
        val manifest = tv.registrations.single()
        assertEquals("PROMPT", manifest["pairingType"])
        assertNull(manifest["client-key"])
        assertNotNull(manifest["manifest"])
    }

    @Test
    fun `pairing again with a known key does not prompt`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv))
        var prompted = false
        client.pair { prompted = true }
        assertFalse(prompted)
        assertEquals("KEY-123", tv.registrations.single()["client-key"])
    }

    @Test
    fun `a prompt nobody answers times out as unreachable and stores nothing`() = runBlocking {
        val tv = tv(approve = false)
        val store = InMemoryTvPairingStore()
        val error = failure { client(tv.port, store).pair() }
        assertEquals(DeviceFailure.Unreachable, error.reason)
        assertNull(store.load("127.0.0.1"))
    }

    @Test
    fun `commands before pairing say the TV is not paired`() {
        val tv = tv()
        assertEquals(DeviceFailure.NotPaired, failure { client(tv.port).setMuted(true) }.reason)
        assertTrue(tv.requests.isEmpty())
    }

    @Test
    fun `a TV that no longer knows our key is reported as not paired, and never prompts`() {
        val tv = tv()
        val stale = InMemoryTvPairingStore("127.0.0.1" to TvPairing("OLD-KEY", null))
        assertEquals(DeviceFailure.NotPaired, failure { client(tv.port, stale).setMuted(true) }.reason)
    }

    @Test
    fun `mute, input and toast use the reference URIs and payloads`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv), TvSettings(host = "127.0.0.1", warningStyle = WarningStyle.Toast))
        client.setMuted(true)
        client.switchInput(HdmiInput(3))
        client.showTimeWarning(5.minutes)
        assertTrue(tv.muted)
        assertEquals(
            listOf(
                "audio/setMute" to mapOf<String, Any?>("mute" to true),
                "tv/switchInput" to mapOf<String, Any?>("inputId" to "HDMI_3"),
                "system.notifications/createToast" to
                    mapOf<String, Any?>("message" to "5 minutes of game time left", "iconData" to "", "iconExtension" to ""),
            ),
            tv.requests.toList(),
        )
        assertEquals(1, tv.connections.get()) // one connection served every command
    }

    @Test
    fun `the toast rounds up to whole minutes and says one minute in the singular`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv), TvSettings(host = "127.0.0.1", warningStyle = WarningStyle.Toast))
        client.showTimeWarning(60.seconds)
        client.showTimeWarning(61.seconds)
        client.showTimeWarning(10.seconds)
        val messages = tv.requests.map { it.second["message"] }
        assertEquals(listOf("1 minute of game time left", "2 minutes of game time left", "1 minute of game time left"), messages)
    }

    @Test
    fun `the foreground app tells which HDMI input is showing`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv))
        assertEquals(HdmiInput(2), client.currentInput())
        tv.foregroundAppId = "com.webos.app.hdmi3"
        assertEquals(HdmiInput(3), client.currentInput())
        tv.foregroundAppId = "netflix"
        assertNull(client.currentInput())
    }

    @Test
    fun `a command the TV refuses is rejected with the reason`() {
        val tv = tv()
        val client = client(tv.port, paired(tv))
        tv.failNextWith = mapOf("error" to "404 no such service or method")
        assertEquals(DeviceFailure.Rejected, failure { client.setMuted(true) }.reason)
        tv.failNextWith = mapOf("error" to "401 insufficient permissions")
        assertEquals(DeviceFailure.NotPaired, failure { client.setMuted(true) }.reason)
    }

    @Test
    fun `a connection that dropped is reopened and the command still succeeds`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv))
        client.setMuted(true)
        tv.disconnectAll()
        client.setMuted(false)
        assertFalse(tv.muted)
        assertEquals(2, tv.connections.get())
    }

    @Test
    fun `a TV that cuts the connection mid-command is retried once`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv))
        client.setMuted(true)
        tv.dropNextRequest = true
        client.setMuted(false)
        assertFalse(tv.muted)
    }

    @Test
    fun `verify uses a new connection, so a dropped pairing is noticed`() = runBlocking {
        val tv = tv()
        val store = paired(tv)
        val client = client(tv.port, store)
        client.setMuted(true)
        client.verify()
        assertEquals(2, tv.connections.get())
        store.save("127.0.0.1", TvPairing("OLD-KEY", null))
        assertEquals(DeviceFailure.NotPaired, failure { client.verify() }.reason)
    }

    @Test
    fun `the start notice names the child`() = runBlocking {
        val tv = tv()
        val client = client(tv.port, paired(tv), TvSettings(host = "127.0.0.1", warningStyle = WarningStyle.Toast))
        client.showSessionStarted("Sam")
        client.showSessionStarted(null)
        assertEquals(
            listOf("Sam, your timer has started!", "Your timer has started!"),
            tv.requests.map { it.second["message"] },
        )
    }

    @Test
    fun `nothing listening is unreachable`() {
        val closed = ServerSocket(0).use { it.localPort }
        val client = client(closed, InMemoryTvPairingStore("127.0.0.1" to TvPairing("KEY-123", null)))
        assertEquals(DeviceFailure.Unreachable, failure { client.setMuted(true) }.reason)
    }

    @Test
    fun `a blank address is not configured`() {
        val client = client(1, tvSettings = TvSettings(host = " "))
        assertEquals(DeviceFailure.NotConfigured, failure { client.setMuted(true) }.reason)
    }

    @Test
    fun `plain mode never tries TLS and auto falls back to TLS only after plain fails`() = runBlocking {
        val tv = tv()
        val secureAttempts = AtomicInteger()
        client(tv.port, paired(tv), TvSettings(host = "127.0.0.1", connection = TvConnectionMode.Plain), secureAttempts)
            .setMuted(true)
        assertEquals(0, secureAttempts.get())

        // Auto with a closed plain port tries TLS next (which the fake refuses).
        val closed = ServerSocket(0).use { it.localPort }
        val attempts = AtomicInteger()
        val error = failure { client(closed, paired(tv), secureAttempts = attempts).setMuted(true) }
        assertEquals(1, attempts.get())
        assertEquals(DeviceFailure.Unreachable, error.reason)
    }

    @Test
    fun `forgetting the pairing makes commands fail until paired again`() = runBlocking {
        val tv = tv()
        val store = paired(tv)
        val client = client(tv.port, store)
        client.setMuted(true)
        client.forgetPairing()
        assertNull(store.load("127.0.0.1"))
        assertEquals(DeviceFailure.NotPaired, failure { client.setMuted(false) }.reason)
    }

    private fun alertClient(
        tv: FakeWebOsTv,
        style: WarningStyle,
        stayFor: kotlin.time.Duration = kotlin.time.Duration.ZERO,
    ) = client(tv.port, paired(tv), TvSettings(host = "127.0.0.1", warningStyle = style, alertDuration = stayFor))

    private fun uris(tv: FakeWebOsTv) = tv.requests.map { it.first }

    @Test
    fun `the default is a centered alert with an OK button, not a toast`() = runBlocking {
        val tv = tv()
        alertClient(tv, TvSettings().warningStyle).showTimeWarning(5.minutes)
        assertEquals(listOf("system.notifications/createAlert"), uris(tv))
        val payload = tv.requests.single().second
        assertEquals("5 minutes of game time left.\nTime to finish up soon!", payload["message"])
        assertEquals(listOf(mapOf("label" to "OK")), payload["buttons"])
        assertEquals(1, tv.openAlerts.size) // stays until OK is pressed (no duration)
    }

    @Test
    fun `the last minute tells the child to save`() = runBlocking {
        val tv = tv()
        alertClient(tv, WarningStyle.Alert).showTimeWarning(1.minutes)
        assertEquals("1 minute of game time left.\nSave your game now!", tv.requests.single().second["message"])
    }

    @Test
    fun `both shows the toast and then the alert`() = runBlocking {
        val tv = tv()
        alertClient(tv, WarningStyle.Both).showTimeWarning(5.minutes)
        assertEquals(listOf("system.notifications/createToast", "system.notifications/createAlert"), uris(tv))
    }

    @Test
    fun `a new warning replaces the alert still on screen instead of stacking`() = runBlocking {
        val tv = tv()
        val client = alertClient(tv, WarningStyle.Alert)
        client.showTimeWarning(5.minutes)
        client.showTimeWarning(1.minutes)
        assertEquals(
            listOf("system.notifications/createAlert", "system.notifications/closeAlert", "system.notifications/createAlert"),
            uris(tv),
        )
        assertEquals(1, tv.openAlerts.size)
    }

    @Test
    fun `an alert is taken down by itself after its duration`() = runBlocking {
        val tv = tv()
        alertClient(tv, WarningStyle.Alert, stayFor = 300.milliseconds).showTimeWarning(5.minutes)
        assertEquals(1, tv.openAlerts.size)
        val deadline = System.currentTimeMillis() + 3_000
        while (tv.openAlerts.isNotEmpty() && System.currentTimeMillis() < deadline) kotlinx.coroutines.delay(50)
        assertTrue(tv.openAlerts.isEmpty())
    }

    @Test
    fun `a TV that refuses alerts still gets the warning, as a toast`() = runBlocking {
        val tv = tv().also { it.rejectAlerts = true }
        alertClient(tv, WarningStyle.Alert).showTimeWarning(5.minutes)
        assertEquals(listOf("system.notifications/createAlert", "system.notifications/createToast"), uris(tv))
    }

    @Test
    fun `with both, a refused alert is not an error because the toast was shown`() = runBlocking {
        val tv = tv().also { it.rejectAlerts = true }
        alertClient(tv, WarningStyle.Both).showTimeWarning(5.minutes)
        assertEquals(listOf("system.notifications/createToast", "system.notifications/createAlert"), uris(tv))
    }

    @Test
    fun `an unreachable TV is still reported for an alert`() {
        val closed = ServerSocket(0).use { it.localPort }
        val client = client(closed, InMemoryTvPairingStore("127.0.0.1" to TvPairing("KEY-123", null)))
        assertEquals(DeviceFailure.Unreachable, failure { client.showTimeWarning(5.minutes) }.reason)
    }

    @Test
    fun `the alert and the toast address the child by name`() = runBlocking {
        val tv = tv()
        alertClient(tv, WarningStyle.Both).showTimeWarning(5.minutes, "Sam")
        assertEquals("Sam: 5 minutes of game time left", tv.requests[0].second["message"])
        assertEquals("Sam, you have 5 minutes of game time left.\nTime to finish up soon!", tv.requests[1].second["message"])
    }

    @Test
    fun `the last minute alert names the child and says to save`() = runBlocking {
        val tv = tv()
        alertClient(tv, WarningStyle.Alert).showTimeWarning(1.minutes, "Sam")
        assertEquals("Sam, you have 1 minute of game time left.\nSave your game now!", tv.requests.single().second["message"])
    }

    @Test
    fun `a name that is blank, multi-line or very long cannot break the message`() = runBlocking {
        val tv = tv()
        val client = alertClient(tv, WarningStyle.Alert)
        client.showTimeWarning(5.minutes, "  \n ")
        client.showTimeWarning(5.minutes, "Sam\nSneaky\u0007 line")
        client.showTimeWarning(5.minutes, "x".repeat(500))
        val messages = tv.requests.map { it.second["message"] as? String }.filterNotNull()
        assertEquals("5 minutes of game time left.\nTime to finish up soon!", messages[0])
        assertTrue(messages[1].startsWith("SamSneaky line, you have"))
        assertEquals("x".repeat(40) + ", you have 5 minutes of game time left.\nTime to finish up soon!", messages[2])
    }
}
