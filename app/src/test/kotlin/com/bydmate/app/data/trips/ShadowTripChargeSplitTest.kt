package com.bydmate.app.data.trips

import com.bydmate.app.data.local.dao.TripDao
import com.bydmate.app.data.local.dao.TripPointDao
import com.bydmate.app.data.local.entity.TripEntity
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A charge with the car on: BYD keeps one record for the drive to the charger, the charge and the
 * drive after it (2026-10-02: 289.8 km with two DC charges inside, SoC "82 -> 78"). The app's own
 * two legs stand for that record when they account for its distance.
 */
class ShadowTripChargeSplitTest {

    private class MemoryStore : PendingTripStore {
        val trips = mutableListOf<TripEntity>()
        val stops = mutableListOf<Long>()
        override fun all() = trips.toList()
        override fun add(trip: TripEntity) { trips.removeAll { it.startTs == trip.startTs }; trips += trip }
        override fun remove(startTs: Long) { trips.removeAll { it.startTs == startTs } }
        override fun chargeStops() = stops.toList()
        override fun addChargeStop(ts: Long) { stops += ts }
    }

    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private val store = MemoryStore()
    private val tripDao = mockk<TripDao>(relaxed = true)
    private var stored: List<TripEntity> = emptyList()
    private val resolver = ShadowTripResolver(store, tripDao, mockk<TripPointDao>(relaxed = true))

    init {
        coEvery { tripDao.getStartingBetween(any(), any()) } answers { stored }
    }

    private val toCharger = TripEntity(
        startTs = t0, endTs = t0 + 21 * min, distanceKm = 20.0, socStart = 60, socEnd = 41,
        odometerStartKm = 1000.0, odometerEndKm = 1020.0, source = TripSource.NATIVE_FALLBACK,
    )
    private val afterCharge = TripEntity(
        startTs = t0 + 28 * min, endTs = t0 + 59 * min, distanceKm = 30.0, socStart = 49, socEnd = 40,
        odometerStartKm = 1020.0, odometerEndKm = 1050.0, source = TripSource.NATIVE_FALLBACK,
    )

    /** BYD's record of the whole power cycle: 50 km from car-on to car-off. */
    private suspend fun legs(km: Double = 50.0) = resolver.legsOfChargeSplit(t0 - 1 * min, t0 + 59 * min, km)

    @Test
    fun `two waiting legs around a charge stop stand for the BYD record`() = runTest {
        resolver.add(toCharger)
        resolver.add(afterCharge)
        resolver.addChargeStop(t0 + 21 * min)
        assertEquals(listOf(t0, t0 + 28 * min), legs()!!.map { it.startTs })
    }

    @Test
    fun `a leg already saved as the app's own trip counts as well`() = runTest {
        stored = listOf(toCharger.copy(id = 7))
        resolver.add(afterCharge)
        resolver.addChargeStop(t0 + 21 * min)
        assertEquals(2, legs()!!.size)
    }

    @Test
    fun `without a charge stop inside the record it is imported as before`() = runTest {
        resolver.add(toCharger)
        resolver.add(afterCharge)
        assertNull(legs())
        resolver.addChargeStop(t0 - 3 * 60 * min)          // a stop of another day
        assertNull(legs())
    }

    @Test
    fun `legs that do not account for the record's distance leave the record alone`() = runTest {
        // The leg after the charge is missing: dropping BYD's record would lose 30 km.
        resolver.add(toCharger)
        resolver.addChargeStop(t0 + 21 * min)
        assertNull(legs())
    }

    @Test
    fun `a trip that already belongs to a BYD record is not a leg`() = runTest {
        stored = listOf(toCharger.copy(id = 7, bydId = 500, source = TripSource.ENERGYDATA))
        resolver.add(afterCharge)
        resolver.addChargeStop(t0 + 21 * min)
        assertNull(legs())
    }

    @Test
    fun `a leg outside the record's window is not counted`() = runTest {
        resolver.add(toCharger.copy(startTs = t0 - 90 * min, endTs = t0 - 70 * min))
        resolver.add(afterCharge)
        resolver.addChargeStop(t0 + 21 * min)
        assertNull(legs())
    }
}
