package com.scttech.android.kotlin.gametimer.data

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [ChildEntity::class, BankEntity::class, SessionEntity::class, LedgerEntity::class],
    version = 2,
    exportSchema = true,
    // Version 2 adds the earning pause: one nullable column on bank and one on ledger.
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class GameTimeDatabase : RoomDatabase() {
    abstract fun dao(): GameTimeDao
}
