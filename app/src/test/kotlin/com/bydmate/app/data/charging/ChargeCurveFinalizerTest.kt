package com.bydmate.app.data.charging

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.bydmate.app.data.local.database.AppDatabase
import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.repository.ChargeRepository
import com.bydmate.app.data.repository.SettingsRepository
import com.bydmate.app.util.AppStrings
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The curve and the charge row meet in a real (in-memory) database, with the real queries. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ChargeCurveFinalizerTest {
    private lateinit var db: AppDatabase
    private lateinit var sampler: ChargeSessionSampler
    private lateinit var finalizer: ChargeCurveFinalizer
    private val sent = mutableListOf<Pair<Long, String>>()
    private var summaryOn = true
    private val t0 = ChargeCurveFixtures.BASE_TS

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        sampler = ChargeSessionSampler(db.chargeSampleDao())
        val settings = mockk<SettingsRepository>()
        coEvery { settings.isTgChargeSummaryEnabled() } answers { summaryOn }
        val strings = mockk<AppStrings>()
        every { strings.get(any(), *anyVararg()) } answers { "s${firstArg<Int>()}" }
        finalizer = ChargeCurveFinalizer(
            sampler, db.chargeSampleDao(), db.chargeDetailsDao(), ChargeRepository(db.chargeDao()), settings,
            object : ChargeSummarySink { override suspend fun send(chargeId: Long, text: String) { sent += chargeId to text } },
            strings,
        )
    }

    @After fun tearDown() = db.close()

    private fun record(name: String) = runBlocking {
        for (s in ChargeCurveFixtures.samples(name, stepS = 1)) {
            sampler.onSample(ChargeCurveFixtures.data(
                ChargeCurveFixtures.Row(0, s.soc!!, s.remainKwh!!, s.hvV!!, s.hvA!!, (s.bmsAllowKw!! * 10).toInt(),
                    s.batTMax!! + 40, s.batTMin!! + 40, s.compressorW!!, s.gun!!, s.bmsState!!),
            ), s.ts)
        }
        // The plug comes out.
        sampler.onSample(ChargeCurveFixtures.data(ChargeCurveFixtures.Row(0, 99, 98.0, 900, 0.0, 0, 80, 70, 0, 1, 0)), t0 + 4_000_000)
    }

    private fun chargeRow(type: String = "DC", socStart: Int = 53, socEnd: Int = 99) = runBlocking {
        db.chargeDao().insert(ChargeEntity(startTs = t0 + 4_000_000, endTs = t0 + 4_000_000, socStart = socStart, socEnd = socEnd, kwhCharged = 47.0, type = type))
    }

    @Test fun `the curve is handed to the charge row, summed up and the row filled`() = runBlocking {
        record("20261205-1032")
        val id = chargeRow()
        val out = finalizer.onChargeCreated(id, t0 + 4_001_000)
        assertTrue(out.toString(), out is ChargeCurveFinalizer.Outcome.Linked)
        assertTrue(db.chargeSampleDao().countByCharge(id) > 100)
        assertNull(db.chargeSampleDao().lastUnlinked())
        val details = db.chargeDetailsDao().getByCharge(id)!!
        assertEquals("STATION_CURRENT", details.limitVerdict)
        val row = db.chargeDao().getById(id)!!
        assertEquals(details.pMaxKw!!, row.maxPowerKw!!, 1e-9)
        assertNotNull(row.batTempMax)
        assertEquals(1, sent.size)
        assertEquals(id, sent.single().first)
    }

    @Test fun `a switched-off summary is not sent, an AC charge never sends one`() = runBlocking {
        record("20261205-1032")
        summaryOn = false
        finalizer.onChargeCreated(chargeRow(), t0 + 4_001_000)
        assertEquals(0, sent.size)
        summaryOn = true
        // AC: a gun-2 session.
        val dao = db.chargeSampleDao()
        dao.insertAll(ChargeCurveFixtures.samples("20261212-1328").take(40).map { it.copy(sessionKey = 5, ts = it.ts + 20_000_000, gun = 2) })
        val ac = chargeRow(type = "AC", socStart = 24, socEnd = 40)
        finalizer.onChargeCreated(ac, t0 + 20_100_000)
        assertEquals(0, sent.size)
    }

    @Test fun `a night charge with no samples leaves the row alone`() = runBlocking {
        val id = chargeRow()
        assertEquals(ChargeCurveFinalizer.Outcome.NoSamples, finalizer.onChargeCreated(id, t0 + 4_001_000))
        assertNull(db.chargeDetailsDao().getByCharge(id))
        assertEquals(0, sent.size)
    }

    @Test fun `samples of another time or another SoC range are not taken for this charge`() = runBlocking {
        record("20261205-1032")
        val old = chargeRow()
        assertEquals(ChargeCurveFinalizer.Outcome.NotThisCharge, finalizer.onChargeCreated(old, t0 + 4_000_000 + ChargeCurveFinalizer.MAX_AGE_MS + 60_000))
        val other = chargeRow(socStart = 10, socEnd = 30)
        assertEquals(ChargeCurveFinalizer.Outcome.NotThisCharge, finalizer.onChargeCreated(other, t0 + 4_001_000))
        assertNotNull(db.chargeSampleDao().lastUnlinked())
    }

    @Test fun `deleting the charge deletes its curve and its details`() = runBlocking {
        record("20261212-1328")
        val id = chargeRow(socStart = 24, socEnd = 94)
        finalizer.onChargeCreated(id, t0 + 4_001_000)
        assertTrue(db.chargeSampleDao().countByCharge(id) > 0)
        db.chargeDao().delete(db.chargeDao().getById(id)!!)
        assertEquals(0, db.chargeSampleDao().getCount())
        assertEquals(0, db.chargeDetailsDao().getCount())
    }

    @Test fun `thinning keeps DC at 15 s and AC at 2 min after 180 days, never touches newer rows`() = runBlocking {
        val dao = db.chargeSampleDao()
        val dc = (0 until 120).map { com.bydmate.app.data.local.entity.ChargeSampleEntity(sessionKey = 1, ts = 1_500_000 + it * 5_000L, gun = 3) }
        val ac = (0 until 240).map { com.bydmate.app.data.local.entity.ChargeSampleEntity(sessionKey = 2, ts = 12_000_000 + it * 30_000L, gun = 2) }
        val fresh = (0 until 10).map { com.bydmate.app.data.local.entity.ChargeSampleEntity(sessionKey = 3, ts = 900_000_000L + it * 5_000L, gun = 3) }
        dao.insertAll(dc + ac + fresh)
        dao.thinOldDc(500_000_000L, 15_000L)
        dao.thinOldAc(500_000_000L, 120_000L)
        assertEquals(40, dao.getBySession(1).size)
        assertEquals(60, dao.getBySession(2).size)
        assertEquals(10, dao.getBySession(3).size)
        assertEquals(110, dao.deleteUnlinkedBefore(Long.MAX_VALUE))
        assertEquals(0, dao.getCount())
    }
}
