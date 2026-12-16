package com.scttech.android.kotlin.gametimer.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Instants are stored as epoch milliseconds, balances as `BankBalance` units, enums by name. */
@Entity(tableName = "children")
data class ChildEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startingBalanceUnits: Long,
)

@Entity(
    tableName = "bank",
    foreignKeys = [ForeignKey(ChildEntity::class, ["id"], ["childId"], onDelete = ForeignKey.CASCADE)],
)
data class BankEntity(
    @PrimaryKey val childId: Long,
    val earnedUnits: Long,
    val bonusUnits: Long,
    val lastUpdatedEpochMs: Long,
    /** Earning is paused until this instant. Added in database version 2. */
    val earningPausedUntilEpochMs: Long? = null,
)

@Entity(
    tableName = "sessions",
    foreignKeys = [ForeignKey(ChildEntity::class, ["id"], ["childId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("childId"), Index("phase")],
)
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val childId: Long,
    val startedAtEpochMs: Long,
    val requestedDurationMs: Long?,
    val phase: String,
    val expiredAtEpochMs: Long?,
    val endedAtEpochMs: Long?,
)

@Entity(
    tableName = "ledger",
    foreignKeys = [ForeignKey(ChildEntity::class, ["id"], ["childId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("childId")],
)
data class LedgerEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val childId: Long,
    val atEpochMs: Long,
    val type: String,
    val deltaUnits: Long,
    val balanceAfterUnits: Long,
    val playedMillis: Long?,
    val note: String?,
    /** For a pause entry: when earning starts again. Added in database version 2. */
    val untilEpochMs: Long? = null,
)
