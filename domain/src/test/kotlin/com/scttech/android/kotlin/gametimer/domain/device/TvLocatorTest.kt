package com.scttech.android.kotlin.gametimer.domain.device

import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.InMemoryTvPairingStore
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.device.webos.DiscoveredTv
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvDiscovery
import com.scttech.android.kotlin.gametimer.domain.device.webos.TvSetup
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import com.scttech.android.kotlin.gametimer.domain.settings.TvPairing
import com.scttech.android.kotlin.gametimer.domain.settings.TvSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OLD = "192.168.4.10"
private const val NEW = "192.168.4.20"

class TvLocatorTest {
    private var found = listOf(DiscoveredTv(NEW, null, "ours"))
    private val discovery = TvDiscovery { found }
    private val pairings = InMemoryTvPairingStore(OLD to TvPairing("KEY", "cert"))

    private fun settings(deviceId: String) =
        InMemorySettingsStore(AppSettings(tv = TvSettings(host = OLD, deviceId = deviceId)))

    @Test
    fun `a TV that moved is followed, with its pairing and certificate`() = runTest {
        val settings = settings("ours")
        assertTrue(TvLocator(discovery, settings, pairings).relocate())
        assertEquals(NEW, settings.current().tv.host)
        assertEquals("cert", pairings.load(NEW)?.certSha256)
    }

    @Test
    fun `another TV is not taken for ours`() = runTest {
        val settings = settings("ours")
        found = listOf(DiscoveredTv(NEW, null, "someone else"))
        assertFalse(TvLocator(discovery, settings, pairings).relocate())
        assertEquals(OLD, settings.current().tv.host)
    }

    @Test
    fun `the identifier is learned from the TV at the configured address`() = runTest {
        val settings = settings("")
        val locator = TvLocator(discovery, settings, pairings)
        assertFalse(locator.relocate())
        locator.remember()
        assertEquals("", settings.current().tv.deviceId) // that TV is at another address
        found = listOf(DiscoveredTv(OLD, null, "ours"))
        locator.remember()
        assertEquals("ours", settings.current().tv.deviceId)
    }

    @Test
    fun `a check that fails at the old address succeeds at the new one`() = runTest {
        val settings = settings("ours")
        val fake = FakeTvClient()
        val tv = object : TvClient by fake {
            override suspend fun verify() {
                if (settings.current().tv.host != NEW) {
                    throw DeviceException(Device.Tv, DeviceFailure.Unreachable, "gone")
                }
            }
        }
        val setup = object : TvSetup {
            override suspend fun pair(onPrompt: () -> Unit) = error("No pairing needed")
            override suspend fun forgetPairing() = Unit
        }
        val health = TvHealth(tv, setup, TvLocator(discovery, settings, pairings))
        health.check()
        assertEquals(TvStatus.Ready, health.status.value)
        assertNull(pairings.load(OLD))
    }
}
