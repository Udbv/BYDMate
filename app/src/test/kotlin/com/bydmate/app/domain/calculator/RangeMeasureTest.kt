package com.bydmate.app.domain.calculator

import com.bydmate.app.domain.prediction.PredictionLevel
import com.bydmate.app.domain.prediction.SpeedClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class RangeMeasureTest {

    private fun summary(
        forecastKwh: Double? = 20.0,
        actualKwh: Double? = 22.0,
        start: RangeStart? = null,
        cold: Boolean? = true,
    ) = RangeTripSummary(
        tripId = 42,
        source = "energydata",
        at = "2026-12-19T08:57",
        km = 126.34,
        minutes = 118,
        avgSpeedKmh = 64.2,
        socStart = 88,
        socEnd = 54,
        forecastKwh = forecastKwh,
        actualKwh = actualKwh,
        extStartC = -1,
        extMinC = -3.0,
        batStartC = start?.batTempC ?: 4,
        soakMs = 62 * 3_600_000L + 30 * 60_000L,
        cold = cold,
        speedClass = SpeedClass.MIXED,
        level = PredictionLevel.TEMP_SPEED,
        trainedOn = 14,
        rangeAtStartKm = start?.rangeKm ?: 287.4,
        rangeAtActualKm = RangeTripSummary.rangeAt(start?.remainingKwh ?: 82.1, 33.0),
        remainingAtStartKwh = start?.remainingKwh ?: 82.1,
        avgAtStart = start?.avgKwhPer100 ?: 28.6,
    )

    @Test fun `trip line has every column in a fixed order and no place or address`() {
        assertEquals(
            "id=42 src=energydata at=2026-12-19T08:57 km=126.3 min=118 v=64 soc=88-54 fc=20.0 act=22.0 dev=+10.0 " +
                "ext0=-1 extmin=-3 bat0=4 soak=3750m cold=1 cls=mixed lvl=temp_speed n=14 " +
                "rng0=287 rngact=249 rem0=82.1 avg0=28.6",
            summary().line(),
        )
    }

    @Test fun `trip line writes dashes for what is unknown`() {
        val line = RangeLines.trip(
            summary(forecastKwh = null, actualKwh = null, cold = null).copy(
                source = null, minutes = null, avgSpeedKmh = null, socStart = null, extStartC = null, extMinC = null,
                batStartC = null, soakMs = null, speedClass = null, level = null, trainedOn = null,
                rangeAtStartKm = null, rangeAtActualKm = null, remainingAtStartKwh = null, avgAtStart = null,
            ),
        )
        assertEquals(
            "id=42 src=- at=2026-12-19T08:57 km=126.3 min=- v=- soc=- fc=- act=- dev=- ext0=- extmin=- bat0=- " +
                "soak=- cold=? cls=- lvl=- n=- rng0=- rngact=- rem0=- avg0=-",
            line,
        )
    }

    @Test fun `numbers use a dot whatever the device language`() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale("uk", "UA"))
            assertTrue(summary().line().contains("km=126.3"))
            assertTrue(summary().line().contains("dev=+10.0"))
        } finally {
            Locale.setDefault(saved)
        }
    }

    @Test fun `deviation is actual against forecast like the trip card`() {
        assertEquals(10.0, summary(20.0, 22.0).deviationPct!!, 1e-9)
        assertEquals(-25.0, summary(20.0, 15.0).deviationPct!!, 1e-9)
        assertNull(summary(0.0, 5.0).deviationPct)
        assertNull(summary(null, 5.0).deviationPct)
    }

    @Test fun `range at the drive's own consumption is remaining energy over consumption`() {
        assertEquals(250.0, RangeTripSummary.rangeAt(75.0, 30.0)!!, 1e-9)
        assertNull(RangeTripSummary.rangeAt(null, 30.0))
        assertNull(RangeTripSummary.rangeAt(75.0, 0.0))
        assertNull(RangeTripSummary.rangeAt(-1.0, 30.0))
    }

    @Test fun `step line shows what the range was made of`() {
        val breakdown = AvgBreakdown(
            historical = 28.04, live = 31.5, liveWeight = 0.312, sessionKm = 14.23,
            blended = 36.0, avg = 33.0, bounds = 13.5..33.0,
        )
        assertEquals(
            "soc=71 rng=212 rem=70.00 cap=93.5 carry=-3.615 avg=33.0 hist=28.0 live=31.5 w=0.31 skm=14.2 pre=36.0 " +
                "bnd=upper lim=13.5-33.0 bms=65.9 ext=-2",
            RangeLines.step(71, 212.4, 70.0, 93.5, 33.0, breakdown, 65.93, -2),
        )
    }

    @Test fun `step line without a breakdown or readings keeps its columns`() {
        assertEquals(
            "soc=50 rng=300 rem=45.00 cap=90.0 carry=0.000 avg=15.0 hist=- live=- w=- skm=- pre=- bnd=none lim=- bms=- ext=-",
            RangeLines.step(50, 300.0, 45.0, 90.0, 15.0, null, null, null),
        )
    }

    @Test fun `bound hit tells which limit held the blend`() {
        fun hit(blended: Double, avg: Double, b: ClosedFloatingPointRange<Double>?) =
            AvgBreakdown(20.0, null, 0.0, null, blended, avg, b).boundHit
        assertEquals(BoundHit.NONE, hit(25.0, 25.0, 13.5..33.0))
        assertEquals(BoundHit.UPPER, hit(36.0, 33.0, 13.5..33.0))
        assertEquals(BoundHit.LOWER, hit(10.0, 13.5, 13.5..33.0))
        assertEquals(BoundHit.NONE, hit(25.0, 25.0, null))
    }

    @Test fun `a cold start is a cold pack after a long stand`() {
        assertEquals(true, ColdStart.isCold(14.0, 2 * 3_600_000L))
        assertEquals(true, ColdStart.isCold(-5.0, 60 * 3_600_000L))
    }

    @Test fun `a warm pack or a short stand is not a cold start`() {
        assertEquals(false, ColdStart.isCold(15.0, 10 * 3_600_000L))
        assertEquals(false, ColdStart.isCold(25.0, 10 * 3_600_000L))
        assertEquals(false, ColdStart.isCold(5.0, 2 * 3_600_000L - 1))
        assertEquals(false, ColdStart.isCold(5.0, 0L))
    }

    @Test fun `a cold start is unknown, not guessed, when an input is missing`() {
        assertNull(ColdStart.isCold(null, 10 * 3_600_000L))
        assertNull(ColdStart.isCold(5.0, null))
        assertNull(ColdStart.isCold(null, null))
    }

    @Test fun `the step gate lets through the first reading and each new low`() {
        val gate = StepGate()
        assertFalse(gate.accept(null))
        assertTrue(gate.accept(70))
        assertFalse(gate.accept(70))
        assertTrue(gate.accept(69))
        assertFalse(gate.accept(69))
        assertFalse(gate.accept(70))
        assertFalse(gate.accept(69))
        assertTrue(gate.accept(68))
    }

    @Test fun `the step gate starts again after a charge`() {
        val gate = StepGate()
        assertTrue(gate.accept(30))
        assertTrue(gate.accept(29))
        assertTrue(gate.accept(80))
        assertFalse(gate.accept(80))
        assertTrue(gate.accept(79))
    }

    @Test fun `the step gate starts again for the next drive`() {
        val gate = StepGate()
        assertTrue(gate.accept(60))
        gate.reset()
        assertTrue(gate.accept(60))
    }

    @Test fun `a range start survives its text form`() {
        val s = RangeStart(1_700_000_000_000L, 287.4, 82.1, 28.6, 93.5, 88, -1, 4)
        assertEquals(s.copy(rangeKm = 287.4), RangeStart.decode(s.encode()))
        val unknown = s.copy(extTempC = null, batTempC = null)
        assertEquals(unknown, RangeStart.decode(unknown.encode()))
    }

    @Test fun `a damaged range start is dropped`() {
        assertNull(RangeStart.decode(""))
        assertNull(RangeStart.decode("1;2;3"))
        assertNull(RangeStart.decode("a;b;c;d;e;f;g;h"))
    }

    @Test fun `a trip is matched to the newest session start before it`() {
        fun start(ts: Long) = RangeStart(ts, 300.0, 70.0, 23.0, 93.5, 80, null, null)
        val hour = 3_600_000L
        val starts = listOf(start(1 * hour), start(5 * hour), start(9 * hour))
        assertEquals(5 * hour, RangeStart.matching(starts, 6 * hour)?.ts)
        // the trip may be stored a moment before the app's own session notices the car
        assertEquals(9 * hour, RangeStart.matching(starts, 9 * hour - 60_000L)?.ts)
        // a session start long before is not "the start" of a later drive
        assertNull(RangeStart.matching(starts, 9 * hour + 7 * hour))
        assertNull(RangeStart.matching(emptyList(), 6 * hour))
    }
}
