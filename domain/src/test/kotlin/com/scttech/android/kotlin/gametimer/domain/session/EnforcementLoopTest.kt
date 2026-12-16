package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.InMemorySettingsStore
import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import com.scttech.android.kotlin.gametimer.domain.device.HdmiInput
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakePlugClient
import com.scttech.android.kotlin.gametimer.domain.device.fake.FakeTvClient
import com.scttech.android.kotlin.gametimer.domain.settings.AppSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
/** A clock that moves exactly as the test scheduler's virtual time does, plus any [jump] (a phone that slept). */
private class VirtualClock(private val scheduler: TestCoroutineScheduler, private val start: Instant) : Clock() {
    private var jumped = 0L

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = start.plusMillis(scheduler.currentTime + jumped)

    fun jump(by: Duration) {
        jumped += by.inWholeMilliseconds
    }
}

private val Start: Instant = LocalDateTime.of(2026, 1, 5, 23, 0).toInstant(ZoneOffset.UTC) // outside the earning window

@OptIn(ExperimentalCoroutinesApi::class)
private class LoopWorld(scope: TestScope, settings: AppSettings = AppSettings()) {
    val clock = VirtualClock(scope.testScheduler, Start)
    val settingsStore = InMemorySettingsStore(settings)
    val tv = FakeTvClient(HdmiInput(2))
    val plug = FakePlugClient(initiallyOn = true)
    val enforcer = Enforcer(tv, plug, settingsStore, clock)
    val manager = GameTimeManager(
        store = InMemoryGameTimeStore(),
        clock = clock,
        zone = { ZoneOffset.UTC },
        rules = { settingsStore.current().rules },
        settings = { settingsStore.current().session },
        listener = enforcer,
    )
    val wakes = mutableListOf<Instant?>()
    val statuses = mutableListOf<SessionStatus?>()
    val loop = EnforcementLoop(
        manager, enforcer, clock, { wakes += it },
        recheckEvery = 15.seconds, onStatus = { statuses += it },
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class EnforcementLoopTest {
    private fun TestScope.startLoop(w: LoopWorld): Job = backgroundScope.launch { w.loop.run() }

    @Test
    fun `with no session the loop ends at once and cancels the wake-up`() = runTest {
        val w = LoopWorld(this)
        w.loop.run()
        assertEquals(listOf<Instant?>(null), w.wakes)
        assertNull(w.statuses.last())
    }

    @Test
    fun `a running session is warned and then locked at the right moments, with no one watching`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 10.minutes)
        w.manager.startSession(child.id, null)
        startLoop(w)
        runCurrent()
        // The OS backstop is armed for the first warning.
        assertEquals(Start.plusSeconds(5 * 60), w.wakes.last())

        advanceTimeBy(5.minutes + 1.seconds)
        assertEquals(listOf(5.minutes), w.tv.state.value.warnings)
        advanceTimeBy(4.minutes)
        assertEquals(listOf(5.minutes, 1.minutes), w.tv.state.value.warnings)
        assertEquals(HdmiInput(2), w.tv.state.value.input)

        advanceTimeBy(1.minutes + 1.seconds)
        assertEquals(HdmiInput(3), w.tv.state.value.input)
        assertTrue(w.tv.state.value.muted)
        assertEquals(SessionPhase.Expired, w.manager.currentSession()?.phase)
    }

