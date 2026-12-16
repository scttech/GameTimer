package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.device.Enforcer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Clock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Asks the operating system to wake the app at [Instant], as a backstop in case the process is frozen or killed. */
fun interface WakeScheduler {
    /** Replaces any earlier wake-up. A null [at] cancels it. */
    fun scheduleWake(at: Instant?)
}

/**
 * Keeps a session honest while the app is in the background. It does no device work of its own: every pass
 * reconciles against the clock (which delivers warnings, the lockout and the power cut through the manager's
 * listener) and, while a lockout is active, has the [Enforcer] put right anything the kids changed.
 *
 * It sleeps until the next milestone, or [recheckEvery] while locked, and wakes early on [nudge] (the alarm
 * backstop uses that after the phone was asleep). Time is read from the persisted state and the clock only, so a
 * late wake-up is harmless. It ends when no live or locked session remains, and it never dies on an error.
 */
class EnforcementLoop(
    private val manager: GameTimeManager,
    private val enforcer: Enforcer,
    private val clock: Clock,
    private val scheduler: WakeScheduler,
    private val recheckEvery: Duration = 15.seconds,
    private val retryAfterError: Duration = 5.seconds,
    /** Called with the session's state after each pass, for the notification. Null when the loop is finished. */
    private val onStatus: (SessionStatus?) -> Unit = {},
) {
    private val nudges = Channel<Unit>(Channel.CONFLATED)

    /** Wakes the loop now, if it is sleeping. */
    fun nudge() {
        nudges.trySend(Unit)
    }

    /** Runs until there is nothing left to enforce. */
    suspend fun run() {
        while (true) {
            val wait = try {
                step()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                retryAfterError // a storage hiccup must not end enforcement
            } ?: return
            withTimeoutOrNull(wait) { nudges.receive() }
        }
    }

    /** One pass. Returns how long to sleep, or null when there is nothing left to enforce. */
    internal suspend fun step(): Duration? {
        manager.reconcile()
        val status = manager.currentStatus()
        onStatus(status)
        val session = status?.session
        if (session == null || session.phase == SessionPhase.Ended) {
            scheduler.scheduleWake(null)
            return null
        }
        if (session.phase.isLocked) enforcer.maintain(session)

        val wake = manager.nextWake()
        scheduler.scheduleWake(wake)
        val untilWake = wake?.let { (it.toEpochMilli() - clock.instant().toEpochMilli()).coerceAtLeast(0).milliseconds }
        return when {
            session.phase.isLocked -> minOf(untilWake ?: recheckEvery, recheckEvery)
            else -> untilWake ?: recheckEvery
        }
    }
}
