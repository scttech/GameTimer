package com.scttech.android.kotlin.gametimer.data

import androidx.room.withTransaction
import com.scttech.android.kotlin.gametimer.domain.bank.Balance
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankState
import com.scttech.android.kotlin.gametimer.domain.bank.Child
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerEntry
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import com.scttech.android.kotlin.gametimer.domain.session.Session
import com.scttech.android.kotlin.gametimer.domain.session.SessionPhase
import com.scttech.android.kotlin.gametimer.domain.store.GameTimeStore
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

class RoomGameTimeStore(private val database: GameTimeDatabase) : GameTimeStore {
    private val dao = database.dao()

    override suspend fun <T> transaction(block: suspend () -> T): T = database.withTransaction { block() }

    override suspend fun children(): List<Child> = dao.children().map { it.toDomain() }

    override suspend fun child(id: Long): Child? = dao.child(id)?.toDomain()

    override suspend fun insertChild(name: String, startingBalance: BankBalance): Child {
        val id = dao.insertChild(ChildEntity(name = name, startingBalanceUnits = startingBalance.units))
        return Child(id, name, startingBalance)
    }

    override suspend fun updateChild(child: Child) =
        dao.updateChild(ChildEntity(child.id, child.name, child.startingBalance.units))

    override suspend fun deleteChild(id: Long) = dao.deleteChild(id)

    override suspend fun bank(childId: Long): BankState? = dao.bank(childId)?.let {
        BankState(
            Balance(BankBalance(it.earnedUnits), BankBalance(it.bonusUnits)),
            Instant.ofEpochMilli(it.lastUpdatedEpochMs),
            it.earningPausedUntilEpochMs?.let(Instant::ofEpochMilli),
        )
    }

    override suspend fun saveBank(childId: Long, state: BankState) {
        dao.upsertBank(
            BankEntity(
                childId,
                state.balance.earned.units,
                state.balance.bonus.units,
                state.lastUpdated.toEpochMilli(),
                state.earningPausedUntil?.toEpochMilli(),
            ),
        )
    }

    override suspend fun appendLedger(entry: LedgerEntry): LedgerEntry {
        val id = dao.insertLedger(entry.toEntity())
        return entry.copy(id = id)
    }

    override suspend fun ledger(childId: Long): List<LedgerEntry> = dao.ledger(childId).map { it.toDomain() }

    override suspend fun insertSession(session: Session): Session {
        val id = dao.insertSession(session.toEntity())
        return session.copy(id = id)
    }

    override suspend fun updateSession(session: Session) = dao.updateSession(session.toEntity())

    override suspend fun currentSession(): Session? = dao.currentSession(SessionPhase.Ended.name)?.toDomain()
}

private fun ChildEntity.toDomain() = Child(id, name, BankBalance(startingBalanceUnits))

private fun LedgerEntry.toEntity() = LedgerEntity(
    id = id,
    childId = childId,
    atEpochMs = at.toEpochMilli(),
    type = type.name,
    deltaUnits = deltaUnits,
    balanceAfterUnits = balanceAfter.units,
    playedMillis = playedMillis,
    note = note,
    untilEpochMs = until?.toEpochMilli(),
)

private fun LedgerEntity.toDomain() = LedgerEntry(
    id = id,
    childId = childId,
    at = Instant.ofEpochMilli(atEpochMs),
    type = LedgerType.valueOf(type),
    deltaUnits = deltaUnits,
    balanceAfter = BankBalance(balanceAfterUnits),
    playedMillis = playedMillis,
    note = note,
    until = untilEpochMs?.let(Instant::ofEpochMilli),
)

private fun Session.toEntity() = SessionEntity(
    id = id,
    childId = childId,
    startedAtEpochMs = startedAt.toEpochMilli(),
    requestedDurationMs = requestedDuration?.inWholeMilliseconds,
    phase = phase.name,
    expiredAtEpochMs = expiredAt?.toEpochMilli(),
    endedAtEpochMs = endedAt?.toEpochMilli(),
)

private fun SessionEntity.toDomain() = Session(
    id = id,
    childId = childId,
    startedAt = Instant.ofEpochMilli(startedAtEpochMs),
    requestedDuration = requestedDurationMs?.milliseconds,
    phase = SessionPhase.valueOf(phase),
    expiredAt = expiredAtEpochMs?.let(Instant::ofEpochMilli),
    endedAt = endedAtEpochMs?.let(Instant::ofEpochMilli),
)
