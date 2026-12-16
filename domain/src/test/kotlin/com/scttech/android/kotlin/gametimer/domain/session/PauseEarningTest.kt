package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.InMemoryGameTimeStore
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class PauseEarningTest {
    private fun at(h: Int, min: Int = 0): Instant = LocalDateTime.of(2026, 1, 5, h, min).toInstant(ZoneOffset.UTC)

    private val store = InMemoryGameTimeStore()
    private val clock = MutableClock(at(8))
    private var manager = newManager()

    private fun newManager() = GameTimeManager(store, clock, { ZoneOffset.UTC })

    private suspend fun total(id: Long) = manager.balance(id).total

    @Test
    fun `earning stops for the length of the pause and then carries on`() = runTest {
        val sam = manager.addChild("Sam")
        manager.pauseEarning(sam.id, 2.hours)
        clock.set(at(12)) // 4 hours in the window: 5 minutes, but the first 2 hours were paused
        assertEquals(BankBalance.of(150.seconds), total(sam.id))
    }

    @Test
    fun `time earned before the pause is kept`() = runTest {
        val sam = manager.addChild("Sam")
        clock.set(at(10)) // 2 hours earned: 2.5 minutes
        manager.pauseEarning(sam.id, 1.hours)
        assertEquals(BankBalance.of(150.seconds), total(sam.id))
        clock.set(at(12)) // paused 10:00 to 11:00, then one hour of earning: 1.25 minutes
        assertEquals(BankBalance.of(225.seconds), total(sam.id))
    }

    @Test
    fun `only the punished child stops earning`() = runTest {
        val sam = manager.addChild("Sam")
        val kim = manager.addChild("Kim")
        manager.pauseEarning(sam.id, 4.hours)
        clock.set(at(12))
        assertEquals(BankBalance.EMPTY, total(sam.id))
        assertEquals(BankBalance.of(5.minutes), total(kim.id))
    }

    @Test
    fun `the summary shows the pause while it lasts and not after`() = runTest {
        val sam = manager.addChild("Sam")
        assertNull(manager.summaries().single().earningPausedUntil)
        manager.pauseEarning(sam.id, 1.hours)
        assertEquals(at(9), manager.summaries().single().earningPausedUntil)
        clock.set(at(9, 1))
        assertNull(manager.summaries().single().earningPausedUntil)
    }

    @Test
    fun `resuming ends the pause early and earning restarts from then`() = runTest {
        val sam = manager.addChild("Sam")
        manager.pauseEarning(sam.id, 2.hours)
        clock.set(at(9))
        manager.resumeEarning(sam.id)
        assertNull(manager.summaries().single().earningPausedUntil)
        clock.set(at(10)) // only 09:00 to 10:00 counts: 1.25 minutes
        assertEquals(BankBalance.of(75.seconds), total(sam.id))
    }

    @Test
    fun `resuming when nothing is paused changes nothing`() = runTest {
        val sam = manager.addChild("Sam")
        val before = manager.ledger(sam.id).size
        manager.resumeEarning(sam.id)
        assertEquals(before, manager.ledger(sam.id).size)
        manager.pauseEarning(sam.id, 1.hours)
        clock.set(at(9, 30)) // the pause is over by itself
        val entries = manager.ledger(sam.id).size
        manager.resumeEarning(sam.id)
        assertEquals(entries, manager.ledger(sam.id).size)
    }

    @Test
    fun `a new pause replaces the old one, shorter or longer`() = runTest {
        val sam = manager.addChild("Sam")
        manager.pauseEarning(sam.id, 4.hours)
        manager.pauseEarning(sam.id, 1.hours)
        assertEquals(at(9), manager.summaries().single().earningPausedUntil)
        manager.pauseEarning(sam.id, 3.hours)
        assertEquals(at(11), manager.summaries().single().earningPausedUntil)
    }

    @Test
    fun `the pause and the resume are written to the history`() = runTest {
        val sam = manager.addChild("Sam")
        manager.pauseEarning(sam.id, 90.minutes)
        clock.set(at(8, 30))
        manager.resumeEarning(sam.id)
        val entries = manager.ledger(sam.id).filter { it.type == LedgerType.PauseEarning || it.type == LedgerType.ResumeEarning }
        assertEquals(listOf(LedgerType.PauseEarning, LedgerType.ResumeEarning), entries.sortedBy { it.at }.map { it.type })
        val pause = entries.first { it.type == LedgerType.PauseEarning }
        assertEquals(at(9, 30), pause.until)
        assertEquals(0, pause.deltaUnits)
        assertNull(entries.first { it.type == LedgerType.ResumeEarning }.until)
    }

    @Test
    fun `a pause survives the app being restarted`() = runTest {
        val sam = manager.addChild("Sam")
        manager.pauseEarning(sam.id, 2.hours)
        manager = newManager() // same store, new process
        clock.set(at(12))
        assertEquals(BankBalance.of(150.seconds), total(sam.id))
    }

    @Test
    fun `pausing during a session moves the lockout earlier, because nothing is earned while playing`() = runTest {
        val sam = manager.addChild("Sam", startingBalance = 30.minutes)
        clock.set(at(10)) // earned 2.5 minutes more by now
        manager.startSession(sam.id)
        val before = checkNotNull(manager.currentStatus()).timeline.endsAt
        manager.pauseEarning(sam.id, 2.hours)
        val after = checkNotNull(manager.currentStatus()).timeline.endsAt
        assertTrue(after.isBefore(before))
        // 32.5 minutes at the full rate.
        assertEquals(at(10).plusSeconds(32 * 60 + 30), after)
    }

    private suspend inline fun <reified T : Throwable> failsWith(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return
            throw e
        }
        throw AssertionError("Expected ${T::class.simpleName}")
    }

    @Test
    fun `a pause bigger than a month, zero or negative is refused`() = runTest {
        val sam = manager.addChild("Sam")
        failsWith<IllegalArgumentException> { manager.pauseEarning(sam.id, 0.minutes) }
        failsWith<IllegalArgumentException> { manager.pauseEarning(sam.id, (-5).minutes) }
        failsWith<IllegalArgumentException> { manager.pauseEarning(sam.id, 31.days) }
        manager.pauseEarning(sam.id, 30.days) // the limit itself is fine
    }

    @Test
    fun `an unknown profile is refused`() = runTest {
        failsWith<UnknownChildException> { manager.pauseEarning(99, 1.hours) }
        failsWith<UnknownChildException> { manager.resumeEarning(99) }
    }
}
