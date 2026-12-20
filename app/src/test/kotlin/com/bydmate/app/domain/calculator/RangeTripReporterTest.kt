package com.bydmate.app.domain.calculator

import com.bydmate.app.data.local.entity.TripEntity
import com.bydmate.app.domain.prediction.PredictionLevel
import com.bydmate.app.domain.prediction.SpeedClass
import com.bydmate.app.domain.prediction.TripConditions
import com.bydmate.app.domain.prediction.TripForecast
import com.bydmate.app.domain.prediction.TripPrediction
import com.bydmate.app.domain.prediction.TripProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeTripReporterTest {

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val now = 1_800_000_000_000L

    private fun trip(id: Long, startAgo: Long, km: Double = 40.0, kwh: Double = 10.0, durationMin: Long = 50) = TripEntity(
        id = id,
        startTs = now - startAgo,
        endTs = now - startAgo + durationMin * 60_000L,
        distanceKm = km,
        kwhConsumed = kwh,
        kwhPer100km = kwh / km * 100.0,
        socStart = 80,
        socEnd = 70,
        exteriorTemp = 2,
        source = "energydata",
    )

    private fun card(trip: TripEntity, expectedKwh: Double? = 12.0) = TripForecast(
        conditions = TripConditions(2.0, null, trip.distanceKm!! / 0.8),
        profile = TripProfile(-1.0, 4.0, 0.0, 0.0),
        prediction = expectedKwh?.let { TripPrediction(it, 0.0, PredictionLevel.TEMP_SPEED, 9) },
        expectedKwh = expectedKwh,
        distanceKm = trip.distanceKm,
        actualKwh = trip.kwhConsumed,
        actualPer100 = trip.kwhPer100km,
        accuracy = null,
        trainedOn = 31,
    )

    private class Ledger(var touched: Boolean = false) : ReportedTrips {
        val ids = LinkedHashSet<Long>()
        override val untouched: Boolean get() = !touched
        override fun contains(id: Long) = id in ids
        override fun add(ids: Collection<Long>) {
            touched = true
            this.ids += ids
        }
    }

    private class Lines : RangeSink {
        val out = ArrayList<Pair<String, String>>()
        override fun emit(tag: String, body: String) {
            out += tag to body
        }
    }

    private fun reporter(
        trips: List<TripEntity>,
        ledger: Ledger,
        lines: Lines,
        starts: List<RangeStart> = emptyList(),
        forecast: suspend (TripEntity) -> TripForecast = { card(it) },
    ) = RangeTripReporter(
        trips = { trips },
        forecast = forecast,
        starts = { starts },
        reported = ledger,
        sink = lines,
        nowMs = { now },
    )

    @Test fun `each new trip gets one line, oldest first, and no trip twice`() = runBlocking {
        val trips = listOf(trip(2, 5 * hour), trip(1, 9 * hour), trip(3, 1 * hour))
        val ledger = Ledger(touched = true)
        val lines = Lines()
        val r = reporter(trips, ledger, lines)
        assertEquals(3, r.reportNew())
        assertEquals(listOf(1L, 2L, 3L), lines.out.map { it.second.substringAfter("id=").substringBefore(' ').toLong() })
        assertTrue(lines.out.all { it.first == RangeLines.TRIP_TAG })
        assertEquals(0, r.reportNew())
        assertEquals(3, lines.out.size)
    }

    @Test fun `a trip that arrives later is reported at the next check`() = runBlocking {
        val ledger = Ledger(touched = true)
        val lines = Lines()
        val stored = mutableListOf(trip(1, 9 * hour))
        val r = RangeTripReporter({ stored.toList() }, { card(it) }, { emptyList() }, ledger, lines, { now })
        assertEquals(1, r.reportNew())
        stored += trip(2, 2 * hour)
        assertEquals(1, r.reportNew())
        assertEquals(2, lines.out.size)
    }

    @Test fun `the first check does not write the whole history`() = runBlocking {
        val old = (1..30L).map { trip(it, (10 + it) * day) }
        val lastNight = trip(100, 6 * hour)
        val ledger = Ledger()
        val lines = Lines()
        val r = reporter(old + lastNight, ledger, lines)
        assertEquals(1, r.reportNew())
        assertTrue(lines.out.single().second.startsWith("id=100 "))
        // and the old ones are settled for good
        assertEquals(0, r.reportNew())
    }

    @Test fun `an open trip and a short move are not reported`() = runBlocking {
        val open = trip(1, 3 * hour).copy(endTs = null)
        val short = trip(2, 2 * hour, km = 0.4, kwh = 0.2)
        val lines = Lines()
        assertEquals(0, reporter(listOf(open, short), Ledger(touched = true), lines).reportNew())
        assertTrue(lines.out.isEmpty())
    }

    @Test fun `a trip whose forecast fails still gets its line, without a forecast`() = runBlocking {
        val lines = Lines()
        val r = reporter(listOf(trip(1, 3 * hour)), Ledger(touched = true), lines, forecast = { error("boom") })
        assertEquals(1, r.reportNew())
        val body = lines.out.single().second
        assertTrue(body, body.contains(" fc=- "))
        assertTrue(body, body.contains(" act=10.0 "))
    }

    @Test fun `a check that cannot read the trips writes nothing and does not throw`() = runBlocking {
        val lines = Lines()
        val r = RangeTripReporter({ error("db closed") }, { card(it) }, { emptyList() }, Ledger(touched = true), lines, { now })
        assertEquals(0, r.reportNew())
        assertTrue(lines.out.isEmpty())
    }

    @Test fun `the summary joins the card, the stored range at the start and the standing time`() {
        val earlier = trip(1, 30 * hour)
        val t = trip(2, 5 * hour, km = 50.0, kwh = 15.0)
        val start = RangeStart(t.startTs - 60_000L, 300.0, 75.0, 25.0, 93.5, 80, 2, 6)
        val s = RangeTripReporter.summarize(t, card(t, expectedKwh = 12.0), listOf(earlier, t), start)
        assertEquals(2L, s.tripId)
        assertEquals(12.0, s.forecastKwh!!, 1e-9)
        assertEquals(15.0, s.actualKwh!!, 1e-9)
        assertEquals(25.0, s.deviationPct!!, 1e-9)
        assertEquals(300.0, s.rangeAtStartKm!!, 1e-9)
        // 75 kWh at the drive's own 30 kWh/100 km
        assertEquals(250.0, s.rangeAtActualKm!!, 1e-9)
        assertEquals(6, s.batStartC)
        assertEquals(-1.0, s.extMinC!!, 1e-9)
        // the standing time is from the end of the earlier trip to the start of this one
        assertEquals(t.startTs - earlier.endTs!!, s.soakMs)
        assertEquals(true, s.cold)
        assertEquals(SpeedClass.of(50.0 / 0.8), s.speedClass)
        assertEquals(PredictionLevel.TEMP_SPEED, s.level)
        assertEquals(31, s.trainedOn)
    }

    @Test fun `without a noted start the range columns are empty and the cold start unknown`() {
        val t = trip(2, 5 * hour)
        val s = RangeTripReporter.summarize(t, card(t), listOf(trip(1, 30 * hour), t), null)
        assertNull(s.rangeAtStartKm)
        assertNull(s.rangeAtActualKm)
        assertNull(s.batStartC)
        assertNull(s.cold)
    }

    @Test fun `the first trip on record has no standing time`() {
        val t = trip(1, 5 * hour)
        assertNull(RangeTripReporter.soakBefore(t, listOf(t)))
    }

    @Test fun `a trip with no forecast keeps what it knows`() {
        val t = trip(1, 5 * hour)
        val s = RangeTripReporter.summarize(t, RangeTripReporter.noForecast(t), listOf(t), null)
        assertNull(s.forecastKwh)
        assertNull(s.deviationPct)
        assertEquals(10.0, s.actualKwh!!, 1e-9)
        assertFalse(s.line().contains("lvl=temp"))
    }
}
