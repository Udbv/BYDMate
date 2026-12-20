package com.bydmate.app.domain.calculator

import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.bydmate.app.data.local.entity.TripEntity
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

/**
 * Runs the walk-forward range check on a real backup and prints the table. Skipped without a
 * backup: set `BYDMATE_RANGE_BACKUP` to a `bydmate.db`, or to an auto-backup `.zip` holding one.
 *
 * On the backup of 31 October 2026 (429 trips, 13 172 km) the numbers are those of
 * `range-forecast-calibration-report.md` section 4, and this test pins them. Any other backup is
 * only printed: a fresh one with November and December in it is the point of the exercise.
 *
 * The file is read only, trip rows only (no coordinates, no addresses are read or printed).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class RangeBacktestBackupTest {

    private fun backupFile(): File? {
        val path = System.getenv(ENV)?.takeIf { it.isNotBlank() } ?: return null
        val source = File(path).takeIf { it.isFile } ?: return null
        val dir = File(ApplicationProvider.getApplicationContext<android.content.Context>().cacheDir, "range-backup").apply {
            deleteRecursively()
            mkdirs()
        }
        val db = File(dir, "bydmate.db")
        if (!source.name.endsWith(".zip", ignoreCase = true)) {
            source.copyTo(db, overwrite = true)
            return db
        }
        return if (extractDb(source, db)) db else null
    }

    private fun extractDb(zipFile: File, target: File): Boolean = ZipFile(zipFile).use { zip ->
        val entry = zip.entries().asSequence().firstOrNull { it.name.endsWith("bydmate.db") }
        entry?.let { zip.getInputStream(it).use { input -> target.outputStream().use(input::copyTo) } }
        entry != null
    }

    private fun readTrips(file: File): List<TripEntity> {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val columns = db.rawQuery("PRAGMA table_info(trips)", null).use { c ->
                generateSequence { if (c.moveToNext()) c.getString(1) else null }.toSet()
            }
            fun col(name: String) = if (name in columns) name else "NULL"
            val sql = "SELECT id, start_ts, end_ts, distance_km, kwh_consumed, soc_start, soc_end, avg_speed_kmh, " +
                "${col("bat_temp_avg")}, ${col("bat_temp_min")}, ${col("exterior_temp")}, ${col("exterior_temp_end")}, " +
                "${col("source")} FROM trips ORDER BY start_ts"
            return db.rawQuery(sql, null).use { c ->
                generateSequence { if (c.moveToNext()) c else null }.map {
                    TripEntity(
                        id = c.getLong(0),
                        startTs = c.getLong(1),
                        endTs = c.getLongOrNull(2),
                        distanceKm = c.getDoubleOrNull(3),
                        kwhConsumed = c.getDoubleOrNull(4),
                        socStart = c.getDoubleOrNull(5)?.toInt(),
                        socEnd = c.getDoubleOrNull(6)?.toInt(),
                        avgSpeedKmh = c.getDoubleOrNull(7),
                        batTempAvg = c.getDoubleOrNull(8),
                        batTempMin = c.getDoubleOrNull(9),
                        exteriorTemp = c.getDoubleOrNull(10)?.toInt(),
                        exteriorTempEnd = c.getDoubleOrNull(11)?.toInt(),
                        source = c.getString(12) ?: "live",
                    )
                }.toList()
            }
        } finally {
            db.close()
        }
    }

    private fun android.database.Cursor.getDoubleOrNull(i: Int) = if (isNull(i)) null else getDouble(i)
    private fun android.database.Cursor.getLongOrNull(i: Int) = if (isNull(i)) null else getLong(i)

    @Test fun `walk-forward table on a backup`() {
        val file = backupFile()
        assumeTrue("set $ENV to a backup to run the walk-forward range check", file != null)
        val trips = readTrips(file!!)
        val totalKm = trips.sumOf { it.distanceKm ?: 0.0 }
        println("RANGE-BACKTEST backup: ${trips.size} trips, ${totalKm.toInt()} km")

        val settings = RangeBacktest.Settings(targetKm = 100.0)
        val windows = RangeBacktest.SECTION_4_WINDOWS.map { w ->
            RangeBacktest.run(trips, RangeBacktest.Window(w), "window ${w.toInt()} km (next 100 km)", settings)
        }
        val current = RangeBacktest.run(trips, RangeBacktest.Current(), "app formula, history only", settings)
        val withTemperature = RangeBacktest.run(
            trips, RangeBacktest.Current(useTemperature = true), "app formula, with temperature",
            settings.copy(useTemperature = true),
        )
        val next300 = RangeBacktest.run(
            trips, RangeBacktest.Window(300.0), "window 300 km (next 300 km)", RangeBacktest.Settings(targetKm = 300.0),
        )
        println(RangeBacktest.table(windows + current + withTemperature + next300))

        // The 150 km window is the formula the app runs, on any backup.
        assertEquals(windows[0].checkpoints, current.checkpoints)

        if (trips.size == BACKUP_31_OCT_TRIPS && Math.round(totalKm) == BACKUP_31_OCT_KM) {
            // Section 4 of the calibration report, "next 100 km", 99 checkpoints.
            val expected = listOf(
                //          bias   MAE   MAE%  p90%
                listOf(0.21, 2.73, 10.9, 25.0),
                listOf(0.14, 2.45, 9.8, 19.0),
                listOf(0.20, 2.45, 9.8, 19.0),
                listOf(0.52, 2.58, 10.2, 21.0),
                listOf(0.73, 2.78, 10.9, 23.0),
            )
            windows.zip(expected).forEach { (report, e) ->
                val s = report.all!!
                assertEquals(report.label, 99, s.n)
                assertEquals(report.label, e[0], s.bias, 0.006)
                assertEquals(report.label, e[1], s.mae, 0.006)
                assertEquals(report.label, e[2], s.maePct, 0.06)
                assertEquals(report.label, e[3], s.p90Pct, 0.6)
            }
            val s300 = next300.all!!
            assertEquals(50, s300.n)
            assertEquals(-0.04, s300.bias, 0.006)
            assertEquals(1.98, s300.mae, 0.006)
        }
    }

    private companion object {
        const val ENV = "BYDMATE_RANGE_BACKUP"
        const val BACKUP_31_OCT_TRIPS = 429
        const val BACKUP_31_OCT_KM = 13_172L
    }
}
