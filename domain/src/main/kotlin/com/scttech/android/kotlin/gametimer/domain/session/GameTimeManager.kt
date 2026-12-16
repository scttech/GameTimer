package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.bank.Balance
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankPool
import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.bank.BankState
import com.scttech.android.kotlin.gametimer.domain.bank.Child
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import com.scttech.android.kotlin.gametimer.domain.bank.advance
import com.scttech.android.kotlin.gametimer.domain.store.GameTimeStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * Children, balances, the ledger and the session lifecycle.
 *
 * Everything is derived from timestamps in the [store], so a new instance after process death behaves
 * exactly like the old one. Every mutating call first runs [reconcile]-style catch-up, so a session that
 * ran out while the app was away is expired (and its events sent to [listener]) before anything else happens.
 *
 * Only one session can be live at a time: there is a single console. A locked session (time is up) stays
 * current until the parent releases it or starts a new session.
 *
 * [rules] and [settings] are providers so the caps, the earning window and the warning and power cut settings
 * can change while the app runs.
 */
class GameTimeManager(
    private val store: GameTimeStore,
    private val clock: Clock,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val rules: suspend () -> BankRules = { BankRules.Default },
    private val settings: suspend () -> SessionSettings = { SessionSettings() },
    private val listener: SessionEventListener = SessionEventListener.None,
) {
    private fun now(): Instant = clock.instant().truncatedTo(ChronoUnit.MILLIS)

    // ---- Queries (never write)

    suspend fun children(): List<Child> = store.children()

    /** The session that is running or locked, or null when idle. */
    suspend fun currentSession(): Session? = store.currentSession()

    suspend fun ledger(childId: Long): List<LedgerEntry> = store.ledger(childId)

    /** The balance right now, including lazy earning and, if this child is playing, the time played. */
    suspend fun balance(childId: Long): Balance = store.transaction {
        val bank = store.bank(childId) ?: throw UnknownChildException(childId)
        val session = store.currentSession()
        val now = now()
        if (session != null && session.childId == childId && session.phase.isLive) {
            // Do not play past the end of the session even if nobody has reconciled it yet.
            val playUntil = minOf(now, timelineOf(session, bank).endsAt)
            val afterPlay = advance(bank.balance, bank.lastUpdated, playUntil, true, zone(), rules(), bank.earningPausedUntil)
            advance(afterPlay, playUntil, now, false, zone(), rules(), bank.earningPausedUntil)
        } else {
            advance(bank.balance, bank.lastUpdated, now, false, zone(), rules(), bank.earningPausedUntil)
        }
    }

    /**
     * The next instant at which [reconcile] will have something to do (for alarm scheduling), or null.
     * Call [reconcile] first so past milestones are not pending.
     */
    suspend fun nextWake(): Instant? = store.transaction {
        val session = store.currentSession() ?: return@transaction null
        val bank = store.bank(session.childId) ?: return@transaction null
        val timeline = timelineOf(session, bank)
        val now = now()
        listOfNotNull(timeline.firstWarningAt, timeline.finalWarningAt, timeline.endsAt, timeline.powerCutAt)
            .filter { it.isAfter(now) }
            .minOrNull()
    }

    /** Every child with their balance right now. */
    suspend fun summaries(): List<ChildSummary> {
        val now = now()
        return store.children().map { child ->
            val pausedUntil = store.bank(child.id)?.earningPausedUntil?.takeIf { it.isAfter(now) }
            ChildSummary(child, balance(child.id), pausedUntil)
        }
    }

    /** The current session with its milestones, or null when idle. */
    suspend fun currentStatus(): SessionStatus? = store.transaction {
        val session = store.currentSession() ?: return@transaction null
        val bank = store.bank(session.childId) ?: return@transaction null
        SessionStatus(session, timelineOf(session, bank), now())
    }

    // ---- Commands

    suspend fun addChild(name: String, startingBalance: Duration = Duration.ZERO): Child = mutate { now, _ ->
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Name cannot be blank" }
        require(!startingBalance.isNegative() && startingBalance <= rules().cap) {
            "Starting balance must be within 0..cap"
        }
        val balance = BankBalance.of(startingBalance)
        val child = store.insertChild(trimmed, balance)
        store.saveBank(child.id, BankState(Balance(earned = balance), now))
        store.appendLedger(
            LedgerEntry(
                childId = child.id,
                at = now,
                type = LedgerType.StartingBalance,
                deltaUnits = balance.units,
                balanceAfter = balance,
            ),
        )
        child
    }

    suspend fun renameChild(childId: Long, name: String): Child = mutate { _, _ ->
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "Name cannot be blank" }
        val child = store.child(childId) ?: throw UnknownChildException(childId)
        child.copy(name = trimmed).also { store.updateChild(it) }
    }

    /** Deletes a profile, its balance and its history. Refused while that child has a running or locked session. */
    suspend fun deleteChild(childId: Long) = mutate { _, _ ->
        store.child(childId) ?: throw UnknownChildException(childId)
        if (store.currentSession()?.childId == childId) throw SessionAlreadyActiveException()
        store.deleteChild(childId)
    }

    /** Catches up with the clock: expires sessions, moves phases and sends any due events. */
    suspend fun reconcile() = mutate { _, _ -> }

    /**
     * Starts a session for [childId]. [duration] is the requested play time, with warnings and a lockout when it
     * runs out, or null for free play, which can use everything in the bank. Starting also ends a lockout left
     * over from a previous session.
     */
    suspend fun startSession(childId: Long, duration: Duration? = null): Session = mutate { now, _ ->
        require(duration == null || duration.isPositive()) { "Duration must be positive" }
        store.child(childId) ?: throw UnknownChildException(childId)
        val current = store.currentSession()
        if (current != null && current.phase.isLive) throw SessionAlreadyActiveException()

        val bank = settle(childId, now, playing = false)
        val available = bank.balance.total.duration
        if (bank.balance.isEmpty || (duration != null && duration > available)) {
            throw InsufficientBalanceException(available, duration)
        }

        if (current != null) store.updateSession(current.copy(phase = SessionPhase.Ended, endedAt = now))
        store.insertSession(Session(childId = childId, startedAt = now, requestedDuration = duration))
    }

    /** Stops the current session, charging only the time used. If it is locked, this releases the lockout. */
    suspend fun stopSession(): Session = mutate { now, _ ->
        val session = store.currentSession() ?: throw NoActiveSessionException()
        if (session.phase.isLive) settle(session.childId, now, playing = true)
        session.copy(phase = SessionPhase.Ended, endedAt = now).also { store.updateSession(it) }
    }

    /** Ends the lockout (and its session). Does nothing if no lockout is active. */
    suspend fun releaseLockout() = mutate { now, _ ->
        val session = store.currentSession()
        if (session != null && session.phase.isLocked) {
            store.updateSession(session.copy(phase = SessionPhase.Ended, endedAt = now))
        }
    }

    /**
     * Adds [extra] to the child's bonus pool (within the bonus cap) and to the live session's requested duration
     * (if it has one).
     */
    suspend fun extend(extra: Duration): Session = mutate { now, events ->
        require(extra.isPositive()) { "Extra time must be positive" }
        val session = store.currentSession()?.takeIf { it.phase.isLive } ?: throw NoActiveSessionException()
        adjustAt(session.childId, extra, now, LedgerType.Extension, BankPool.Bonus, note = null)
        store.updateSession(session.copy(requestedDuration = session.requestedDuration?.plus(extra)))
        events += reconcileAt(now) // the phase may move back to Running now there is more time
        checkNotNull(store.currentSession())
    }

    /**
     * Manually adds (positive) or removes (negative) time in [pool]. The pool stays within `[0, cap]` (`bonusCap`
     * for bonus); a pool that is already above a lowered cap is kept but cannot grow. The ledger records the
     * change that actually happened. During this child's session the change takes effect from now.
     */
    suspend fun adjust(
        childId: Long,
        delta: Duration,
        note: String? = null,
        pool: BankPool = BankPool.Earned,
    ): BankState = mutate { now, events ->
        require(delta != Duration.ZERO) { "Adjustment cannot be zero" }
        store.child(childId) ?: throw UnknownChildException(childId)
        val type = if (pool == BankPool.Bonus) LedgerType.Bonus else LedgerType.Adjustment
        adjustAt(childId, delta, now, type, pool, note?.trim()?.ifEmpty { null }).also {
            events += reconcileAt(now)
        }
    }

    /**
     * Stops [childId] from earning for [duration] from now, for example as a consequence for behaviour. Time
     * already earned is kept, and play still spends it. Replaces a pause already in effect (a longer or shorter
     * one both work). During this child's session the lockout moves earlier, because nothing is earned while
     * playing either.
     */
    suspend fun pauseEarning(childId: Long, duration: Duration): BankState = mutate { now, events ->
        require(duration.isPositive()) { "The pause must be positive" }
        require(duration <= MAX_PAUSE) { "The pause cannot be longer than $MAX_PAUSE" }
        store.child(childId) ?: throw UnknownChildException(childId)
        val until = now + duration
        changePause(childId, now, until, LedgerType.PauseEarning).also { events += reconcileAt(now) }
    }

    /** Ends a pause early. Does nothing if earning is not paused. */
    suspend fun resumeEarning(childId: Long): BankState = mutate { now, events ->
        store.child(childId) ?: throw UnknownChildException(childId)
        val bank = store.bank(childId) ?: throw UnknownChildException(childId)
        if (bank.earningPausedUntil?.isAfter(now) != true) return@mutate bank
        changePause(childId, now, null, LedgerType.ResumeEarning).also { events += reconcileAt(now) }
    }

    // ---- Internals (run inside a transaction)

    /** Settles the bank up to [now] (so earlier earning is credited under the old pause), then sets the new one. */
    private suspend fun changePause(childId: Long, now: Instant, until: Instant?, type: LedgerType): BankState {
        val session = store.currentSession()
        val playing = session != null && session.childId == childId && session.phase.isLive
        val settled = settle(childId, now, playing)
        val state = settled.copy(earningPausedUntil = until)
        store.saveBank(childId, state)
        store.appendLedger(
            LedgerEntry(
                childId = childId,
                at = now,
                type = type,
                deltaUnits = 0,
                balanceAfter = state.balance.total,
                until = until,
            ),
        )
        return state
    }


    private suspend fun <T> mutate(block: suspend (Instant, MutableList<SessionEvent>) -> T): T {
        val events = mutableListOf<SessionEvent>()
        val result = store.transaction {
            val now = now()
            events += reconcileAt(now)
            block(now, events)
        }
        // Delivered after commit. If we die before this, state is still correct; only the toast is lost.
        events.forEach { listener.onEvent(it) }
        return result
    }

    private suspend fun timelineOf(session: Session, bank: BankState) =
        sessionTimeline(session, bank, zone(), rules(), settings())

    /** Moves the current session's phase to what [now] dictates, settling the bank if time just ran out. */
    private suspend fun reconcileAt(now: Instant): List<SessionEvent> {
        val session = store.currentSession() ?: return emptyList()
        val bank = store.bank(session.childId) ?: throw UnknownChildException(session.childId)
        val timeline = timelineOf(session, bank)
        val phase = timeline.phaseAt(now)
        val warnings = settings()
        val childName = store.children().firstOrNull { it.id == session.childId }?.name

        val events = buildList {
            fun milestone(reached: SessionPhase, at: Instant?, event: (Instant) -> SessionEvent) {
                if (at != null && reached > session.phase && reached <= phase) add(event(at))
            }
            milestone(SessionPhase.FirstWarning, timeline.firstWarningAt) {
                SessionEvent.Warning(session.id, session.childId, it, warnings.firstWarning, childName)
            }
            milestone(SessionPhase.FinalWarning, timeline.finalWarningAt) {
                SessionEvent.Warning(session.id, session.childId, it, warnings.finalWarning, childName)
            }
            milestone(SessionPhase.Expired, timeline.endsAt) { SessionEvent.Expired(session.id, session.childId, it) }
            milestone(SessionPhase.PowerCut, timeline.powerCutAt) {
                SessionEvent.PowerCutDue(session.id, session.childId, it)
            }
        }

        var updated = session.copy(phase = phase)
        if (session.phase.isLive && phase.isLocked) {
            settle(session.childId, timeline.endsAt, playing = true)
            updated = updated.copy(expiredAt = timeline.endsAt)
        }
        if (updated != session) store.updateSession(updated)
        return events
    }

    /** Brings the stored bank up to [to] and records the change in the ledger. */
    private suspend fun settle(childId: Long, to: Instant, playing: Boolean): BankState {
        val bank = store.bank(childId) ?: throw UnknownChildException(childId)
        if (!to.isAfter(bank.lastUpdated)) return bank

        val after = advance(bank.balance, bank.lastUpdated, to, playing, zone(), rules(), bank.earningPausedUntil)
        val state = BankState(after, to, bank.earningPausedUntil)
        store.saveBank(childId, state)

        val delta = after.total.units - bank.balance.total.units
        if (playing || delta != 0L) {
            store.appendLedger(
                LedgerEntry(
                    childId = childId,
                    at = to,
                    type = if (playing) LedgerType.Session else LedgerType.Earning,
                    deltaUnits = delta,
                    balanceAfter = after.total,
                    playedMillis = if (playing) to.toEpochMilli() - bank.lastUpdated.toEpochMilli() else null,
                ),
            )
        }
        return state
    }

    private suspend fun adjustAt(
        childId: Long,
        delta: Duration,
        now: Instant,
        type: LedgerType,
        pool: BankPool,
        note: String?,
    ): BankState {
        val session = store.currentSession()
        val playing = session != null && session.childId == childId && session.phase.isLive
        val settled = settle(childId, now, playing)

        val change = delta.inWholeMilliseconds * BankBalance.UNITS_PER_MILLI
        val balance = settled.balance
        val newBalance = when (pool) {
            BankPool.Earned -> balance.copy(earned = BankBalance(clampPool(balance.earned.units, change, rules().capUnits)))
            BankPool.Bonus -> balance.copy(bonus = BankBalance(clampPool(balance.bonus.units, change, rules().bonusCapUnits)))
        }
        val state = settled.copy(balance = newBalance)
        store.saveBank(childId, state)
        val actual = newBalance.total.units - balance.total.units
        if (actual != 0L) {
            store.appendLedger(
                LedgerEntry(
                    childId = childId,
                    at = now,
                    type = type,
                    deltaUnits = actual,
                    balanceAfter = newBalance.total,
                    note = note,
                ),
            )
        }
        return state
    }

    /** Applies [change] to a pool, within `[0, cap]`, but never cuts a pool that is already above the cap. */
    private fun clampPool(current: Long, change: Long, cap: Long): Long =
        (current + change).coerceIn(0L, maxOf(cap, current))
}

/** The longest pause that can be set; a longer one is almost certainly a mistake. */
val MAX_PAUSE: Duration = 30.days

/** [earningPausedUntil] is set only while a pause is still in effect. */
data class ChildSummary(val child: Child, val balance: Balance, val earningPausedUntil: Instant? = null)

/** A snapshot of the current session at [now], for display. */
data class SessionStatus(val session: Session, val timeline: SessionTimeline, val now: Instant)
