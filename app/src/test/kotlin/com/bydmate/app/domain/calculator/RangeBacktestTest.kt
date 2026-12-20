package com.bydmate.app.domain.calculator

import com.bydmate.app.data.local.entity.TripEntity
import com.bydmate.app.domain.prediction.SpeedClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeBacktestTest {

    private val hour = 3_600_000L

    /** [count] trips of [km] each at [per100], [gapMs] apart, at [speed] km/h. */
    @Suppress("LongParameterList") // test fixture builder with sensible defaults
    private fun trips(
        count: Int,
        km: Double = 10.0,
        per100: Double = 20.0,
        speed: Double = 50.0,
        gapMs: Long = hour,
        firstStart: Long = 0L,
        batTemp: Double? = null,
    ): List<TripEntity> = (0 until count).map { i ->
        val start = firstStart + i * (gapMs + (km / speed * hour).toLong())
        TripEntity(
            id = i + 1L,
            startTs = start,
            endTs = start + (km / speed * hour).toLong(),
            distanceKm = km,
            kwhConsumed = km * per100 / 100.0,
            avgSpeedKmh = speed,
            batTempMin = batTemp,
        )
    }

    @Test fun `a steady car is forecast exactly`() {
        val report = RangeBacktest.run(trips(120), RangeBacktest.Current(), "steady")
        val s = report.all!!
        assertTrue(s.n > 10)
        assertEquals(0.0, s.bias, 1e-9)
        assertEquals(0.0, s.mae, 1e-9)
        assertEquals(0.0, s.p90Pct, 1e-9)
    }

    @Test fun `a rise in consumption shows as a positive bias`() {
        val history = trips(60, per100 = 20.0)
        val later = trips(60, per100 = 30.0, firstStart = history.last().endTs!! + hour).map { it.copy(id = it.id + 1000) }
        val s = RangeBacktest.run(history + later, RangeBacktest.Window(150.0), "season change").all!!
        assertTrue("the app promised too much range: bias=${s.bias}", s.bias > 0.5)
        assertTrue(s.mae >= s.bias)
    }

    @Test fun `checkpoints are at least half the target apart and start after the history`() {
        val report = RangeBacktest.run(trips(120), RangeBacktest.Current(), "spacing")
        val times = report.checkpoints.map { it.startTs }
        // 10 km trips, a checkpoint every 50 km: every fifth trip, from the 41st trip on
        assertEquals(5, (times[1] - times[0]) / (hour + (10.0 / 50.0 * hour).toLong()))
        assertTrue(times.first() >= 41 * (hour + (10.0 / 50.0 * hour).toLong()))
    }

    @Test fun `no checkpoint where the next stretch is not yet driven`() {
        val report = RangeBacktest.run(trips(52), RangeBacktest.Current(), "tail")
        // the last checkpoint needs 100 km (10 trips) after it
        val last = report.checkpoints.maxOf { it.startTs }
        assertTrue(last <= trips(52)[42].startTs)
    }

    @Test fun `a trip that is not driving is not part of the history`() {
        val withNoise = trips(80) + TripEntity(id = 999, startTs = 5L, endTs = 6L, distanceKm = 0.0, kwhConsumed = 0.4) +
            TripEntity(id = 998, startTs = 7L, endTs = 8L, distanceKm = 5.0, kwhConsumed = null)
        assertEquals(
            RangeBacktest.run(trips(80), RangeBacktest.Current(), "x").checkpoints,
            RangeBacktest.run(withNoise, RangeBacktest.Current(), "x").checkpoints,
        )
    }

    @Test fun `the group of a checkpoint is the speed class of the stretch that followed`() {
        val slow = trips(60, speed = 30.0)
        val fast = trips(60, speed = 100.0, firstStart = slow.last().endTs!! + hour).map { it.copy(id = it.id + 1000) }
        val report = RangeBacktest.run(slow + fast, RangeBacktest.Window(150.0), "classes")
        assertNotNull(report.byClass[SpeedClass.CITY])
        assertNotNull(report.byClass[SpeedClass.HIGHWAY])
        assertNull(report.byClass[SpeedClass.MIXED]?.takeIf { it.n == 0 })
        assertEquals(report.all!!.n, report.byClass.values.sumOf { it.n })
    }

    @Test fun `cold starts are reported apart from warm ones`() {
        // trips an hour apart: never a long stand, so never cold; the warm group holds the checkpoints
        val warm = RangeBacktest.run(trips(120, batTemp = 5.0), RangeBacktest.Current(), "warm")
        assertNull(warm.cold)
        assertEquals(warm.all!!.n, warm.warm!!.n)
        // trips 5 h apart with a cold pack are cold starts
        val cold = RangeBacktest.run(trips(120, gapMs = 5 * hour, batTemp = 5.0), RangeBacktest.Current(), "cold")
        assertEquals(cold.all!!.n, cold.cold!!.n)
        assertNull(cold.warm)
        // without a battery temperature nothing can be said
        val unknown = RangeBacktest.run(trips(120, gapMs = 5 * hour), RangeBacktest.Current(), "unknown")
        assertNull(unknown.cold)
        assertNull(unknown.warm)
    }

    @Test fun `the window of 150 km is the formula the app runs`() {
        val mixed = trips(50, per100 = 18.0) + trips(70, per100 = 31.0, firstStart = 10_000 * hour).map { it.copy(id = it.id + 1000) }
        val current = RangeBacktest.run(mixed, RangeBacktest.Current(), "now")
        val window = RangeBacktest.run(mixed, RangeBacktest.Window(150.0), "w150")
        assertEquals(current.checkpoints, window.checkpoints)
    }

    @Test fun `a longer window forecasts from more history`() {
        val mixed = trips(50, per100 = 18.0) + trips(70, per100 = 31.0, firstStart = 10_000 * hour).map { it.copy(id = it.id + 1000) }
        val short = RangeBacktest.run(mixed, RangeBacktest.Window(150.0), "short").all!!
        val long = RangeBacktest.run(mixed, RangeBacktest.Window(3000.0), "long").all!!
        assertTrue("short ${short.mae} should follow the change faster than long ${long.mae}", short.mae < long.mae)
    }

    @Test fun `the 90th percentile is read from the sorted relative errors`() {
        val points = (1..10).map { RangeBacktest.Checkpoint(it.toLong(), predicted = 100.0 - it, actual = 100.0, speedClass = null, cold = null) }
        val s = RangeBacktest.stats(points)!!
        // relative errors 1..10 %, index 9 of 10 is 10 %
        assertEquals(10.0, s.p90Pct, 1e-9)
        assertEquals(5.5, s.maePct, 1e-9)
        assertEquals(5.5, s.mae, 1e-9)
        assertEquals(5.5, s.bias, 1e-9)
    }

    @Test fun `the table has a row for the run, each class and cold or warm starts`() {
        val text = RangeBacktest.table(listOf(RangeBacktest.run(trips(120), RangeBacktest.Current(), "now")))
        assertTrue(text.contains("now"))
        assertTrue(text.contains("mixed"))
        assertTrue(text.contains("cold start"))
        assertTrue(text.contains("warm start"))
    }

    @Test fun `no history gives an empty report, not an error`() {
        val report = RangeBacktest.run(emptyList(), RangeBacktest.Current(), "none")
        assertNull(report.all)
        assertTrue(RangeBacktest.table(listOf(report)).isNotBlank())
    }
}
