package com.bydmate.app.domain.calculator

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The parts of the consumption the trip journal reports, and that reading them changes nothing. */
class RangeAvgSourceBreakdownTest {

    private fun source(
        historical: Double,
        live: Double?,
        sessionKm: Double,
        bounds: ClosedFloatingPointRange<Double>? = null,
    ) = RangeAvgSource(
        historicalProvider = { historical },
        liveAvgProvider = { live },
        sessionKmProvider = { sessionKm },
        boundsProvider = { bounds },
    )

    @Test fun `nothing is reported before the first answer`() {
        assertNull(source(20.0, null, 0.0).lastBreakdown)
    }

    @Test fun `without live data the blend is the historical part`() = runBlocking {
        val s = source(historical = 21.0, live = null, sessionKm = 0.0)
        val avg = s.recentAvgConsumption()
        val b = s.lastBreakdown!!
        assertEquals(21.0, avg, 1e-9)
        assertEquals(21.0, b.historical, 1e-9)
        assertNull(b.live)
        assertEquals(0.0, b.liveWeight, 1e-9)
        assertNull(b.sessionKm)
        assertEquals(21.0, b.blended, 1e-9)
        assertEquals(avg, b.avg, 1e-9)
        assertEquals(BoundHit.NONE, b.boundHit)
    }

    @Test fun `with live data the weight and the session distance are reported`() = runBlocking {
        val s = source(historical = 20.0, live = 30.0, sessionKm = 14.0)
        val avg = s.recentAvgConsumption()
        val b = s.lastBreakdown!!
        assertEquals(22.5, avg, 1e-9)
        assertEquals(20.0, b.historical, 1e-9)
        assertEquals(30.0, b.live!!, 1e-9)
        assertEquals(0.25, b.liveWeight, 1e-9)
        assertEquals(14.0, b.sessionKm!!, 1e-9)
        assertEquals(22.5, b.blended, 1e-9)
    }

    @Test fun `a limit that held the blend is reported with the blend before it`() = runBlocking {
        val s = source(historical = 20.0, live = 60.0, sessionKm = 100.0, bounds = 13.5..33.0)
        val avg = s.recentAvgConsumption()
        val b = s.lastBreakdown!!
        assertEquals(33.0, avg, 1e-9)
        assertEquals(40.0, b.blended, 1e-9)
        assertEquals(33.0, b.avg, 1e-9)
        assertEquals(13.5..33.0, b.bounds)
        assertEquals(BoundHit.UPPER, b.boundHit)
    }

    @Test fun `the breakdown follows the latest answer`() = runBlocking {
        var historical = 20.0
        val s = RangeAvgSource(
            historicalProvider = { historical },
            liveAvgProvider = { null },
            sessionKmProvider = { 0.0 },
        )
        s.recentAvgConsumption()
        historical = 25.0
        s.recentAvgConsumption()
        assertEquals(25.0, s.lastBreakdown!!.historical, 1e-9)
    }

    @Test fun `the range estimate carries the breakdown of its consumption`() = runBlocking {
        val avg = source(historical = 20.0, live = 30.0, sessionKm = 25.0)
        val calc = RangeCalculator(
            buffer = avg,
            capacityProvider = { 90.0 },
            socInterpolator = SocInterpolator(BreakdownNoOpPrefs()),
        )
        val e = calc.estimateDetailed(soc = 50, totalElecKwh = null)!!
        assertNotNull(e.breakdown)
        assertEquals(e.avgKwhPer100, e.breakdown!!.avg, 1e-9)
        assertEquals(0.5, e.breakdown!!.liveWeight, 1e-9)
    }

    @Test fun `a source that keeps no breakdown leaves the estimate without one`() = runBlocking {
        val calc = RangeCalculator(
            buffer = object : ConsumptionAvgSource {
                override suspend fun recentAvgConsumption(): Double = 20.0
            },
            capacityProvider = { 90.0 },
            socInterpolator = SocInterpolator(BreakdownNoOpPrefs()),
        )
        assertNull(calc.estimateDetailed(soc = 50, totalElecKwh = null)!!.breakdown)
    }
}

private class BreakdownNoOpPrefs : SocInterpolatorPrefs {
    override fun load(): SocInterpolatorState? = null
    override fun save(state: SocInterpolatorState) {
        // nothing is kept
    }
    override fun clear() {
        // nothing is kept
    }
}
