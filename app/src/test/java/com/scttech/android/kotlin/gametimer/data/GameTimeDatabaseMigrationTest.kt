package com.scttech.android.kotlin.gametimer.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.scttech.android.kotlin.gametimer.domain.bank.BankBalance
import com.scttech.android.kotlin.gametimer.domain.bank.BankState
import com.scttech.android.kotlin.gametimer.domain.bank.LedgerType
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.Instant

/**
 * Builds a real version 1 database from the schema Room exported for it, fills it with the kind of data a phone
 * already holds, and opens it with the current code, so the upgrade is exercised on real SQLite, not assumed.
 */
@RunWith(RobolectricTestRunner::class)
class GameTimeDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-test.db"
    private var database: GameTimeDatabase? = null

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(name)
    }

    private fun createVersion1() {
        val schema = JSONObject(File("schemas/${GameTimeDatabase::class.java.name}/1.json").readText()).getJSONObject("database")
        val file = context.getDatabasePath(name).also { it.parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    db.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO children (id, name, startingBalanceUnits) VALUES (1, 'Sam', 0)")
            db.execSQL("INSERT INTO bank (childId, earnedUnits, bonusUnits, lastUpdatedEpochMs) VALUES (1, 144000, 0, 1000)")
            db.execSQL(
                "INSERT INTO ledger (childId, atEpochMs, type, deltaUnits, balanceAfterUnits, playedMillis, note) " +
                    "VALUES (1, 1000, 'Adjustment', 144000, 144000, NULL, 'kept')",
            )
            db.version = 1
        }
    }

    @Test
    fun `a version 1 database keeps its children, balances and history and gains the pause columns`() = runTest {
        createVersion1()
        val db = Room.databaseBuilder(context, GameTimeDatabase::class.java, name).allowMainThreadQueries().build()
            .also { database = it }
        val store = RoomGameTimeStore(db)

        val bank = checkNotNull(store.bank(1))
        assertEquals(BankBalance(144000), bank.balance.earned)
        assertEquals(Instant.ofEpochMilli(1000), bank.lastUpdated)
        assertNull(bank.earningPausedUntil) // nobody was paused before the upgrade

        val ledger = store.ledger(1).single()
        assertEquals(LedgerType.Adjustment, ledger.type)
        assertEquals("kept", ledger.note)
        assertNull(ledger.until)
        assertEquals("Sam", store.children().single().name)
    }

    @Test
    fun `after the upgrade a pause can be saved and read back`() = runTest {
        createVersion1()
        val db = Room.databaseBuilder(context, GameTimeDatabase::class.java, name).allowMainThreadQueries().build()
            .also { database = it }
        val store = RoomGameTimeStore(db)
        val until = Instant.ofEpochMilli(5_000_000)
        store.saveBank(1, BankState(checkNotNull(store.bank(1)).balance, Instant.ofEpochMilli(2000), until))
        assertEquals(until, checkNotNull(store.bank(1)).earningPausedUntil)
    }
}
