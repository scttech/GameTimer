package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.bank.Balance
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

private fun at(h: Int, min: Int = 0, day: Int = 5): Instant =
    LocalDateTime.of(2026, 1, day, h, min).toInstant(ZoneOffset.UTC)

private class Recorder : SessionEventListener {
    val events = mutableListOf<SessionEvent>()
    override suspend fun onEvent(event: SessionEvent) {
        events += event
    }

    fun drain(): List<SessionEvent> = events.toList().also { events.clear() }
}

private inline fun <reified T : Throwable> assertFails(block: () -> Unit): T {
    try {
        block()
    } catch (e: Throwable) {
        if (e is T) return e
        throw e
    }
    throw AssertionError("Expected ${T::class.simpleName}")
}

/** Wires a manager the way the app does. [rebuild] simulates the process dying: same store, new manager. */
private suspend fun GameTimeManager.total(childId: Long) = balance(childId).total

private class Fixture(
    start: Instant,
    var settings: SessionSettings = SessionSettings(),
    var rules: BankRules = BankRules.Default,
) {
    val store = InMemoryGameTimeStore()
    val clock = MutableClock(start)
    val recorder = Recorder()
    var manager = build()

    private fun build() = GameTimeManager(store, clock, { ZoneOffset.UTC }, rules = { rules }, settings = { settings }, listener = recorder)

    fun rebuild() {
        manager = build()
    }

}

class GameTimeManagerTest {
    // Outside the 06:00-22:00 window nothing is earned, which keeps most expectations whole minutes.

