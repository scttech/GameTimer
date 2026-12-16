package com.scttech.android.kotlin.gametimer.domain

import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankState
import com.scttech.android.kotlin.gametimer.domain.bank.Child
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.session.Session
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.store.GameTimeStore

/** Single-threaded fake store. Survives "process death" because tests keep the instance and rebuild the manager. */
class InMemoryGameTimeStore : GameTimeStore {
    private val children = mutableListOf<Child>()
    private val banks = mutableMapOf<Long, BankState>()
    private val ledger = mutableListOf<LedgerEntry>()
    private val sessions = mutableListOf<Session>()
    private var nextId = 1L

    override suspend fun <T> transaction(block: suspend () -> T): T = block()

    override suspend fun children(): List<Child> = children.toList()

    override suspend fun child(id: Long): Child? = children.firstOrNull { it.id == id }

    override suspend fun insertChild(name: String, startingBalance: BankBalance): Child =
        Child(nextId++, name, startingBalance).also { children += it }

    override suspend fun updateChild(child: Child) {
        children[children.indexOfFirst { it.id == child.id }] = child
    }

    override suspend fun deleteChild(id: Long) {
        children.removeAll { it.id == id }
        banks.remove(id)
        ledger.removeAll { it.childId == id }
        sessions.removeAll { it.childId == id }
    }

    override suspend fun bank(childId: Long): BankState? = banks[childId]

    override suspend fun saveBank(childId: Long, state: BankState) {
        banks[childId] = state
    }

    override suspend fun appendLedger(entry: LedgerEntry): LedgerEntry =
        entry.copy(id = nextId++).also { ledger += it }

    override suspend fun ledger(childId: Long): List<LedgerEntry> =
        ledger.filter { it.childId == childId }.sortedWith(compareByDescending<LedgerEntry> { it.at }.thenByDescending { it.id })

    override suspend fun insertSession(session: Session): Session =
        session.copy(id = nextId++).also { sessions += it }

    override suspend fun updateSession(session: Session) {
        sessions[sessions.indexOfFirst { it.id == session.id }] = session
    }

    override suspend fun currentSession(): Session? = sessions.lastOrNull { it.phase != SessionPhase.Ended }
}
