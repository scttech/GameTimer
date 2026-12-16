package com.scttech.android.kotlin.gametimer.domain.store

import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankState
import com.scttech.android.kotlin.gametimer.domain.bank.Child
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.session.Session

/** Persistence port for the domain. Implemented with Room in `:app` and in memory for tests. */
interface GameTimeStore {
    /** Runs [block] atomically. Implementations must roll back if it throws. */
    suspend fun <T> transaction(block: suspend () -> T): T

    suspend fun children(): List<Child>

    suspend fun child(id: Long): Child?

    suspend fun insertChild(name: String, startingBalance: BankBalance): Child

    suspend fun updateChild(child: Child)

    /** Also removes the child's bank, ledger and sessions. */
    suspend fun deleteChild(id: Long)

    suspend fun bank(childId: Long): BankState?

    suspend fun saveBank(childId: Long, state: BankState)

    suspend fun appendLedger(entry: LedgerEntry): LedgerEntry

    /** Newest first. */
    suspend fun ledger(childId: Long): List<LedgerEntry>

    suspend fun insertSession(session: Session): Session

    suspend fun updateSession(session: Session)

    /** The latest session that has not ended (live or locked), or null. */
    suspend fun currentSession(): Session?
}
