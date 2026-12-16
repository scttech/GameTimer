package com.scttech.android.kotlin.gametimer.domain.bank

import java.time.LocalTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Banking rules. Earning is fixed at 5 minutes per 4 hours of window time (1/48, see [BankBalance]); the caps
 * and the daily window are configurable.
 *
 * @property cap the most *earned* time a child can hold. Earning stops there.
 * @property bonusCap the most *bonus* time a child can hold. Bonus is granted by the parent and never earns.
 */
data class BankRules(
    val cap: Duration = 60.minutes,
    val bonusCap: Duration = 60.minutes,
    val windowStart: LocalTime = LocalTime.of(6, 0),
    val windowEnd: LocalTime = LocalTime.of(22, 0),
) {
    init {
        require(cap.isPositive()) { "Cap must be positive" }
        require(!bonusCap.isNegative()) { "Bonus cap cannot be negative" }
        require(windowStart.isBefore(windowEnd)) { "Window start must be before window end" }
    }

    val capUnits: Long get() = BankBalance.of(cap).units
    val bonusCapUnits: Long get() = BankBalance.of(bonusCap).units

    companion object {
        val Default = BankRules()
    }
}
