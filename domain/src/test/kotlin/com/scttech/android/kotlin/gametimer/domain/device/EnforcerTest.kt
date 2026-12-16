package com.scttech.android.kotlin.gametimer.domain.device

import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.session.Session
import com.scttech.android.kotlin.gametimer.domain.session.SessionEvent
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.settings.TvSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration.Companion.minutes

class EnforcerTest {
    private val now = Instant.parse("2026-01-05T23:00:00Z")
    private val clock = MutableClock(now)
    private val tv = FakeTvClient(HdmiInput(2))
    private val plug = FakePlugClient(initiallyOn = true)
    private val settings = InMemorySettingsStore()
    private val enforcer = Enforcer(tv, plug, settings, clock)

    private fun session(phase: SessionPhase) =
        Session(id = 1, childId = 1, startedAt = now, requestedDuration = null, phase = phase)

    @Test
    fun `a warning is shown on the TV`() = runTest {
        enforcer.onEvent(SessionEvent.Warning(1, 1, now, 5.minutes))
        assertEquals(listOf(5.minutes), tv.state.value.warnings)
    }

    @Test
    fun `a warning that is far too late is dropped`() = runTest {
        clock.advanceBy(10.minutes)
        enforcer.onEvent(SessionEvent.Warning(1, 1, now, 1.minutes))
        assertTrue(tv.state.value.warnings.isEmpty())
    }

    @Test
    fun `expiry mutes the TV and switches to the configured lockout input`() = runTest {
        enforcer.onEvent(SessionEvent.Expired(1, 1, now))
        assertEquals(TvState(HdmiInput(3), muted = true), tv.state.value.let { TvState(it.input, it.muted) })

        settings.update { it.copy(tv = TvSettings(lockoutInput = HdmiInput(4), ps4Input = HdmiInput(1))) }
        enforcer.onEvent(SessionEvent.Expired(1, 1, now))
        assertEquals(HdmiInput(4), tv.state.value.input)
    }

    @Test
    fun `unlock goes back to the configured PS4 input and un-mutes`() = runTest {
        enforcer.lock()
        settings.update { it.copy(tv = TvSettings(lockoutInput = HdmiInput(3), ps4Input = HdmiInput(1))) }
        enforcer.unlock()
        assertEquals(HdmiInput(1), tv.state.value.input)
        assertFalse(tv.state.value.muted)
    }

    @Test
    fun `power cut turns the plug off and starting a session turns it back on`() = runTest {
        enforcer.onEvent(SessionEvent.PowerCutDue(1, 1, now))
        assertFalse(plug.on.value)
        enforcer.onSessionStarted()
        assertTrue(plug.on.value)
    }

    @Test
    fun `an unreachable TV is reported, not thrown, and the other steps still run`() = runTest {
        tv.unreachable = true
        enforcer.lock()
        assertEquals(listOf(DeviceAction.Lock), enforcer.issues.value.map { it.action })
        assertEquals(Device.Tv, enforcer.issues.value.single().device)
    }

    @Test
    fun `an unreachable plug is reported`() = runTest {
        plug.unreachable = true
        enforcer.onEvent(SessionEvent.PowerCutDue(1, 1, now))
        enforcer.onSessionStarted()
        assertEquals(
            setOf(DeviceAction.PlugOff, DeviceAction.PlugOn),
            enforcer.issues.value.map { it.action }.toSet(),
        )
    }

    @Test
    fun `a later success clears the earlier failure of the same action`() = runTest {
        tv.unreachable = true
        enforcer.lock()
        assertEquals(1, enforcer.issues.value.size)
        tv.unreachable = false
        enforcer.lock()
        assertTrue(enforcer.issues.value.isEmpty())
    }

    @Test
    fun `issues can be dismissed`() = runTest {
        plug.unreachable = true
        enforcer.onSessionStarted()
        enforcer.clearIssues()
        assertTrue(enforcer.issues.value.isEmpty())
    }

    @Test
    fun `enforce re-applies a lockout from persisted state alone`() = runTest {
        enforcer.enforce(session(SessionPhase.Running))
        assertEquals(HdmiInput(2), tv.state.value.input) // a live session is left alone
        enforcer.enforce(null)
        assertEquals(HdmiInput(2), tv.state.value.input)

        enforcer.enforce(session(SessionPhase.Expired))
        assertEquals(HdmiInput(3), tv.state.value.input)
        assertTrue(plug.on.value) // power is only cut once the policy says so

        tv.simulateUserSwitch(HdmiInput(2))
        enforcer.enforce(session(SessionPhase.PowerCut))
        assertEquals(HdmiInput(3), tv.state.value.input)
        assertFalse(plug.on.value)
    }

    private data class TvState(val input: HdmiInput, val muted: Boolean)
}
