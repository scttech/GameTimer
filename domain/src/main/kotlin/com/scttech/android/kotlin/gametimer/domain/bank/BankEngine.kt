package com.scttech.android.kotlin.gametimer.domain.bank

import java.time.Instant
import java.time.ZoneId

/** A stretch of real time during which the earning rate is constant. */
internal data class EarningSegment(val start: Instant, val end: Instant, val earning: Boolean) {
    val millis: Long get() = end.toEpochMilli() - start.toEpochMilli()
}

/**
 * Splits `[from, until)` at the earning-window boundaries in [zone], in order. With `until == null` the
 * sequence is infinite. The window is evaluated in real elapsed time, so DST days are handled by `java.time`.
 */
internal fun segments(from: Instant, until: Instant?, zone: ZoneId, rules: BankRules): Sequence<EarningSegment> =
    sequence {
        fun limit(instant: Instant): Instant = if (until == null || instant.isBefore(until)) instant else until

        var cursor = from
        var date = from.atZone(zone).toLocalDate()
        while (until == null || cursor.isBefore(until)) {
            val windowStart = date.atTime(rules.windowStart).atZone(zone).toInstant()
            val windowEnd = date.atTime(rules.windowEnd).atZone(zone).toInstant()
            if (windowEnd.isAfter(windowStart)) {
                val idleEnd = limit(windowStart)
                if (idleEnd.isAfter(cursor)) {
                    yield(EarningSegment(cursor, idleEnd, earning = false))
                    cursor = idleEnd
                }
                val earnEnd = limit(windowEnd)
                if (earnEnd.isAfter(cursor)) {
                    yield(EarningSegment(cursor, earnEnd, earning = true))
                    cursor = earnEnd
                }
            }
            date = date.plusDays(1)
        }
    }

/**
 * Makes everything before [pausedUntil] non-earning: an earning segment that straddles it is split in two. With
 * `pausedUntil == null` (or already past) the segments are returned as they are.
 */
internal fun withEarningPause(segments: Sequence<EarningSegment>, pausedUntil: Instant?): Sequence<EarningSegment> {
    if (pausedUntil == null) return segments
    return sequence {
        for (segment in segments) {
            when {
                !segment.earning -> yield(segment)
                !segment.end.isAfter(pausedUntil) -> yield(segment.copy(earning = false))
                !segment.start.isBefore(pausedUntil) -> yield(segment)
                else -> {
                    yield(EarningSegment(segment.start, pausedUntil, earning = false))
                    yield(EarningSegment(pausedUntil, segment.end, earning = true))
                }
            }
        }
    }
}

/**
 * Advances [balance] from [from] to [to].
 *
 * While the wall-clock time in [zone] is inside the earning window the earned pool gains 1/48 min per min,
 * up to the cap (a balance already above a lowered cap is kept, never discarded). While [isPlaying] the total
 * falls by 1 min per min less that earning; the fall is taken from the earned pool first, then the bonus pool,
 * and never goes below zero.
 *
 * Within a segment the rate is constant, so applying a whole segment at once is exact; the interval only
 * needs splitting at the window boundaries. Callers split at session start/stop because [isPlaying] applies
 * to the whole interval. Returns [balance] unchanged when [to] is not after [from].
 *
 * Nothing is earned before [pausedUntil] (the parent paused this child's earning); playing still spends time.
 */
fun advance(
    balance: Balance,
    from: Instant,
    to: Instant,
    isPlaying: Boolean,
    zone: ZoneId,
    rules: BankRules = BankRules.Default,
    pausedUntil: Instant? = null,
): Balance {
    if (!to.isAfter(from)) return balance
    val capUnits = rules.capUnits
    var earned = balance.earned.units
    var bonus = balance.bonus.units

    for (segment in withEarningPause(segments(from, to, zone, rules), pausedUntil)) {
        val earnRate = if (segment.earning) 1L else 0L
        if (isPlaying) {
            var toPay = segment.millis * (BankBalance.UNITS_PER_MILLI - earnRate)
            val fromEarned = minOf(earned, toPay)
            earned -= fromEarned
            toPay -= fromEarned
            bonus -= minOf(bonus, toPay)
        } else if (earned < capUnits) {
            earned = minOf(capUnits, earned + segment.millis * earnRate)
        }
    }
    return Balance(BankBalance(earned), BankBalance(bonus))
}

/**
 * The first instant at or after [from] at which a balance that is being played down (earning still applies
 * inside the window) has a total at or below [threshold]. Returns [from] if it already does.
 *
 * The total always falls while playing (at least 47/48 per ms), so this always terminates.
 */
fun balanceFallsTo(
    balance: Balance,
    from: Instant,
    threshold: BankBalance,
    zone: ZoneId,
    rules: BankRules = BankRules.Default,
    pausedUntil: Instant? = null,
): Instant {
    var units = balance.total.units
    val target = threshold.units
    if (units <= target) return from

    for (segment in withEarningPause(segments(from, null, zone, rules), pausedUntil)) {
        val fall = BankBalance.UNITS_PER_MILLI - (if (segment.earning) 1L else 0L)
        val after = units - segment.millis * fall
        if (after <= target) {
            val millisNeeded = (units - target + fall - 1) / fall // ceiling division
            return segment.start.plusMillis(millisNeeded)
        }
        units = after
    }
    error("unreachable: the sequence is infinite")
}
