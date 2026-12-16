package com.scttech.android.kotlin.gametimer.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert

@Dao
interface GameTimeDao {
    @Query("SELECT * FROM children ORDER BY id")
    suspend fun children(): List<ChildEntity>

    @Query("SELECT * FROM children WHERE id = :id")
    suspend fun child(id: Long): ChildEntity?

    @Insert
    suspend fun insertChild(child: ChildEntity): Long

    @Update
    suspend fun updateChild(child: ChildEntity)

    @Query("DELETE FROM children WHERE id = :id")
    suspend fun deleteChild(id: Long)

    @Query("SELECT * FROM bank WHERE childId = :childId")
    suspend fun bank(childId: Long): BankEntity?

    @Upsert
    suspend fun upsertBank(bank: BankEntity)

    @Insert
    suspend fun insertLedger(entry: LedgerEntity): Long

    @Query("SELECT * FROM ledger WHERE childId = :childId ORDER BY atEpochMs DESC, id DESC")
    suspend fun ledger(childId: Long): List<LedgerEntity>

    @Insert
    suspend fun insertSession(session: SessionEntity): Long

    @Update
    suspend fun updateSession(session: SessionEntity)

    @Query("SELECT * FROM sessions WHERE phase != :endedPhase ORDER BY id DESC LIMIT 1")
    suspend fun currentSession(endedPhase: String): SessionEntity?
}
