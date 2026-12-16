package com.scttech.android.kotlin.gametimer.domain.session

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** See spec section 5b. [delay] is measured from the moment the lockout starts. */
data class PowerCutPolicy(val enabled: Boolean = false, val delay: Duration = Duration.ZERO) {
    init {
        require(!delay.isNegative()) { "Power cut delay cannot be negative" }
    }
}

data class SessionSettings(
    val firstWarning: Duration = 5.minutes,
    val finalWarning: Duration = 1.minutes,
    val powerCut: PowerCutPolicy = PowerCutPolicy(),
) {
    init {
        require(firstWarning > finalWarning && finalWarning.isPositive()) { "Warnings must satisfy first > final > 0" }
    }
}