    @Test
    fun `during a lockout, a TV the kids switched back is locked again within the recheck interval`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 1.minutes)
        w.manager.startSession(child.id, null)
        val job = startLoop(w)
        advanceTimeBy(1.minutes + 1.seconds)
        assertEquals(HdmiInput(3), w.tv.state.value.input)

        w.tv.simulateUserSwitch(HdmiInput(2))
        advanceTimeBy(16.seconds)
        assertEquals(HdmiInput(3), w.tv.state.value.input)
        assertTrue(job.isActive) // keeps going until the parent releases it
    }

    @Test
    fun `an un-muted TV is muted again`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 1.minutes)
        w.manager.startSession(child.id, null)
        startLoop(w)
        advanceTimeBy(1.minutes + 1.seconds)
        w.tv.setMuted(false)
        advanceTimeBy(16.seconds)
        assertTrue(w.tv.state.value.muted)
    }

    @Test
    fun `when the TV is already on the lockout input the loop does not switch it again`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 1.minutes)
        w.manager.startSession(child.id, null)
        startLoop(w)
        advanceTimeBy(1.minutes + 1.seconds)
        val switches = w.tv.switchCount
        advanceTimeBy(60.seconds)
        assertEquals(switches, w.tv.switchCount)
    }

    @Test
    fun `releasing the lockout ends the loop and clears the wake-up`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 1.minutes)
        w.manager.startSession(child.id, null)
        val job = startLoop(w)
        advanceTimeBy(1.minutes + 1.seconds)
        w.manager.releaseLockout()
        advanceTimeBy(16.seconds)
        assertFalse(job.isActive)
        assertNull(w.wakes.last())
        assertNull(w.statuses.last())
    }

    @Test
    fun `stopping a session ends the loop`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 30.minutes)
        w.manager.startSession(child.id, null)
        val job = startLoop(w)
        runCurrent()
        w.manager.stopSession()
        w.loop.nudge()
        runCurrent()
        assertFalse(job.isActive)
    }

    @Test
    fun `the power cut happens after its delay and a plug switched back on is cut again`() = runTest {
        val w = LoopWorld(
            this,
            AppSettings(session = SessionSettings(powerCut = PowerCutPolicy(enabled = true, delay = 2.minutes))),
        )
        val child = w.manager.addChild("Sam", 1.minutes)
        w.manager.startSession(child.id, null)
        startLoop(w)
        advanceTimeBy(1.minutes + 1.seconds)
        assertTrue(w.plug.on.value) // the delay has not passed yet
        advanceTimeBy(2.minutes)
        assertFalse(w.plug.on.value)

        w.plug.turnOn()
        advanceTimeBy(16.seconds)
        assertFalse(w.plug.on.value)
    }

    @Test
    fun `a nudge after the phone slept catches up at once`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 10.minutes)
        w.manager.startSession(child.id, null)
        startLoop(w)
        runCurrent()
        // The phone slept through the whole balance: the virtual timer never fired, but the wall clock moved on.
        w.clock.jump(11.minutes)
        w.loop.nudge()
        runCurrent()
        assertEquals(HdmiInput(3), w.tv.state.value.input)
        assertEquals(SessionPhase.Expired, w.manager.currentSession()?.phase)
    }

    @Test
    fun `an unreachable TV is reported and the loop keeps trying`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 1.minutes)
        w.manager.startSession(child.id, null)
        w.tv.unreachable = true
        val job = startLoop(w)
        advanceTimeBy(1.minutes + 1.seconds)
        assertTrue(w.enforcer.issues.value.isNotEmpty())
        assertTrue(job.isActive)

        w.tv.unreachable = false // the TV is switched on
        advanceTimeBy(16.seconds)
        assertEquals(HdmiInput(3), w.tv.state.value.input)
        assertTrue(w.enforcer.issues.value.isEmpty())
    }

    @Test
    fun `a storage error does not end enforcement`() = runTest {
        val w = LoopWorld(this)
        val child = w.manager.addChild("Sam", 10.minutes)
        w.manager.startSession(child.id, null)
        var fail = true
        val flaky = EnforcementLoop(
            w.manager, w.enforcer, w.clock, { w.wakes += it },
            onStatus = { if (fail) { fail = false; error("disk") } },
        )
        val job = backgroundScope.launch { flaky.run() }
        advanceTimeBy(6.minutes)
        assertTrue(job.isActive)
        assertEquals(listOf(5.minutes), w.tv.state.value.warnings)
    }
}
