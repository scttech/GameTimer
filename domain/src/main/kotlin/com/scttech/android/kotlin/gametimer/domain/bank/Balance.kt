package com.scttech.android.kotlin.gametimer.domain.bank

/**
 * A child's two pools of time.
 *
 * - [earned] drips in over time and is capped by `BankRules.cap`.
 * - [bonus] is granted by the parent, never earns, and is capped by `BankRules.bonusCap`.
 *
 * Playing uses [earned] first and [bonus] only once earned time is gone, so earning is not wasted at the cap.
 */
data class Balance(val earned: BankBalance = BankBalance.EMPTY, val bonus: BankBalance = BankBalance.EMPTY) {
    val total: BankBalance get() = BankBalance(earned.units + bonus.units)
    val isEmpty: Boolean get() = earned.isEmpty && bonus.isEmpty

    companion object {
        val EMPTY = Balance()
    }
}

enum class BankPool { Earned, Bonus }
