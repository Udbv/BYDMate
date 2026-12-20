package com.bydmate.app.ui.charges

import com.bydmate.app.data.charging.ChargeCurveFixtures
import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.local.entity.ChargeSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeChartModelTest {
    private val t0 = ChargeCurveFixtures.BASE_TS

    private fun s(sec: Long, soc: Int? = 50, a: Double? = -200.0, v: Int? = 900) =
        ChargeSampleEntity(sessionKey = 1, ts = t0 + sec * 1000, soc = soc, hvA = a, hvV = v, gun = 3)

    @Test fun `power is volts times amps, zero while the pack gives energy back`() {
        assertEquals(180.0, CurveSeries.POWER.valueOf(s(0)) ?: 0.0, 1e-9)
        assertEquals(0.0, CurveSeries.POWER.valueOf(s(0, a = 0.5)) ?: -1.0, 1e-9)
        assertNull(CurveSeries.POWER.valueOf(s(0, a = null)))
        assertEquals(200.0, CurveSeries.CURRENT.valueOf(s(0)) ?: 0.0, 1e-9)
    }

    @Test fun `a hole in the data breaks the line instead of joining across`() {
        val samples = listOf(s(0), s(5), s(10), s(1_500), s(1_505))   // the head unit slept for 25 minutes
        val runs = ChargeChartModel(samples, ChartAxis.TIME).runs(CurveSeries.POWER)
        assertEquals(listOf(3, 2), runs.map { it.size })
        assertEquals(listOf(0, 1, 2), runs[0].map { it.index })
    }

    @Test fun `a missing reading breaks the line too, and the other curves go on`() {
        val samples = listOf(s(0), s(5, a = null), s(10), s(15))
        val model = ChargeChartModel(samples, ChartAxis.TIME)
        assertEquals(listOf(1, 2), model.runs(CurveSeries.POWER).map { it.size })
        assertEquals(listOf(4), model.runs(CurveSeries.SOC).map { it.size })
    }

    @Test fun `on the SoC axis a sample with no SoC is skipped and the range is the SoC's`() {
        val samples = listOf(s(0, soc = 20), s(5, soc = null), s(10, soc = 30))
        val model = ChargeChartModel(samples, ChartAxis.SOC)
        assertEquals(20.0..30.0, model.xRange)
        assertEquals(listOf(1, 1), model.runs(CurveSeries.POWER).map { it.size })
    }

    @Test fun `a touch picks the nearest sample`() {
        val model = ChargeChartModel(listOf(s(0), s(10), s(100)), ChartAxis.TIME)
        assertEquals(0, model.nearest(0.0))
        assertEquals(1, model.nearest(0.12))
        assertEquals(2, model.nearest(1.5))
        assertNull(ChargeChartModel(emptyList(), ChartAxis.TIME).nearest(0.5))
    }

    @Test fun `no curve and a partial curve are told apart`() {
        assertTrue(ChargePageUiState(samples = emptyList()).noCurve)
        val details = ChargeDetailsEntity(chargeId = 1, startedTs = 0, endedTs = 1, coveragePct = 40)
        assertTrue(ChargePageUiState(samples = listOf(s(0)), details = details).partial)
        assertTrue(!ChargePageUiState(samples = listOf(s(0)), details = details.copy(coveragePct = 100)).partial)
    }

    @Test fun `the csv has a summary, a header and a row per sample, with no coordinates`() {
        val charge = ChargeEntity(id = 7, startTs = t0, socStart = 20, socEnd = 80, kwhCharged = 40.0, type = "DC", lat = 50.0, lon = 30.0)
        val csv = ChargeCsv.build(charge, null, listOf(s(0), s(5)))
        val lines = csv.trim().lines()
        assertEquals(4, lines.size)
        assertTrue(lines[0].startsWith("# charge 7 DC soc 20->80"))
        assertEquals(ChargeCsv.HEADER, lines[1])
        assertEquals(16, lines[2].split(',').size)
        assertTrue(!csv.contains("50.0") && !csv.contains("30.0"))
    }
}
