package com.scttech.android.kotlin.gametimer.domain.session

import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankRules
import com.scttech.android.kotlin.gametimer.domain.bank.BankState
import com.scttech.android.kotlin.gametimer.domain.bank.balanceFallsTo
import java.time.Instant
import java.time.ZoneId
import kotlin.time.Duration

internal operator fun Instant.plus(duration: Duration): Instant = plusMillis(duration.inWholeMilliseconds)

internal operator fun Instant.minus(duration: Duration): Instant = minusMillis(duration.inWholeMilliseconds)

/** When each milestone of a session happens. A null warning means it is skipped (e.g. already under 5 min at start). */
data class SessionTimeline(
    val firstWarningAt: Instant?,
    val finalWarningAt: Instant?,
    val endsAt: Instant,
    val powerCutAt: Instant?,
) {
    /** The phase a session should be in at [now]. Never returns [SessionPhase.Ended]. */
    fun phaseAt(now: Instant): SessionPhase = when {
        powerCutAt != null && !now.isBefore(powerCutAt) -> SessionPhase.PowerCut
        !now.isBefore(endsAt) -> SessionPhase.Expired
        finalWarningAt != null && !now.isBefore(finalWarningAt) -> SessionPhase.FinalWarning
        firstWarningAt != null && !now.isBefore(firstWarningAt) -> SessionPhase.FirstWarning
        else -> SessionPhase.Running
    }
}

/**
 * Derives the milestones of [session] purely from timestamps. [bank] must be the settled bank state: for a
 * live session its balance is being played down from [BankState.lastUpdated], with earning continuing in
 * the window. A session ends at the earlier of "balance empty" and "requested duration used".
 */
fun sessionTimeline(
    session: Session,
    bank: BankState,
    zone: ZoneId,
    rules: BankRules,
    settings: SessionSettings,
): SessionTimeline {
    val policy = settings.powerCut
    val expiredAt = session.expiredAt
    if (expiredAt != null) {
        return SessionTimeline(null, null, expiredAt, if (policy.enabled) expiredAt + policy.delay else null)
    }

    val emptyAt = balanceFallsTo(bank.balance, bank.lastUpdated, BankBalance.EMPTY, zone, rules, bank.earningPausedUntil)
    val durationEnd = session.requestedDuration?.let { session.startedAt + it }
    val endsAt = if (durationEnd != null && durationEnd.isBefore(emptyAt)) durationEnd else emptyAt

    fun warningAt(remaining: Duration): Instant? {
        val byBalance = balanceFallsTo(bank.balance, bank.lastUpdated, BankBalance.of(remaining), zone, rules, bank.earningPausedUntil)
        val byDuration = durationEnd?.let { it - remaining }
        val at = if (byDuration != null && byDuration.isBefore(byBalance)) byDuration else byBalance
        // Skip a warning that is already behind us when the session starts.
        return at.takeIf { it.isAfter(session.startedAt) && it.isBefore(endsAt) }
    }

    return SessionTimeline(
        firstWarningAt = warningAt(settings.firstWarning),
        finalWarningAt = warningAt(settings.finalWarning),
        endsAt = endsAt,
        powerCutAt = if (policy.enabled) endsAt + policy.delay else null,
    )
}
