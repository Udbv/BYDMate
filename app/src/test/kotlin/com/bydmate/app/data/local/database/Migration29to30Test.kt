package com.bydmate.app.data.local.database

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.bydmate.app.di.AppModule
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 29 → 30 adds the charging curve's two tables. A car that comes with months of charges (and the
 * old, empty `charge_points`) must keep every one of them, and the new tables must behave: their
 * rows go when their charge goes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class Migration29to30Test {
    private val dbName = "migration-test-29-30.db"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @After fun tearDown() {
        ApplicationProvider.getApplicationContext<android.content.Context>().deleteDatabase(dbName)
    }

    private fun fill(db: SupportSQLiteDatabase) {
        repeat(CHARGES) { i ->
            val start = DAY0 + i * 3 * DAY_MS
            db.execSQL(
                "INSERT INTO charges (id, start_ts, end_ts, soc_start, soc_end, kwh_charged, type, status, merged_count, cost_manual) " +
                    "VALUES (${i + 1}, $start, ${start + 3_600_000}, 22, 80, 41.5, 'DC', 'COMPLETED', 0, 0)",
            )
            repeat(3) { p ->
                db.execSQL("INSERT INTO charge_points (charge_id, timestamp, power_kw, soc, bat_temp) VALUES (${i + 1}, ${start + p * 60_000}, 90.0, ${22 + p}, 20)")
            }
        }
        db.execSQL("INSERT INTO settings (key, value) VALUES ('battery_capacity_kwh', '108.8')")
    }

    @Test fun `charges and their points survive, the new tables are empty and work`() {
        helper.createDatabase(dbName, 29).use { fill(it) }
        val db = helper.runMigrationsAndValidate(dbName, 30, true, AppModule.MIGRATION_29_30)
        db.query("SELECT COUNT(*) FROM charges").use { c -> c.moveToFirst(); assertEquals(CHARGES, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM charge_points").use { c -> c.moveToFirst(); assertEquals(CHARGES * 3, c.getInt(0)) }
        db.query("SELECT value FROM settings WHERE key = 'battery_capacity_kwh'").use { c -> c.moveToFirst(); assertEquals("108.8", c.getString(0)) }
        db.query("SELECT COUNT(*) FROM charge_samples").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }

        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("INSERT INTO charge_samples (session_key, charge_id, ts, hv_v, hv_a, gun) VALUES (1, 1, 100, 900, -200.0, 3)")
        db.execSQL("INSERT INTO charge_samples (session_key, charge_id, ts) VALUES (2, NULL, 200)")
        db.execSQL("INSERT INTO charge_details (charge_id, started_ts, ended_ts, coverage_pct) VALUES (1, 100, 200, 100)")
        db.execSQL("DELETE FROM charges WHERE id = 1")
        db.query("SELECT COUNT(*) FROM charge_samples").use { c -> c.moveToFirst(); assertEquals("only the unclaimed row is left", 1, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM charge_details").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name LIKE 'index_charge_samples_%'").use { c -> assertEquals(2, c.count) }
        db.close()
    }

    @Test fun `the production database opens on a version 29 file`() = runBlocking {
        helper.createDatabase(dbName, 29).use { fill(it) }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = AppModule.withMigrations(Room.databaseBuilder(context, AppDatabase::class.java, dbName)).allowMainThreadQueries().build()
        try {
            assertEquals(AppDatabase.SCHEMA_VERSION, db.openHelper.writableDatabase.version)
            assertEquals(30, AppDatabase.SCHEMA_VERSION)
            assertEquals(0, db.chargeSampleDao().getCount())
            assertTrue(db.chargeDao().getById(1) != null)
        } finally {
            db.close()
        }
    }

    private companion object {
        const val CHARGES = 6
        const val DAY_MS = 86_400_000L
        const val DAY0 = 1_788_220_800_000L
    }
}
