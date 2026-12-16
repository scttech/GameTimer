package com.scttech.android.kotlin.gametimer.domain.bank

import java.time.Instant

data class Child(val id: Long, val name: String, val startingBalance: BankBalance)

/** A balance that was exact at [lastUpdated]. Anything later is derived lazily with `advance`. */
data class BankState(
    val balance: Balance,
    val lastUpdated: Instant,
    /** Nothing is earned before this instant (the parent paused earning). Null, or in the past, means earning runs. */
    val earningPausedUntil: Instant? = null,
)

enum class LedgerType {
    /** The balance a child was created with. */
    StartingBalance,

    /** Time earned between two settlements while idle. */
    Earning,

    /** Net change over a stretch of play (earning during play is included). */
    Session,

    /** A manual change by the parent to the earned pool. */
    Adjustment,

    /** A manual change by the parent to the bonus pool. */
    Bonus,

    /** Minutes added to a running session. */
    Extension,

    /** The parent paused earning until [LedgerEntry.until]. The balance did not change. */
    PauseEarning,

    /** The parent ended a pause early. The balance did not change. */
    ResumeEarning,
}

/** One change to a child's total balance (both pools). [deltaUnits] is signed and in [BankBalance] units. */
data class LedgerEntry(
    val id: Long = 0,
    val childId: Long,
    val at: Instant,
    val type: LedgerType,
    val deltaUnits: Long,
    /** The total (earned plus bonus) after this change. */
    val balanceAfter: BankBalance,
    /** Real time spent playing, for [LedgerType.Session] entries. */
    val playedMillis: Long? = null,
    /** Free text typed by the parent. Not UI text. */
    val note: String? = null,
    /** For [LedgerType.PauseEarning]: when earning starts again. */
    val until: Instant? = null,
)
