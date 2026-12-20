package com.bydmate.app.data.charging

import com.bydmate.app.data.local.entity.ChargeSampleEntity
import com.bydmate.app.data.remote.DiParsData
import com.bydmate.app.data.remote.diParsData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargeSessionSamplerTest {

    private val t0 = ChargeCurveFixtures.BASE_TS

    @Suppress("LongParameterList") // a tick of the car, every field with its own default
    private fun tick(amps: Double, gun: Int? = 3, bms: Int? = 1, charger: Int? = null, v: Int = 900, soc: Int = 50): DiParsData =
        diParsData(soc = soc, chargeGunState = gun).copy(hvVoltage = v, hvCurrent = amps, bmsState = bms, chargerConnectState = charger)

    /** The fixture session as 1 s ticks, every tick going to [sampler]. */
    private fun feed(sampler: ChargeSessionSampler, name: String, from: Long = 0, to: Long = Long.MAX_VALUE) = runBlocking {
        for (s in ChargeCurveFixtures.samples(name, stepS = 1)) {
            val tS = (s.ts - t0) / 1000
            if (tS in from..to) sampler.onSample(ChargeCurveFixtures.data(rowOf(s)), s.ts)
        }
    }

    private fun rowOf(s: ChargeSampleEntity) = ChargeCurveFixtures.Row(
        0, s.soc!!, s.remainKwh!!, s.hvV!!, s.hvA!!, (s.bmsAllowKw!! * 10).toInt(), s.batTMax!! + 40, s.batTMin!! + 40,
        s.compressorW!!, s.gun!!, s.bmsState!!,
    )

    @Test fun `no session without a plug, nor with a plug and no current`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        sampler.onSample(tick(-120.0, gun = 1, bms = 0), t0)          // current, gun says no plug
        sampler.onSample(tick(0.4, gun = 3, bms = 0), t0 + 1_000)     // plug, nothing flows
        sampler.closeAndFlush(t0 + 2_000)
        assertEquals(0, dao.rows.size)
    }

    @Test fun `a DC session writes a row every 5 seconds and closes on the plug coming out`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        // 60 s of steady current, a tick a second.
        for (s in 0..59) sampler.onSample(tick(-200.0), t0 + s * 1000L)
        sampler.onSample(tick(0.0, gun = 1, bms = 0), t0 + 60_000)    // gun out: closes and flushes
        assertEquals(12, dao.rows.size)
        assertEquals(setOf(t0), dao.rows.map { it.sessionKey }.toSet())
        assertEquals(listOf(0L, 5_000L), dao.rows.take(2).map { it.ts - t0 })
        assertTrue(dao.rows.all { it.chargeId == null && it.gun == 3 })
    }

    @Test fun `an AC session writes a row every 30 seconds`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        for (s in 0..299) sampler.onSample(tick(-30.0, gun = 2, v = 400), t0 + s * 1000L)
        sampler.closeAndFlush(t0 + 300_000)
        assertEquals(10, dao.rows.size)
    }

    @Test fun `a jump of the current over 5 percent is written at once`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        sampler.onSample(tick(-200.0), t0)
        sampler.onSample(tick(-201.0), t0 + 2_000)   // 0.5 %: waits for the 5 s
        sampler.onSample(tick(-230.0), t0 + 3_000)   // 15 %: out of turn
        sampler.closeAndFlush(t0 + 4_000)
        assertEquals(listOf(0L, 3_000L), dao.rows.map { it.ts - t0 })
    }

    @Test fun `rows go to the database once a minute, not before`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        for (s in 0..50) sampler.onSample(tick(-200.0), t0 + s * 1000L)
        assertEquals(0, dao.rows.size)
        for (s in 51..61) sampler.onSample(tick(-200.0), t0 + s * 1000L)
        assertTrue(dao.rows.isNotEmpty())
    }

    @Test fun `ten minutes without current close the session, the next current opens a new one`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        sampler.onSample(tick(-200.0), t0)
        sampler.onSample(tick(0.2, bms = 15), t0 + 5_000)
        sampler.onSample(tick(0.2, bms = 15), t0 + 11 * 60_000L)
        assertEquals(2, dao.rows.size)                                  // first row and the drop to zero, flushed on close
        sampler.onSample(tick(-190.0), t0 + 30 * 60_000L)
        sampler.closeAndFlush(t0 + 31 * 60_000L)
        assertEquals(2, dao.rows.map { it.sessionKey }.toSet().size)
    }

    @Test fun `a process restarted mid-charge continues the same session`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val first = ChargeSessionSampler(dao)
        for (s in 0..130) first.onSample(tick(-200.0), t0 + s * 1000L)   // two minutes: a flush happened
        val saved = dao.rows.size
        assertTrue(saved > 0)
        val second = ChargeSessionSampler(dao)                           // new process, empty memory
        for (s in 140..200) second.onSample(tick(-200.0), t0 + s * 1000L)
        second.closeAndFlush(t0 + 201_000)
        assertEquals(setOf(t0), dao.rows.map { it.sessionKey }.toSet())
        assertTrue(dao.rows.size > saved)
    }

    @Test fun `a failing database loses nothing already written and the sampler goes on`() = runBlocking {
        val dao = FakeChargeSampleDao()
        val sampler = ChargeSessionSampler(dao)
        dao.failInserts = true
        for (s in 0..70) sampler.onSample(tick(-200.0), t0 + s * 1000L)
        assertEquals(0, dao.rows.size)
        dao.failInserts = false
        sampler.closeAndFlush(t0 + 71_000)
        assertTrue(dao.rows.size >= 14)
    }

    @Test fun `the six December charges are recorded from their first to their last minute`() {
        for (name in ChargeCurveFixtures.ALL) {
            val dao = FakeChargeSampleDao()
            val sampler = ChargeSessionSampler(dao)
            feed(sampler, name)
            runBlocking { sampler.closeAndFlush(t0 + 10_000_000L) }
            val raw = ChargeCurveFixtures.rows(name)
            val firstCharging = raw.first { it.i < -1.0 || it.bms == 1 }
            assertTrue(name, dao.rows.first().ts in t0..(t0 + firstCharging.tS * 1000))
            // The 22:56 charge has a 24 minute hole in its log: no ticks there, no rows.
            val minutesOfData = raw.zipWithNext().filter { (a, b) -> b.tS - a.tS <= 90 }.sumOf { (a, b) -> b.tS - a.tS }
            assertTrue("$name: rows ${dao.rows.size}", dao.rows.size >= minutesOfData / 5 * 8 / 10)
        }
    }
}
