package com.scttech.android.kotlin.gametimer.domain.device.kasa

import com.scttech.android.kotlin.gametimer.domain.InMemoryCredentialsStore
import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.device.DeviceException
import com.scttech.android.kotlin.gametimer.domain.device.DeviceFailure
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.PlugProtocol
import com.scttech.android.kotlin.gametimer.domain.settings.PlugSettings
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket

private val Login = KasaCredentials("parent@example.com", "s3cret!")

private inline fun failure(block: () -> Unit): DeviceException {
    try {
        block()
    } catch (e: DeviceException) {
        return e
    }
    throw AssertionError("Expected a DeviceException")
}

class KlapTransportTest {
    private val servers = mutableListOf<AutoCloseable>()

    @After
    fun tearDown() = servers.forEach { it.close() }

    private fun plug(accepts: KasaCredentials = Login, on: Boolean = true) =
        FakeKlapPlug(accepts, on).also { servers += it }

    private fun client(plug: FakeKlapPlug, login: KasaCredentials? = Login) = KasaPlugClient(
        KlapTransport(RawHttpClient("127.0.0.1", plug.port), { login }),
    )

    @Test
    fun `reads and switches the relay over a full KLAP session`() = runTest {
        val plug = plug(on = true)
        val client = client(plug)
        assertTrue(client.isOn())
        client.turnOff()
        assertFalse(plug.relayOn)
        assertFalse(client.isOn())
        client.turnOn()
        assertTrue(plug.relayOn)
        assertEquals(1, plug.handshakes.get()) // one session served every command
        assertEquals(4, plug.requests.get())
        assertTrue(plug.cookies.all { it == "TP_SESSIONID=ABC123" })
    }

    @Test
    fun `a plug that was never bound to an account accepts the vendor setup login`() = runTest {
        val plug = plug(accepts = KasaCredentials.SetupDefault)
        assertTrue(client(plug, login = null).isOn())
    }

    @Test
    fun `the wrong login is an authentication failure`() = runTest {
        val plug = plug()
        val error = failure { client(plug, KasaCredentials("parent@example.com", "wrong")).let { runBlocking { it.isOn() } } }
        assertEquals(DeviceFailure.AuthFailed, error.reason)
    }

    @Test
    fun `no saved login on a bound plug says it is not configured`() = runTest {
        val plug = plug()
        val error = failure { runBlocking { client(plug, login = null).isOn() } }
        assertEquals(DeviceFailure.NotConfigured, error.reason)
    }

    @Test
    fun `a dropped session is renewed once and the command still succeeds`() = runTest {
        val plug = plug(on = false)
        val client = client(plug)
        assertFalse(client.isOn())
        plug.rejectNextCommand = true
        client.turnOn()
        assertTrue(plug.relayOn)
        assertEquals(2, plug.handshakes.get())
    }

    @Test
    fun `a reply of the wrong shape is a bad response`() = runTest {
        val plug = plug().also { it.garbledHandshake = true }
        val error = failure { runBlocking { client(plug).isOn() } }
        assertEquals(DeviceFailure.BadResponse, error.reason)
    }

    @Test
    fun `nothing listening is unreachable`() = runTest {
        val closedPort = ServerSocket(0).use { it.localPort }
        val transport = KlapTransport(RawHttpClient("127.0.0.1", closedPort, connectTimeoutMs = 500), { Login })
        val error = failure { runBlocking { KasaPlugClient(transport).isOn() } }
        assertEquals(DeviceFailure.Unreachable, error.reason)
    }
}

class LegacyPlugTest {
    @Test
    fun `reads and switches over the legacy protocol`() = runTest {
        FakeLegacyPlug(relayOn = true).use { plug ->
            val client = KasaPlugClient(LegacyTransport("127.0.0.1", plug.port))
            assertTrue(client.isOn())
            client.turnOff()
            assertFalse(plug.relayOn)
            client.turnOn()
            assertTrue(plug.relayOn)
        }
    }

    @Test
    fun `a refused connection is unreachable`() = runTest {
        val closedPort = ServerSocket(0).use { it.localPort }
        val client = KasaPlugClient(LegacyTransport("127.0.0.1", closedPort, connectTimeoutMs = 500))
        assertEquals(DeviceFailure.Unreachable, failure { runBlocking { client.isOn() } }.reason)
    }
}

class ConfiguredPlugClientTest {
    private val servers = mutableListOf<AutoCloseable>()

    @After
    fun tearDown() = servers.forEach { it.close() }

    /** Points every address at the local fake servers, whatever the settings say. */
    private fun factory(klapPort: Int?, legacyPort: Int?) = KasaTransportFactory { _, protocol, login ->
        when (protocol) {
            PlugProtocol.Legacy -> LegacyTransport("127.0.0.1", legacyPort ?: ServerSocket(0).use { it.localPort }, 500)
            else -> KlapTransport(
                RawHttpClient("127.0.0.1", klapPort ?: ServerSocket(0).use { it.localPort }, 500),
                login,
            )
        }
    }

    private fun settings(plug: PlugSettings) = InMemorySettingsStore(AppSettings(plug = plug))

    @Test
    fun `a blank address is not configured`() = runTest {
        val client = ConfiguredPlugClient(settings(PlugSettings(host = " ")), InMemoryCredentialsStore(Login), factory(null, null))
        assertEquals(DeviceFailure.NotConfigured, failure { runBlocking { client.isOn() } }.reason)
    }

    @Test
    fun `auto uses KLAP when the plug speaks it`() = runTest {
        val klap = FakeKlapPlug(Login).also { servers += it }
        val client = ConfiguredPlugClient(settings(PlugSettings()), InMemoryCredentialsStore(Login), factory(klap.port, null))
        assertTrue(client.isOn())
        client.turnOff()
        assertFalse(klap.relayOn)
    }

    @Test
    fun `auto falls back to the legacy protocol when nothing answers KLAP`() = runTest {
        val legacy = FakeLegacyPlug(relayOn = true).also { servers += it }
        val client = ConfiguredPlugClient(settings(PlugSettings()), InMemoryCredentialsStore(null), factory(null, legacy.port))
        assertTrue(client.isOn())
        client.turnOff()
        assertFalse(legacy.relayOn)
    }

    @Test
    fun `auto does not hide a wrong password behind the legacy fallback`() = runTest {
        val klap = FakeKlapPlug(Login).also { servers += it }
        val legacy = FakeLegacyPlug().also { servers += it }
        val client = ConfiguredPlugClient(
            settings(PlugSettings()),
            InMemoryCredentialsStore(KasaCredentials("parent@example.com", "wrong")),
            factory(klap.port, legacy.port),
        )
        assertEquals(DeviceFailure.AuthFailed, failure { runBlocking { client.isOn() } }.reason)
    }

    @Test
    fun `a changed login takes effect without restarting`() = runTest {
        val klap = FakeKlapPlug(Login).also { servers += it }
        val credentials = InMemoryCredentialsStore(KasaCredentials("parent@example.com", "wrong"))
        val client = ConfiguredPlugClient(settings(PlugSettings(protocol = PlugProtocol.Klap)), credentials, factory(klap.port, null))
        assertEquals(DeviceFailure.AuthFailed, failure { runBlocking { client.isOn() } }.reason)
        credentials.savePlugCredentials(Login)
        assertTrue(client.isOn())
    }
}
