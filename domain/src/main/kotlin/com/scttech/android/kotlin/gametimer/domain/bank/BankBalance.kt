package com.scttech.android.kotlin.gametimer.domain.bank

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * A child's banked game time.
 *
 * Earning is 5 minutes per 4 hours, i.e. exactly 1/48 of a millisecond per millisecond. To keep all
 * arithmetic exact (so splitting an interval anywhere never changes the result), the balance is held in
 * [UNITS_PER_MILLI] units per millisecond: earning adds 1 unit per elapsed ms, playing removes
 * [UNITS_PER_MILLI] units per elapsed ms.
 */
@JvmInline
value class BankBalance(val units: Long) {
    init {
        require(units >= 0) { "Balance cannot be negative: $units" }
    }

    /** Whole milliseconds available, rounded down. */
    val millis: Long get() = units / UNITS_PER_MILLI

    val duration: Duration get() = millis.milliseconds

    val isEmpty: Boolean get() = units == 0L

    companion object {
        const val UNITS_PER_MILLI = 48L

        val EMPTY = BankBalance(0)

        fun ofMillis(millis: Long): BankBalance = BankBalance(Math.multiplyExact(millis, UNITS_PER_MILLI))

        fun of(duration: Duration): BankBalance = ofMillis(duration.inWholeMilliseconds)
    }
}
