package com.bydmate.app.domain.calculator

import com.bydmate.app.data.remote.DiParsData
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RangeMeasureLogTest {

    private class Lines : RangeSink {
        val out = ArrayList<Pair<String, String>>()
        override fun emit(tag: String, body: String) {
            out += tag to body
        }
    }

    private val noted = ArrayList<RangeStart>()
    private val lines = Lines()
    private val log = RangeMeasureLog({ ts -> noted.any { it.ts == ts } }, { noted += it }, lines)

    private fun data(soc: Int?, ext: Int? = -2, bat: Int? = 7, remain: Double? = 60.0): DiParsData {
        val d = mockk<DiParsData>()
        every { d.soc } returns soc
        every { d.exteriorTemp } returns ext
        every { d.avgBatTemp } returns bat
        every { d.batteryRemainKwh } returns remain
        return d
    }

    private fun estimate(rangeKm: Double = 250.0) = RangeEstimate(
        rangeKm = rangeKm, avgKwhPer100 = 25.0, capacityKwh = 93.5, remainingKwh = 62.5,
        breakdown = AvgBreakdown(24.0, null, 0.0, null, 24.0, 25.0, null),
    )

    @Test fun `a line for every percent of SOC the car goes down`() {
        for (soc in listOf(80, 80, 80, 79, 79, 78)) log.onTick(1_000L, 0.0, estimate(), data(soc))
        assertEquals(3, lines.out.size)
        assertTrue(lines.out.all { it.first == "RANGE" })
        assertTrue(lines.out.first().second.startsWith("soc=80 rng=250 rem=62.50 cap=93.5 "))
        assertTrue(lines.out.first().second.contains(" bms=60.0 ext=-2"))
    }

    @Test fun `no line while the car is off or there is no range`() {
        log.onTick(null, null, estimate(), data(80))
        log.onTick(1_000L, 0.0, null, data(80))
        log.onTick(1_000L, 0.0, estimate(), data(null))
        assertTrue(lines.out.isEmpty())
    }

    @Test fun `the next drive is logged from its first reading`() {
        log.onTick(1_000L, 0.0, estimate(), data(60))
        log.onTick(null, null, estimate(), data(60))
        log.onTick(9_000L, 0.0, estimate(), data(60))
        assertEquals(2, lines.out.size)
    }

    @Test fun `the first range of a session is noted as its start`() {
        log.onTick(1_000L, 0.2, estimate(250.0), data(80, ext = -2, bat = 7))
        log.onTick(1_000L, 9.0, estimate(240.0), data(79))
        val start = noted.single()
        assertEquals(1_000L, start.ts)
        assertEquals(250.0, start.rangeKm, 1e-9)
        assertEquals(62.5, start.remainingKwh, 1e-9)
        assertEquals(80, start.soc)
        assertEquals(-2, start.extTempC)
        assertEquals(7, start.batTempC)
    }

    @Test fun `a session already under way is not noted as a start`() {
        log.onTick(1_000L, 14.0, estimate(), data(70))
        assertTrue(noted.isEmpty())
        // a later tick of the same session does not make it a start either
        log.onTick(1_000L, 0.0, estimate(), data(69))
        assertTrue(noted.isEmpty())
    }

    @Test fun `a session noted before is not noted twice`() {
        noted += RangeStart(1_000L, 111.0, 1.0, 1.0, 1.0, 50, null, null)
        log.onTick(1_000L, 0.0, estimate(), data(80))
        assertEquals(1, noted.size)
        assertEquals(111.0, noted.single().rangeKm, 1e-9)
    }
}
