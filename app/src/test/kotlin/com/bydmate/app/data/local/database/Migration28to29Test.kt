package com.bydmate.app.data.local.database

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.bydmate.app.di.AppModule
import com.bydmate.app.domain.battery.CellBlobCodec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 28 → 29 is the step a car in the field takes when it moves from the fork's 4.2.0 to the build
 * on upstream 5.1: everything upstream added to the schema after 4.1.0 (its own 24→25, 25→26 and
 * 26→27) arrives as one fork migration. The car holds months of trips and charges, so the tests
 * fill every table of a version 28 database the way the car's is filled and check that nothing
 * is lost, that the result matches the exported schema 29, and that the production database
 * opens on it with the production migration list (no destructive fallback anywhere).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class Migration28to29Test {

    private val dbName = "migration-test-28-29.db"

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @After
    fun tearDown() {
        ApplicationProvider.getApplicationContext<android.content.Context>().deleteDatabase(dbName)
    }

    @Test
    fun `a car's version 28 database keeps every row and gains the upstream columns`() {
        val before = helper.createDatabase(dbName, 28).use { old ->
            fillLikeTheCar(old)
            rowCounts(old)
        }
        assertTrue("the fixture must fill every table of version 28: $before", before.values.all { it > 0 })

        val migrated = helper.runMigrationsAndValidate(dbName, 29, true, AppModule.MIGRATION_28_29)

        // Nothing dropped, nothing duplicated: every table of 28 holds exactly what it held.
        assertEquals(before, rowCounts(migrated).filterKeys { it in before })

        assertTripsAndTrackKept(migrated)
        assertChargesAndSettingsKept(migrated)
        assertForkTablesKept(migrated)
        assertUpstreamWritesFit(migrated)
        migrated.close()
    }

    /**
     * The migration only adds what is missing. A database that already has part of the upstream
     * schema (a run cut by a power loss between statements cannot leave one, SQLite rolls the
     * migration back, but a restored archive or a hand-repaired file can) passes and still matches 29.
     */
    @Test
    fun `columns and tables that already exist are left alone`() {
        helper.createDatabase(dbName, 28).use { old ->
            fillLikeTheCar(old)
            old.execSQL("ALTER TABLE trip_points ADD COLUMN battery_power_w REAL")
            old.execSQL("ALTER TABLE trips ADD COLUMN energy_source TEXT")
            old.execSQL("ALTER TABLE battery_snapshots ADD COLUMN voltage_12v REAL")
            old.execSQL("UPDATE trips SET energy_source = 'soc_estimate' WHERE id = 1")
            old.execSQL("UPDATE trip_points SET battery_power_w = 7000.0 WHERE id = 1")
        }

        val migrated = helper.runMigrationsAndValidate(dbName, 29, true, AppModule.MIGRATION_28_29)

        migrated.query("SELECT energy_source FROM trips WHERE id = 1").use { c ->
            c.moveToFirst()
            assertEquals("a value written before the migration survives it", "soc_estimate", c.getString(0))
        }
        migrated.query("SELECT battery_power_w, battery_energy_wh FROM trip_points WHERE id = 1").use { c ->
            c.moveToFirst()
            assertEquals(7000.0, c.getDouble(0), 1e-9)
            assertTrue(c.isNull(1))
        }
        migrated.query("SELECT COUNT(*) FROM trips").use { c ->
            c.moveToFirst()
            assertEquals(TRIPS, c.getInt(0))
        }
        migrated.close()
    }

    /**
     * The production path: Room opens the car's file with the production migration list
     * ([AppModule.withMigrations]) and no destructive fallback. A missing or wrong migration would
     * throw here instead of wiping the trips; the DAOs then read what the old version wrote.
     */
    @Test
    fun `the production database opens on a version 28 file and reads its trips and charges`() = runBlocking {
        helper.createDatabase(dbName, 28).use { old -> fillLikeTheCar(old) }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = AppModule.withMigrations(Room.databaseBuilder(context, AppDatabase::class.java, dbName))
            .allowMainThreadQueries()
            .build()
        try {
            assertEquals(AppDatabase.SCHEMA_VERSION, db.openHelper.writableDatabase.version)
            assertEquals(TRIPS, db.tripDao().getCount())
            val first = db.tripDao().getById(1)
            assertNotNull(first)
            assertEquals(tripStart(0), first!!.startTs)
            assertEquals(18.4, first.distanceKm!!, 1e-9)
            assertEquals(4.1, first.kwhConsumed!!, 1e-9)
            assertEquals("energydata", first.source)
            assertNull(first.energySource)
            val points = db.tripPointDao().getByTripId(1)
            assertEquals(POINTS_PER_TRIP, points.size)
            assertEquals(-3, points.first().extTemp)
            assertNull(points.first().batteryPowerW)
            db.query("SELECT COUNT(*) FROM charges", null).use { c ->
                c.moveToFirst()
                assertEquals(CHARGES, c.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM trip_minutes", null).use { c ->
                c.moveToFirst()
                assertEquals(TRIPS * MINUTES_PER_TRIP, c.getInt(0))
            }
        } finally {
            db.close()
        }
    }

    // ---- what must still be there after the migration ----

    /** Trips and track points: what the trips screen shows is untouched, the new columns are empty. */
    private fun assertTripsAndTrackKept(migrated: SupportSQLiteDatabase) {
        // Trips: the figures the trips screen shows are untouched, the new column is empty.
        migrated.query(
            "SELECT start_ts, end_ts, distance_km, kwh_consumed, kwh_per_100km, soc_start, soc_end, " +
                "exterior_temp, odometer_start_km, odometer_end_km, source, cost, energy_source " +
                "FROM trips ORDER BY start_ts",
        ).use { c ->
            assertEquals(TRIPS, c.count)
            c.moveToFirst()
            assertEquals(tripStart(0), c.getLong(0))
            assertEquals(tripStart(0) + 25 * MINUTE_MS, c.getLong(1))
            assertEquals(18.4, c.getDouble(2), 1e-9)
            assertEquals(4.1, c.getDouble(3), 1e-9)
            assertEquals(22.3, c.getDouble(4), 1e-9)
            assertEquals(80, c.getInt(5))
            assertEquals(76, c.getInt(6))
            assertEquals(-3, c.getInt(7))
            assertEquals(12000.0, c.getDouble(8), 1e-9)
            assertEquals(12018.4, c.getDouble(9), 1e-9)
            assertEquals("energydata", c.getString(10))
            assertEquals(11.07, c.getDouble(11), 1e-9)
            assertTrue("an old trip has no energy source yet", c.isNull(12))
            // The trips the app wrote or recovered itself keep their source.
            c.moveToPosition(1); assertEquals("native_fallback", c.getString(10))
            c.moveToPosition(2); assertEquals("recovered", c.getString(10))
        }

        // Track points: position, speed and the fork's weather stay; the battery columns are empty.
        migrated.query(
            "SELECT lat, lon, speed_kmh, altitude, ext_temp, wiping, battery_power_w, battery_energy_wh, energy_run " +
                "FROM trip_points WHERE trip_id = 1 ORDER BY timestamp",
        ).use { c ->
            assertEquals(POINTS_PER_TRIP, c.count)
            c.moveToFirst()
            assertEquals(50.45, c.getDouble(0), 1e-9)
            assertEquals(30.52, c.getDouble(1), 1e-9)
            assertEquals(42.0, c.getDouble(2), 1e-9)
            assertEquals(171.0, c.getDouble(3), 1e-9)
            assertEquals(-3, c.getInt(4))
            assertEquals(1, c.getInt(5))
            assertTrue(c.isNull(6) && c.isNull(7) && c.isNull(8))
        }
    }

    /** Charges, the daily battery rows and the settings the driver typed. */
    private fun assertChargesAndSettingsKept(migrated: SupportSQLiteDatabase) {
        // Charges with their curve, the daily battery rows, the settings the driver typed.
        migrated.query("SELECT kwh_charged, soc_start, soc_end, status, cost, cost_manual FROM charges ORDER BY start_ts").use { c ->
            assertEquals(CHARGES, c.count)
            c.moveToFirst()
            assertEquals(41.5, c.getDouble(0), 1e-9)
            assertEquals(22, c.getInt(1))
            assertEquals(80, c.getInt(2))
            assertEquals("COMPLETED", c.getString(3))
            assertEquals(179.28, c.getDouble(4), 1e-9)
            assertEquals(1, c.getInt(5))
        }
        migrated.query("SELECT soh_percent, charge_id, voltage_12v, ext_temp FROM battery_snapshots ORDER BY timestamp").use { c ->
            assertEquals(CHARGES, c.count)
            c.moveToFirst()
            assertEquals(98.7, c.getDouble(0), 1e-9)
            assertEquals(1L, c.getLong(1))
            assertTrue(c.isNull(2) && c.isNull(3))
        }
        migrated.query("SELECT value FROM settings WHERE key = 'battery_capacity_kwh'").use { c ->
            c.moveToFirst()
            assertEquals("108.8", c.getString(0))
        }
    }

    /** The fork's own tables and the open trip the recorder resumes after the update. */
    private fun assertForkTablesKept(migrated: SupportSQLiteDatabase) {
        migrated.query("SELECT motors_kwh, wiper_samples, ext_temp FROM trip_minutes ORDER BY minute_ts LIMIT 1").use { c ->
            c.moveToFirst()
            assertEquals(0.31, c.getDouble(0), 1e-9)
            assertEquals(4, c.getInt(1))
            assertEquals(-3.5, c.getDouble(2), 1e-9)
        }
        migrated.query("SELECT type, passes, status, note FROM road_points").use { c ->
            c.moveToFirst()
            assertEquals("SPEED_BUMP", c.getString(0))
            assertEquals(3, c.getInt(1))
            assertEquals("CONFIRMED", c.getString(2))
            assertEquals("біля школи", c.getString(3))
        }
        // The open trip the recorder resumes after the update.
        migrated.query("SELECT open_trip_id, trip_start_ts, trip_start_soc, trip_start_mileage FROM last_state").use { c ->
            c.moveToFirst()
            assertEquals(1L, c.getLong(0))
            assertEquals(tripStart(TRIPS), c.getLong(1))
            assertEquals(64, c.getInt(2))
            assertEquals(12345.6, c.getDouble(3), 1e-9)
        }
    }

    /** What upstream 5.x writes from now on fits the migrated tables. */
    private fun assertUpstreamWritesFit(migrated: SupportSQLiteDatabase) {
        migrated.execSQL("UPDATE trips SET energy_source = 'bms_counter' WHERE id = 1")
        migrated.execSQL(
            "INSERT INTO trip_points (trip_id, timestamp, lat, lon, ext_temp, wiping, battery_power_w, battery_energy_wh, energy_run) " +
                "VALUES (1, 99, 50.0, 30.0, -2, 0, 18500.0, 412.5, 1700000000000)",
        )
        migrated.execSQL(
            "INSERT INTO battery_snapshots (timestamp, soc_start, soc_end, kwh_charged, soh_percent, charge_id, voltage_12v, ext_temp) " +
                "VALUES (2000, 60, 60, 0.0, 98.5, NULL, 12.6, -5)",
        )
        val cells = intArrayOf(3301, 3305, 3298, 3310)
        val temps = intArrayOf(-5, 18, 19)
        val cell = ContentValues().apply {
            put("cells_mv_blob", CellBlobCodec.encodeCellsMv(cells))
            put("temps_c_blob", CellBlobCodec.encodeTempsC(temps))
        }
        fillRequired(migrated, "cell_snapshots", cell)
        assertTrue(migrated.insert("cell_snapshots", SQLiteDatabase.CONFLICT_ABORT, cell) > 0L)
        migrated.query("SELECT cells_mv_blob, temps_c_blob FROM cell_snapshots").use { c ->
            c.moveToFirst()
            assertArrayEquals(cells, CellBlobCodec.decodeCellsMv(c.getBlob(0)))
            assertArrayEquals(temps, CellBlobCodec.decodeTempsC(c.getBlob(1)))
        }
        migrated.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_cell_snapshots_timestamp'").use { c ->
            assertEquals(1, c.count)
        }
    }

    // ---- a version 28 database filled the way the car's is ----

    private fun fillLikeTheCar(db: SupportSQLiteDatabase) {
        fillTrips(db)
        fillCharges(db)
        fillTheRest(db)
    }

    private fun fillTrips(db: SupportSQLiteDatabase) {
        val sources = listOf("energydata", "native_fallback", "recovered", "native_polling", "live")
        repeat(TRIPS) { i ->
            val start = tripStart(i)
            db.execSQL(
                "INSERT INTO trips (id, start_ts, end_ts, distance_km, kwh_consumed, kwh_per_100km, soc_start, soc_end, " +
                    "exterior_temp, exterior_temp_end, odometer_start_km, odometer_end_km, source, byd_id, cost, avg_speed_kmh) " +
                    "VALUES (${i + 1}, $start, ${start + 25 * MINUTE_MS}, 18.4, 4.1, 22.3, ${80 - i}, ${76 - i}, -3, -2, " +
                    "${12000.0 + i * 20}, ${12018.4 + i * 20}, '${sources[i % sources.size]}', " +
                    "${if (i % sources.size == 0) (1000 + i).toString() else "NULL"}, 11.07, 44.2)",
            )
            repeat(POINTS_PER_TRIP) { p ->
                db.execSQL(
                    "INSERT INTO trip_points (trip_id, timestamp, lat, lon, speed_kmh, altitude, ext_temp, wiping) " +
                        "VALUES (${i + 1}, ${start + p * 5_000L}, ${50.45 + p * 0.001}, ${30.52 + p * 0.001}, ${42.0 + p}, ${171.0 + p}, -3, 1)",
                )
            }
            repeat(MINUTES_PER_TRIP) { m ->
                db.execSQL(
                    "INSERT INTO trip_minutes (minute_ts, samples, motors_kwh, front_kwh, rear_kwh, regen_kwh, climate_kwh, other_kwh, " +
                        "peak_kw, min_kw, avg_speed, max_speed, soc, wiper_samples, ext_temp) " +
                        "VALUES (${start + m * MINUTE_MS}, 12, 0.31, 0.12, 0.19, 0.04, 0.05, 0.01, 61.0, -22.0, 43.0, 71, 79, 4, -3.5)",
                )
            }
        }
    }

    private fun fillCharges(db: SupportSQLiteDatabase) {
        repeat(CHARGES) { i ->
            val start = DAY0 + i * 3 * DAY_MS
            db.execSQL(
                "INSERT INTO charges (id, start_ts, end_ts, soc_start, soc_end, kwh_charged, kwh_charged_soc, max_power_kw, type, cost, " +
                    "status, merged_count, cost_manual, exterior_temp, detection_source, meter_kwh) " +
                    "VALUES (${i + 1}, $start, ${start + 6 * 60 * MINUTE_MS}, 22, 80, 41.5, 40.9, 7.2, 'AC', 179.28, " +
                    "'COMPLETED', 1, 1, -1, 'gun_state', 45.2)",
            )
            repeat(4) { p ->
                db.execSQL(
                    "INSERT INTO charge_points (charge_id, timestamp, power_kw, soc, bat_temp) " +
                        "VALUES (${i + 1}, ${start + p * 30 * MINUTE_MS}, 7.1, ${22 + p * 5}, 14)",
                )
            }
            db.execSQL(
                "INSERT INTO battery_snapshots (timestamp, odometer_km, soc_start, soc_end, kwh_charged, calculated_capacity_kwh, " +
                    "soh_percent, cell_delta_v, bat_temp_avg, charge_id) " +
                    "VALUES (${start + 6 * 60 * MINUTE_MS}, ${12000.0 + i * 300}, 22, 80, 41.5, 107.3, 98.7, 0.012, 14.0, ${i + 1})",
            )
        }
    }

    /** Settings, automation, places, the open trip, the fork's road points: a row or two in every other table. */
    private fun fillTheRest(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT INTO settings (key, value) VALUES ('battery_capacity_kwh', '108.8')")
        db.execSQL("INSERT INTO settings (key, value) VALUES ('ha_url', 'http://ha.test')")
        db.execSQL("INSERT INTO settings (key, value) VALUES ('kept_disabled_apps', '3')")
        db.execSQL("INSERT INTO idle_drains (start_ts, end_ts, soc_start, soc_end, kwh_consumed) VALUES ($DAY0, ${DAY0 + DAY_MS}, 80, 79, 1.1)")
        db.execSQL(
            "INSERT INTO automation_rules (name, enabled, trigger_logic, triggers, actions, cooldown_seconds, require_park, " +
                "confirm_before_execute, fire_once_per_trip, play_sound, trigger_count, created_at) " +
                "VALUES ('Зимовий старт', 1, 'AND', '[]', '[]', 600, 0, 0, 1, 0, 14, $DAY0)",
        )
        db.execSQL(
            "INSERT INTO automation_log (rule_id, rule_name, triggered_at, triggers_snapshot, actions_result, success) " +
                "VALUES (1, 'Зимовий старт', ${DAY0 + 1}, '{}', '[]', 1)",
        )
        db.execSQL("INSERT INTO places (name, lat, lon, radius_m, created_at) VALUES ('Дім', 50.45, 30.52, 150, $DAY0)")
        db.execSQL("INSERT INTO odometer_samples (mileage_km, total_elec_kwh, soc_percent, session_id, timestamp) VALUES (12000.0, 2500.5, 80, 1, $DAY0)")
        db.execSQL(
            "INSERT INTO last_state (id, ts, soc, mileage, total_elec, ignition, open_trip_id, trip_start_ts, trip_start_soc, " +
                "trip_start_mileage, trip_start_total_elec, trip_start_exterior_temp, energydata_available) " +
                "VALUES (1, ${tripStart(TRIPS) + MINUTE_MS}, 63, 12346.1, 2600.2, 1, 1, ${tripStart(TRIPS)}, 64, 12345.6, 2600.0, -2, 1)",
        )
        db.execSQL(
            "INSERT INTO vehicle_write_log (ts, actionName, dev, fid, requested, readback, status, validated) " +
                "VALUES ($DAY0, 'ambient_on', 1004, 1324621876, 2, 2, 0, 1)",
        )
        db.execSQL("INSERT INTO trip_tombstones (byd_id, start_ts) VALUES (999, $DAY0)")
        db.execSQL(
            "INSERT INTO tariff_periods (start_ts, home_rate, dc_rate, ac_loss_pct, dc_loss_pct, trip_rule, fuel_price_per_liter) " +
                "VALUES (0, 4.32, 12.5, 10.0, 5.0, 'home', NULL)",
        )
        db.execSQL("INSERT INTO counter_snapshots (ts, fuel_total, mileage_hev, mileage_ev, odometer, reason) VALUES ($DAY0, NULL, NULL, 12000.0, 12000.0, 'start')")
        db.execSQL(
            "INSERT INTO road_points (ts, last_ts, lat, lon, heading, type, passes, status, note) " +
                "VALUES ($DAY0, ${DAY0 + DAY_MS}, 50.4501, 30.5201, 87.0, 'SPEED_BUMP', 3, 'CONFIRMED', 'біля школи')",
        )
    
    }

    private fun rowCounts(db: SupportSQLiteDatabase): Map<String, Int> {
        val tables = mutableListOf<String>()
        db.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' " +
                "AND name NOT LIKE 'android_%' AND name != 'room_master_table'",
        ).use { c -> while (c.moveToNext()) tables += c.getString(0) }
        return tables.sorted().associateWith { t ->
            db.query("SELECT COUNT(*) FROM `$t`").use { c ->
                c.moveToFirst()
                c.getInt(0)
            }
        }
    }

    /** Fills the NOT NULL columns of [table] that [values] does not carry, by the column's type. */
    private fun fillRequired(db: SupportSQLiteDatabase, table: String, values: ContentValues) {
        db.query("PRAGMA table_info($table)").use { c ->
            val name = c.getColumnIndexOrThrow("name")
            val type = c.getColumnIndexOrThrow("type")
            val notNull = c.getColumnIndexOrThrow("notnull")
            val default = c.getColumnIndexOrThrow("dflt_value")
            val pk = c.getColumnIndexOrThrow("pk")
            while (c.moveToNext()) {
                val col = c.getString(name)
                val required = c.getInt(notNull) == 1 && c.getInt(pk) == 0 && c.isNull(default)
                if (!required || values.containsKey(col)) continue
                when (c.getString(type).uppercase()) {
                    "INTEGER" -> values.put(col, 1L)
                    "REAL" -> values.put(col, 0.0)
                    "BLOB" -> values.put(col, ByteArray(0))
                    else -> values.put(col, "REST")
                }
            }
        }
    }

    private fun tripStart(i: Int): Long = DAY0 + i * DAY_MS / 2

    private companion object {
        const val TRIPS = 40
        const val POINTS_PER_TRIP = 30
        const val MINUTES_PER_TRIP = 25
        const val CHARGES = 12
        const val MINUTE_MS = 60_000L
        const val DAY_MS = 24 * 60 * MINUTE_MS
        /** 1 September 2026, the car's first weeks on the fork. */
        const val DAY0 = 1_788_220_800_000L
    }
}
