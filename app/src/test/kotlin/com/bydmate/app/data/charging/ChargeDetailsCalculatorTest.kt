package com.bydmate.app.data.charging

import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.local.entity.ChargeLimitVerdict
import com.bydmate.app.data.local.entity.ChargeSampleEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** The verdicts are checked on the car's own December charges, see [ChargeCurveFixtures]. */
class ChargeDetailsCalculatorTest {

    private fun analyze(name: String, context: ChargeContext = ChargeContext()) =
        ChargeDetailsCalculator.analyze(ChargeCurveFixtures.samples(name), context)!!

    @Test fun `5 Dec 10-32 the station holds the current at about 203 A`() {
        val d = analyze("20261205-1032").details
        assertEquals(ChargeLimitVerdict.STATION_CURRENT.name, d.limitVerdict)
        assertEquals(203.0, d.stationCeilingA!!, 2.0)
        assertEquals(185.0, d.stationCeilingKw!!, 3.0)
        assertEquals(204.3, d.iMaxA!!, 0.2)
        assertEquals(100, d.coveragePct)
    }

    @Test fun `12 Dec the station holds the current at about 173 A`() {
        val d = analyze("20261212-1328").details
        assertEquals(ChargeLimitVerdict.STATION_CURRENT.name, d.limitVerdict)
        assertEquals(173.0, d.stationCeilingA!!, 3.0)
    }

    @Test fun `13 Dec the current steps between levels`() {
        val d = analyze("20261213-1628").details
        assertEquals(ChargeLimitVerdict.STEPS.name, d.limitVerdict)
        assertEquals(300.0, d.iMaxA!!, 0.5)
        assertNotNull(d.stationCeilingA)
    }

    @Test fun `5 Dec 19-20 a wandering start and a long shelf at 128 A read as steps`() {
        val d = analyze("20261205-1920").details
        assertEquals(ChargeLimitVerdict.STEPS.name, d.limitVerdict)
        assertEquals(128.0, d.stationCeilingA!!, 2.0)
    }

    @Test fun `5 Dec 14-18 a long shelf at 140 A is the station, whatever came after`() {
        val d = analyze("20261205-1418").details
        assertEquals(ChargeLimitVerdict.STATION_CURRENT.name, d.limitVerdict)
        assertEquals(140.0, d.stationCeilingA!!, 2.0)
    }

    @Test fun `the tail above 90 percent is the car`() {
        for (name in ChargeCurveFixtures.ALL) {
            val a = analyze(name)
            a.samples.forEachIndexed { i, s ->
                if ((s.soc ?: 0) >= 90 && (s.hvA ?: 0.0) < -5.0 && a.modes[i] != SampleMode.SPARSE) {
                    assertEquals("$name at soc ${s.soc}", SampleMode.BMS, a.modes[i])
                }
            }
        }
    }

    @Test fun `a charge with a hole in it has no verdict and says how little it covers`() {
        val d = analyze("20261205-2256", ChargeContext(socStart = 8, socEnd = 99, kwhCharged = 98.0)).details
        assertEquals(ChargeLimitVerdict.UNKNOWN.name, d.limitVerdict)
        assertTrue("coverage ${d.coveragePct}", d.coveragePct < 50)
        assertNull(d.t1080S)
        assertNull(d.stationCeilingA)
    }

    @Test fun `the integral agrees with the energy the BMS counted`() {
        for (name in listOf("20261205-1032", "20261205-1920", "20261212-1328", "20261213-1628")) {
            val rows = ChargeCurveFixtures.rows(name)
            val firstCharging = rows.first { it.i < -5.0 }
            val counted = rows.last().remain - firstCharging.remain
            val integrated = analyze(name).details.kwhIntegrated!!
            assertTrue("$name integral $integrated counted $counted", abs(integrated - counted) / counted < 0.08)
        }
    }

    @Test fun `summary figures of a real charge`() {
        val d = analyze("20261205-1032").details
        assertEquals(900, d.vStart)
        assertEquals(914, d.vMax)
        assertEquals(24, d.batTMaxStart)       // raw 64 minus the 40 °C shift
        assertEquals(35, d.batTMaxPeak)
        assertEquals(19, d.batTMinStart)
        assertEquals(359.8, d.bmsAllowKwStart!!, 0.5)
        assertTrue(d.bmsAllowKwMin!! < 1.0)
        assertEquals(185.6, d.pMaxKw!!, 1.0)
        assertNull("it started at 53 %", d.t1080S)
        assertTrue(d.compressorWh!! > 20.0)
    }

    @Test fun `ten to eighty percent time needs the whole climb`() {
        fun s(t: Long, soc: Int) = ChargeSampleEntity(
            sessionKey = 1, ts = ChargeCurveFixtures.BASE_TS + t * 1000, soc = soc, hvV = 800, hvA = -200.0, gun = 3,
        )
        val climb = (0..14).map { s(it * 60L, 10 + it * 5) }                       // 10 % at 0 s, 80 % at 840 s
        assertEquals(840, ChargeDetailsCalculator.analyze(climb)!!.details.t1080S)
        val withHole = climb.filter { it.soc !in 40..50 }                         // a head unit nap in the middle
        assertNull(ChargeDetailsCalculator.analyze(withHole)!!.details.t1080S)
        val startedHigh = climb.drop(3)
        assertNull(ChargeDetailsCalculator.analyze(startedHigh)!!.details.t1080S)
    }

    @Test fun `nothing and almost nothing`() {
        assertNull(ChargeDetailsCalculator.analyze(emptyList()))
        val one = ChargeCurveFixtures.samples("20261205-1032").take(2)
        val d = ChargeDetailsCalculator.analyze(one)!!.details
        assertEquals(ChargeLimitVerdict.UNKNOWN.name, d.limitVerdict)
    }

    @Test fun `the charge row gets only what it lacks`() {
        val a = analyze("20261205-1032")
        val row = ChargeEntity(startTs = 1, socStart = 53, socEnd = 99, maxPowerKw = 7.0, exteriorTemp = -2)
        val filled = ChargeDetailsCalculator.fillCharge(row, a)
        assertEquals("kept", 7.0, filled.maxPowerKw!!, 0.0)
        assertEquals("kept", -2, filled.exteriorTemp)
        assertEquals(a.details.pAvgKw!!, filled.avgPowerKw!!, 1e-9)
        assertEquals(35.0, filled.batTempMax!!, 0.0)
        assertEquals(19.0, filled.batTempMin!!, 0.0)
        assertNotNull(filled.batTempAvg)
    }
}
