package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.device.DeviceAction
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes

private fun at(h: Int, min: Int = 0): Instant = LocalDateTime.of(2026, 1, 5, h, min).toInstant(ZoneOffset.UTC)

/** The whole stack except Room and Android, with fake devices and a fake clock. */
private class World(settings: AppSettings = AppSettings()) {
    val clock = MutableClock(at(23))
    val store = InMemoryGameTimeStore()
    val settingsStore = InMemorySettingsStore(settings)
    val tv = FakeTvClient(HdmiInput(2))
    val plug = FakePlugClient(initiallyOn = true)
    val enforcer = Enforcer(tv, plug, settingsStore, clock)
    val manager = GameTimeManager(
        store = store,
        clock = clock,
        zone = { ZoneOffset.UTC },
        rules = { settingsStore.current().rules },
        settings = { settingsStore.current().session },
        listener = enforcer,
    )
    val controller = GameTimeController(manager, enforcer)

    fun goTo(h: Int, min: Int = 0) = clock.set(at(h, min))
}

class GameTimeControllerTest {
    @Test
    fun `starting a session powers the plug`() = runTest {
        val w = World()
        w.plug.turnOff()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        assertTrue(w.plug.on.value)
    }

    @Test
    fun `starting a session tells the child on the TV, and reports it if that fails`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        assertEquals(listOf<String?>("Sam"), w.tv.state.value.startedNames)

        w.controller.stop()
        w.tv.unreachable = true
        w.controller.start(child.id, null)
        assertEquals(listOf(DeviceAction.ShowStart), w.enforcer.issues.value.map { it.action })
    }

    @Test
    fun `a full countdown warns on the TV, then locks it`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)

        w.goTo(23, 5)
        w.controller.reconcile()
        w.goTo(23, 9)
        w.controller.reconcile()
        assertEquals(listOf(5.minutes, 1.minutes), w.tv.state.value.warnings)
        assertEquals(listOf<String?>("Sam", "Sam"), w.tv.state.value.warnedNames) // addressed to the child playing
        assertEquals(HdmiInput(2), w.tv.state.value.input) // still on the PS4

        w.goTo(23, 10)
        w.controller.reconcile()
        assertEquals(HdmiInput(3), w.tv.state.value.input)
        assertTrue(w.tv.state.value.muted)
        assertTrue(w.enforcer.issues.value.isEmpty())
    }

    @Test
    fun `releasing the lockout puts the TV back on the PS4`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        w.goTo(23, 10)
        w.controller.reconcile()

        w.controller.releaseLockout()
        assertEquals(HdmiInput(2), w.tv.state.value.input)
        assertFalse(w.tv.state.value.muted)
        assertNull(w.manager.currentSession())
    }

    @Test
    fun `starting again after a lockout unlocks the TV`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        w.goTo(23, 10)
        w.controller.reconcile()
        w.manager.adjust(child.id, 15.minutes)

        w.controller.start(child.id, 10.minutes)
        assertEquals(HdmiInput(2), w.tv.state.value.input)
        assertFalse(w.tv.state.value.muted)
    }

    @Test
    fun `stopping a running session leaves the TV alone`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        w.tv.simulateUserSwitch(HdmiInput(1)) // watching something else
        w.goTo(23, 2)
        w.controller.stop()
        assertEquals(HdmiInput(1), w.tv.state.value.input)
    }

    @Test
    fun `stopping a locked session releases it`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        w.goTo(23, 10)
        w.controller.reconcile()
        w.controller.stop()
        assertEquals(HdmiInput(2), w.tv.state.value.input)
    }

    @Test
    fun `the power cut turns the plug off after its delay and a new session turns it back on`() = runTest {
        val base = AppSettings()
        val w = World(base.copy(session = base.session.copy(powerCut = PowerCutPolicy(true, 5.minutes))))
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)

        w.goTo(23, 12)
        w.controller.reconcile()
        assertTrue(w.plug.on.value)
        w.goTo(23, 15)
        w.controller.reconcile()
        assertFalse(w.plug.on.value)

        w.manager.adjust(child.id, 10.minutes)
        w.controller.start(child.id, null)
        assertTrue(w.plug.on.value)
    }

    @Test
    fun `an unreachable TV at expiry is reported, and the lockout is applied later from state`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        w.tv.unreachable = true
        w.goTo(23, 10)
        w.controller.reconcile()

        // The session is locked in persisted state even though the TV could not be switched.
        assertEquals(SessionPhase.Expired, w.manager.currentSession()?.phase)
        assertEquals(HdmiInput(2), w.tv.state.value.input)
        assertTrue(w.enforcer.issues.value.any { it.action == DeviceAction.Lock })

        w.tv.unreachable = false
        w.controller.enforceNow()
        assertEquals(HdmiInput(3), w.tv.state.value.input)
        assertTrue(w.enforcer.issues.value.isEmpty())
    }

    @Test
    fun `an app restart re-applies the lockout without any event`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.controller.start(child.id, null)
        w.goTo(23, 10)
        w.controller.reconcile()
        w.tv.simulateUserSwitch(HdmiInput(2)) // the kids got the PS4 back after the TV power-cycled

        val restarted = GameTimeController(w.manager, w.enforcer)
        restarted.enforceNow()
        assertEquals(HdmiInput(3), w.tv.state.value.input)
    }

    @Test
    fun `a failed plug call does not stop a session from starting`() = runTest {
        val w = World()
        val child = w.manager.addChild("Sam", 10.minutes)
        w.plug.unreachable = true
        w.controller.start(child.id, null)
        assertEquals(SessionPhase.Running, w.manager.currentSession()?.phase)
        assertEquals(listOf(DeviceAction.PlugOn), w.enforcer.issues.value.map { it.action })
    }

    @Test
    fun `rename, summaries, status and delete`() = runTest {
        val w = World()
        val sam = w.manager.addChild("Sam", 10.minutes)
        val kim = w.manager.addChild("Kim", 20.minutes)

        assertEquals("Samuel", w.manager.renameChild(sam.id, "  Samuel ").name)
        assertEquals(listOf("Samuel", "Kim"), w.manager.summaries().map { it.child.name })
        assertNull(w.manager.currentStatus())

        w.controller.start(sam.id, 5.minutes)
        w.goTo(23, 2)
        val status = checkNotNull(w.manager.currentStatus())
        assertEquals(at(23, 5), status.timeline.endsAt)
        assertEquals(at(23, 2), status.now)

        // The child who is playing cannot be deleted, the other one can.
        runCatching { w.manager.deleteChild(sam.id) }.exceptionOrNull().let { assertTrue(it is SessionAlreadyActiveException) }
        w.manager.deleteChild(kim.id)
        assertEquals(listOf("Samuel"), w.manager.children().map { it.name })
        assertTrue(w.manager.ledger(kim.id).isEmpty())
    }

    @Test
    fun `renaming to a blank name is rejected and unknown children are reported`() = runTest {
        val w = World()
        val sam = w.manager.addChild("Sam")
        assertTrue(runCatching { w.manager.renameChild(sam.id, "  ") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { w.manager.renameChild(99, "X") }.exceptionOrNull() is UnknownChildException)
        assertTrue(runCatching { w.manager.deleteChild(99) }.exceptionOrNull() is UnknownChildException)
    }
}