    @Test
    fun `adding a child records the starting balance in the ledger`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 15.minutes)
        assertEquals(BankBalance.of(15.minutes), f.manager.total(child.id))
        val ledger = f.manager.ledger(child.id)
        assertEquals(listOf(LedgerType.StartingBalance), ledger.map { it.type })
        assertEquals(BankBalance.of(15.minutes).units, ledger.single().deltaUnits)
    }

    @Test
    fun `balance accrues lazily with no writes`() = runTest {
        val f = Fixture(at(6))
        val child = f.manager.addChild("Sam")
        f.clock.set(at(10))
        assertEquals(BankBalance.of(5.minutes), f.manager.total(child.id))
        assertEquals(1, f.manager.ledger(child.id).size) // only the starting balance
    }

    @Test
    fun `stopping early charges only the time used, with earning during play`() = runTest {
        val f = Fixture(at(10))
        val child = f.manager.addChild("Sam", 30.minutes)
        f.manager.startSession(child.id)
        f.clock.advanceBy(10.minutes)
        f.manager.stopSession()
        // 10 min of play costs 48 units/ms and earns 1: net -47 per ms.
        val expected = 30 * 60_000L * 48 - 47 * 10 * 60_000L
        assertEquals(expected, f.manager.total(child.id).units)
        assertNull(f.manager.currentSession())
        val session = f.manager.ledger(child.id).first()
        assertEquals(LedgerType.Session, session.type)
        assertEquals(10 * 60_000L, session.playedMillis)
    }

    @Test
    fun `cannot start without enough balance or while another session is live`() = runTest {
        val f = Fixture(at(23))
        val sam = f.manager.addChild("Sam", 10.minutes)
        val kim = f.manager.addChild("Kim", 10.minutes)
        assertFails<InsufficientBalanceException> { f.manager.startSession(sam.id, 11.minutes) }
        val empty = f.manager.addChild("Zed")
        assertFails<InsufficientBalanceException> { f.manager.startSession(empty.id) }
        f.manager.startSession(sam.id)
        assertFails<SessionAlreadyActiveException> { f.manager.startSession(kim.id) }
        assertFails<UnknownChildException> { f.manager.startSession(999) }
    }

    @Test
    fun `warnings and expiry fire at 5 min, 1 min and 0 of balance`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        val session = f.manager.startSession(child.id)

        f.clock.set(at(23, 4))
        f.manager.reconcile()
        assertTrue(f.recorder.drain().isEmpty())
        assertEquals(at(23, 5), f.manager.nextWake())

        f.clock.set(at(23, 5))
        f.manager.reconcile()
        assertEquals(
            listOf<SessionEvent>(SessionEvent.Warning(session.id, child.id, at(23, 5), 5.minutes, child.name)),
            f.recorder.drain(),
        )
        f.clock.set(at(23, 9))
        f.manager.reconcile()
        assertEquals(
            listOf<SessionEvent>(SessionEvent.Warning(session.id, child.id, at(23, 9), 1.minutes, child.name)),
            f.recorder.drain(),
        )
        f.clock.set(at(23, 10))
        f.manager.reconcile()
        assertEquals(listOf<SessionEvent>(SessionEvent.Expired(session.id, child.id, at(23, 10))), f.recorder.drain())
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
        assertEquals(BankBalance.EMPTY, f.manager.total(child.id))

        // Idempotent: nothing more happens, and nothing is left to wake for.
        f.clock.set(at(23, 20))
        f.manager.reconcile()
        assertTrue(f.recorder.drain().isEmpty())
        assertNull(f.manager.nextWake())
    }

    @Test
    fun `earning during a session delays expiry`() = runTest {
        val f = Fixture(at(10))
        val child = f.manager.addChild("Sam", 10.minutes)
        val session = f.manager.startSession(child.id)
        // Falls at 47 units/ms: ceil(28_800_000 / 47) = 612_766 ms, a little over 10 minutes.
        val expiry = at(10).plusMillis(612_766)
        f.clock.set(expiry.minusMillis(1))
        f.manager.reconcile()
        assertTrue(f.recorder.drain().none { it is SessionEvent.Expired })
        f.clock.set(expiry)
        f.manager.reconcile()
        assertTrue(f.recorder.drain().contains(SessionEvent.Expired(session.id, child.id, expiry)))
        assertEquals(BankBalance.EMPTY, f.manager.total(child.id))
    }

    @Test
    fun `a phone that was off through the whole countdown reports every milestone in order`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 45))
        f.manager.reconcile()
        val events = f.recorder.drain()
        assertEquals(listOf(at(23, 5), at(23, 9), at(23, 10)), events.map { it.scheduledAt })
        assertTrue(events[0] is SessionEvent.Warning && events[2] is SessionEvent.Expired)
        assertEquals(BankBalance.EMPTY, f.manager.total(child.id))
    }

    @Test
    fun `a requested duration ends the session and locks even with balance left`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 30.minutes)
        f.manager.startSession(child.id, 10.minutes)
        f.clock.set(at(23, 10))
        f.manager.reconcile()
        val events = f.recorder.drain()
        assertEquals(listOf(at(23, 5), at(23, 9), at(23, 10)), events.map { it.scheduledAt })
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
        assertEquals(BankBalance.of(20.minutes), f.manager.total(child.id))
    }

    @Test
    fun `starting with under 5 minutes skips the warnings that are already behind`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 3.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 3))
        f.manager.reconcile()
        // The 5 minute warning is skipped, but the 1 minute warning (at 23:02) is still ahead.
        val events = f.recorder.drain()
        assertEquals(listOf(at(23, 2), at(23, 3)), events.map { it.scheduledAt })
        assertEquals(1.minutes, (events.first() as SessionEvent.Warning).remaining)
    }

    @Test
    fun `process death mid-session loses nothing`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 4))
        f.rebuild() // the old manager and everything in memory is gone
        assertEquals(BankBalance.of(6.minutes), f.manager.total(child.id))
        f.clock.set(at(23, 6))
        f.manager.reconcile()
        assertEquals(1, f.recorder.drain().size) // the 5 minute warning, exactly once
        f.rebuild()
        f.manager.reconcile()
        assertTrue(f.recorder.drain().isEmpty()) // not repeated after another restart
        f.manager.stopSession()
        assertEquals(BankBalance.of(4.minutes), f.manager.total(child.id))
    }

    @Test
    fun `process death after expiry keeps the lockout and reports it once`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 30))
        f.rebuild()
        assertEquals(SessionPhase.Running, f.manager.currentSession()?.phase) // not yet noticed
        f.manager.reconcile()
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
        assertTrue(f.recorder.drain().any { it is SessionEvent.Expired })
        f.rebuild()
        f.manager.reconcile()
        assertTrue(f.recorder.drain().isEmpty())
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
    }

    @Test
    fun `balance is correct even before an expired session is reconciled`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 30.minutes)
        f.manager.startSession(child.id, 10.minutes)
        f.clock.set(at(23, 40))
        // Played 10 of the 40 minutes, so 20 are left, and playing must not continue past the end.
        assertEquals(BankBalance.of(20.minutes), f.manager.total(child.id))
    }

    @Test
    fun `releasing the lockout ends the session`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 10))
        f.manager.reconcile()
        f.manager.releaseLockout()
        assertNull(f.manager.currentSession())
        f.manager.releaseLockout() // harmless when nothing is locked
        assertFails<NoActiveSessionException> { f.manager.stopSession() }
    }

    @Test
    fun `starting a new session after time is added clears the old lockout`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 10))
        f.manager.reconcile()
        f.manager.adjust(child.id, 10.minutes, "bonus")
        val next = f.manager.startSession(child.id)
        assertEquals(next, f.manager.currentSession())
        assertEquals(SessionPhase.Running, next.phase)
    }

    @Test
    fun `stopping while locked releases the lockout`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 10))
        f.manager.reconcile()
        assertEquals(SessionPhase.Ended, f.manager.stopSession().phase)
        assertNull(f.manager.currentSession())
    }

    @Test
    fun `extending a session adds time and moves the phase back`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        val session = f.manager.startSession(child.id)
        f.clock.set(at(23, 6))
        f.manager.reconcile()
        assertEquals(SessionPhase.FirstWarning, f.manager.currentSession()?.phase)
        f.recorder.drain()

        f.manager.extend(10.minutes)
        assertEquals(SessionPhase.Running, f.manager.currentSession()?.phase)
        assertEquals(BankBalance.of(14.minutes), f.manager.total(child.id))
        assertEquals(at(23, 15), f.manager.nextWake()) // balance falls to 5 min at 23:15

        f.clock.set(at(23, 30))
        f.manager.reconcile()
        val events = f.recorder.drain()
        assertEquals(listOf(at(23, 15), at(23, 19), at(23, 20)), events.map { it.scheduledAt })
        assertEquals(session.id, events.first().sessionId)
        assertEquals(LedgerType.Extension, f.manager.ledger(child.id).first { it.type == LedgerType.Extension }.type)
    }

    @Test
    fun `extending lengthens a requested duration`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 30.minutes)
        f.manager.startSession(child.id, 10.minutes)
        f.manager.extend(5.minutes)
        assertEquals(15.minutes, f.manager.currentSession()?.requestedDuration)
        f.clock.set(at(23, 15))
        f.manager.reconcile()
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
        assertFails<NoActiveSessionException> { f.manager.extend(5.minutes) }
    }

    @Test
    fun `manual adjustments are clamped to the cap and floor and ledgered as they happened`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 50.minutes)
        f.manager.adjust(child.id, 30.minutes)
        assertEquals(BankBalance.of(60.minutes), f.manager.total(child.id))
        assertEquals(BankBalance.of(10.minutes).units, f.manager.ledger(child.id).first().deltaUnits)
        f.manager.adjust(child.id, (-90).minutes, "reset")
        assertEquals(BankBalance.EMPTY, f.manager.total(child.id))
        assertEquals("reset", f.manager.ledger(child.id).first().note)
        assertFails<IllegalArgumentException> { f.manager.adjust(child.id, Duration.ZERO) }
    }

    @Test
    fun `removing time during a session can trigger the next milestone`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 30.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 1))
        f.manager.adjust(child.id, (-26).minutes) // 29 -> 3 minutes left
        assertEquals(1, f.recorder.drain().size) // the 5 minute warning is now due
        assertEquals(SessionPhase.FirstWarning, f.manager.currentSession()?.phase)
    }

    @Test
    fun `sessions only touch their own child`() = runTest {
        val f = Fixture(at(23))
        val sam = f.manager.addChild("Sam", 10.minutes)
        val kim = f.manager.addChild("Kim", 20.minutes)
        f.manager.startSession(sam.id)
        f.clock.set(at(23, 5))
        assertEquals(BankBalance.of(5.minutes), f.manager.total(sam.id))
        assertEquals(BankBalance.of(20.minutes), f.manager.total(kim.id))
    }

    @Test
    fun `ledger deltas add up to the balance`() = runTest {
        val f = Fixture(at(5))
        val child = f.manager.addChild("Sam", 20.minutes)
        f.clock.set(at(7))
        f.manager.adjust(child.id, 5.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(7, 20))
        f.manager.extend(2.minutes)
        f.clock.set(at(7, 30))
        f.manager.stopSession()
        f.clock.set(at(9))
        f.manager.adjust(child.id, (-1).minutes)
        val total = f.manager.ledger(child.id).sumOf { it.deltaUnits }
        assertEquals(total, f.manager.total(child.id).units)
    }

    @Test
    fun `the power cut fires after the configured delay only when enabled`() = runTest {
        val f = Fixture(at(23), SessionSettings(powerCut = PowerCutPolicy(enabled = true, delay = 5.minutes)))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.clock.set(at(23, 12))
        f.manager.reconcile()
        assertTrue(f.recorder.drain().none { it is SessionEvent.PowerCutDue })
        assertEquals(at(23, 15), f.manager.nextWake())
        f.clock.set(at(23, 15))
        f.manager.reconcile()
        assertEquals(listOf(at(23, 15)), f.recorder.drain().map { it.scheduledAt })
        assertEquals(SessionPhase.PowerCut, f.manager.currentSession()?.phase)
        assertTrue(SessionPhase.PowerCut.isLocked) // the lockout is still enforced
    }

    @Test
    fun `a zero delay power cut fires together with expiry, and disabled never fires`() = runTest {
        val on = Fixture(at(23), SessionSettings(powerCut = PowerCutPolicy(enabled = true)))
        val a = on.manager.addChild("Sam", 10.minutes)
        on.manager.startSession(a.id)
        on.clock.set(at(23, 10))
        on.manager.reconcile()
        assertTrue(on.recorder.drain().last() is SessionEvent.PowerCutDue)

        val off = Fixture(at(23))
        val b = off.manager.addChild("Sam", 10.minutes)
        off.manager.startSession(b.id)
        off.clock.set(at(23, 59))
        off.manager.reconcile()
        assertTrue(off.recorder.drain().none { it is SessionEvent.PowerCutDue })
    }

    @Test
    fun `free play can use the whole bank, and locks only when it is empty`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 30.minutes)
        f.manager.startSession(child.id, duration = null)
        f.clock.set(at(23, 29))
        f.manager.reconcile()
        assertEquals(SessionPhase.FinalWarning, f.manager.currentSession()?.phase)
        f.clock.set(at(23, 30))
        f.manager.reconcile()
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
        assertEquals(Balance.EMPTY, f.manager.balance(child.id))
    }

    @Test
    fun `bonus is granted separately, capped by the bonus cap, and ledgered`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.adjust(child.id, 30.minutes, "birthday", BankPool.Bonus)
        assertEquals(Balance(BankBalance.of(10.minutes), BankBalance.of(30.minutes)), f.manager.balance(child.id))
        f.manager.adjust(child.id, 50.minutes, pool = BankPool.Bonus) // only 30 fit under the 60 minute bonus cap
        assertEquals(BankBalance.of(60.minutes), f.manager.balance(child.id).bonus)
        val entry = f.manager.ledger(child.id).first()
        assertEquals(LedgerType.Bonus, entry.type)
        assertEquals(BankBalance.of(30.minutes).units, entry.deltaUnits)
        f.manager.adjust(child.id, (-20).minutes, pool = BankPool.Bonus)
        assertEquals(BankBalance.of(40.minutes), f.manager.balance(child.id).bonus)
    }

    @Test
    fun `sessions use earned time first and keep the bonus for later`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.adjust(child.id, 10.minutes, pool = BankPool.Bonus)
        val session = f.manager.startSession(child.id)
        f.clock.set(at(23, 10))
        assertEquals(Balance(BankBalance.EMPTY, BankBalance.of(10.minutes)), f.manager.balance(child.id))
        f.manager.reconcile()
        assertEquals(SessionPhase.Running, f.manager.currentSession()?.phase) // bonus keeps the session going
        f.clock.set(at(23, 20))
        f.manager.reconcile()
        assertEquals(SessionPhase.Expired, f.manager.currentSession()?.phase)
        assertEquals(session.id, f.recorder.drain().last().sessionId)
        assertEquals(Balance.EMPTY, f.manager.balance(child.id))
    }

    @Test
    fun `extending a session comes from the bonus pool`() = runTest {
        val f = Fixture(at(23))
        val child = f.manager.addChild("Sam", 10.minutes)
        f.manager.startSession(child.id)
        f.manager.extend(5.minutes)
        assertEquals(Balance(BankBalance.of(10.minutes), BankBalance.of(5.minutes)), f.manager.balance(child.id))
    }

    @Test
    fun `the caps are configurable and a lowered cap never discards banked time`() = runTest {
        val f = Fixture(at(23), rules = BankRules(cap = 90.minutes, bonusCap = 15.minutes))
        val child = f.manager.addChild("Sam", 80.minutes)
        f.manager.adjust(child.id, 30.minutes, pool = BankPool.Bonus)
        assertEquals(BankBalance.of(15.minutes), f.manager.balance(child.id).bonus)

        f.rules = BankRules(cap = 60.minutes, bonusCap = 15.minutes) // the parent lowers the cap
        f.clock.set(at(23, 30))
        assertEquals(BankBalance.of(80.minutes), f.manager.balance(child.id).earned)
        f.manager.adjust(child.id, 10.minutes) // cannot grow past the lowered cap, so nothing changes
        assertEquals(BankBalance.of(80.minutes), f.manager.balance(child.id).earned)
        f.manager.adjust(child.id, (-30).minutes)
        assertEquals(BankBalance.of(50.minutes), f.manager.balance(child.id).earned)
    }

    @Test
    fun `a starting balance above the cap is rejected`() = runTest {
        val f = Fixture(at(23))
        assertFails<IllegalArgumentException> { f.manager.addChild("Sam", 61.minutes) }
        assertEquals(emptyList<Any>(), f.manager.children())
    }
}
