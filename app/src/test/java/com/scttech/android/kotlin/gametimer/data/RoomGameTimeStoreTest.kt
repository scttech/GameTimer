package com.scttech.android.kotlin.gametimer.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scttech.android.kotlin.gametimer.domain.MutableClock
import com.scttech.android.kotlin.gametimer.domain.bank.Balance
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import com.scttech.android.kotlin.gametimer.domain.session.GameTimeManager
import com.scttech.android.kotlin.gametimer.domain.session.SessionEvent
import com.scttech.android.kotlin.gametimer.domain.session.SessionEventListener
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.minutes

private suspend fun GameTimeManager.total(childId: Long) = balance(childId).total

/** The same lifecycle the domain tests run against the fake store, here against real Room (in memory). */
@RunWith(RobolectricTestRunner::class)
class RoomGameTimeStoreTest {
    private lateinit var database: GameTimeDatabase
    private lateinit var store: RoomGameTimeStore
    private val clock = MutableClock(Instant.parse("2026-01-05T23:00:00Z"))
    private val events = mutableListOf<SessionEvent>()

    private fun newManager() = GameTimeManager(
        store,
        clock,
        { ZoneOffset.UTC },
        listener = SessionEventListener { events += it },
    )

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GameTimeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomGameTimeStore(database)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun `full session lifecycle survives a restart`() = runTest {
        var manager = newManager()
        val child = manager.addChild("Sam", 10.minutes)
        manager.startSession(child.id)

        clock.set(Instant.parse("2026-01-05T23:06:00Z"))
        manager = newManager() // process death: nothing in memory carries over
        manager.reconcile()
        assertEquals(1, events.size) // the 5 minute warning
        assertEquals(BankBalance.of(4.minutes), manager.total(child.id))

        clock.set(Instant.parse("2026-01-05T23:30:00Z"))
        manager = newManager()
        manager.reconcile()
        assertTrue(events.last() is SessionEvent.Expired)
        assertEquals(SessionPhase.Expired, manager.currentSession()?.phase)
        assertEquals(BankBalance.EMPTY, manager.total(child.id))

        manager.releaseLockout()
        assertNull(manager.currentSession())
    }

    @Test
    fun `ledger and optional fields round trip, newest first`() = runTest {
        val manager = newManager()
        val child = manager.addChild("Kim", 20.minutes)
        manager.startSession(child.id, 5.minutes)
        clock.advanceBy(5.minutes)
        manager.reconcile()
        clock.advanceBy(1.minutes)
        manager.adjust(child.id, 3.minutes, "bonus")

        val ledger = manager.ledger(child.id)
        assertEquals(listOf(LedgerType.Adjustment, LedgerType.Session, LedgerType.StartingBalance), ledger.map { it.type })
        assertEquals("bonus", ledger.first().note)
        assertEquals(5 * 60_000L, ledger[1].playedMillis)
        assertNull(ledger.last().playedMillis)
        assertEquals(5.minutes, store.currentSession()?.requestedDuration)
        assertEquals(listOf("Kim"), manager.children().map { it.name })
        assertEquals(ledger.sumOf { it.deltaUnits }, manager.total(child.id).units)
    }

    @Test
    fun `both pools are stored`() = runTest {
        val manager = newManager()
        val child = manager.addChild("Sam", 10.minutes)
        manager.adjust(child.id, 25.minutes, pool = BankPool.Bonus)
        val restarted = newManager()
        assertEquals(Balance(BankBalance.of(10.minutes), BankBalance.of(25.minutes)), restarted.balance(child.id))
    }

    @Test
    fun `a failed command rolls back`() = runTest {
        val manager = newManager()
        val child = manager.addChild("Sam", 10.minutes)
        val failure = runCatching { manager.startSession(child.id, 11.minutes) }.exceptionOrNull()
        assertTrue(failure is com.scttech.android.kotlin.gametimer.domain.session.InsufficientBalanceException)
        assertNull(manager.currentSession())
        assertEquals(1, manager.ledger(child.id).size)
    }

    @Test
    fun `a pause and its history entries survive in Room`() = runTest {
        val manager = newManager()
        val sam = manager.addChild("Sam")
        manager.pauseEarning(sam.id, 90.minutes)
        val until = clock.instant().plusSeconds(90 * 60)
        assertEquals(until, checkNotNull(store.bank(sam.id)).earningPausedUntil)
        assertEquals(until, manager.summaries().single().earningPausedUntil)
        assertEquals(until, manager.ledger(sam.id).first { it.type == LedgerType.PauseEarning }.until)
        manager.resumeEarning(sam.id)
        assertNull(checkNotNull(store.bank(sam.id)).earningPausedUntil)
        assertTrue(manager.ledger(sam.id).any { it.type == LedgerType.ResumeEarning })
    }
}
