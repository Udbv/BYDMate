package com.bydmate.app.data.trips

import com.bydmate.app.data.local.EnergyDataDeadDetector
import com.bydmate.app.data.local.EnergyDataReader
import com.bydmate.app.data.local.dao.LastStateDao
import com.bydmate.app.data.local.dao.TripDao
import com.bydmate.app.data.local.entity.LastStateEntity
import com.bydmate.app.data.local.entity.TripEntity
import com.bydmate.app.data.remote.DiParsData
import com.bydmate.app.data.remote.diParsData
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-19: the car drives to a charger, is plugged in without being switched off, charges and
 * drives on. The ignition never drops, so the whole thing used to be one trip (2026-12-05: 225 km
 * with a 30-minute 18 -> 81 % charge inside, SoC 18 -> 8 %). The trip ends at the plug-in, the next
 * one starts at the first movement after the charge, and the charge is in neither.
 */
class TripRecorderChargeStopTest {

    private companion object {
        const val NONE = 1
        const val AC = 2
        const val DC = 3
    }

    private val s = 1_000L
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private var nowMs = t0
    private val saved = mutableListOf<TripEntity>()
    private val shadows = mutableListOf<TripEntity>()
    private val stops = mutableListOf<Long>()
    private val tripDao = mockk<TripDao>(relaxed = true).also {
        coEvery { it.insert(any()) } answers { saved += firstArg<TripEntity>(); saved.size.toLong() }
    }
    private val lastState = mockk<LastStateDao>(relaxed = true).also {
        coEvery { it.openTrip(any(), any(), any(), any(), any(), any()) } returns 1
    }

    private fun recorder(passive: Boolean = false) = TripRecorder(
        tripDao, lastState,
        mockk<EnergyDataReader> { every { isAvailable() } returns passive },
        mockk<EnergyDataDeadDetector>(relaxed = true),
        batteryCapacityKwh = { 100.0 },
        now = { nowMs },
        shadowSink = { shadows += it },
        onChargeStop = { stops += it },
    )

    private suspend fun TripRecorder.at(ms: Long, data: DiParsData) {
        nowMs = ms
        consume(data)
    }

    private fun driving(soc: Int, km: Double, elec: Double, speed: Int = 60) =
        diParsData(powerState = 2, soc = soc, mileage = km, totalElecConsumption = elec, speed = speed, power = 20.0,
            chargeGunState = 1).copy(chargerConnectState = 0, chargeConnectIndicator = 2)

    /** Standing with the car on; [gun]: 1 = none, 2 = AC, 3 = DC; [kw] flowing into the pack. */
    private fun standing(soc: Int, km: Double, elec: Double, gun: Int = NONE, kw: Double = 0.0) =
        diParsData(powerState = 2, soc = soc, mileage = km, totalElecConsumption = elec, speed = 0, power = -kw,
            chargeGunState = gun,
        ).copy(chargerConnectState = if (gun != NONE) 1 else 0, chargeConnectIndicator = if (gun != NONE) 1 else 2)

    /** Drive 20 km to the charger: SoC 60 -> 41, 5.0 kWh. Arrives at t0 + 20 min. */
    private suspend fun TripRecorder.driveToCharger() {
        at(t0, driving(60, 1000.0, 500.0, speed = 0))
        at(t0 + 1 * s, driving(60, 1000.1, 500.0))
        at(t0 + 20 * min, driving(41, 1020.0, 505.0))
    }

    /** Charge 41 -> 49 % from t0 + 21 min for six minutes, plug in from the first tick. */
    private suspend fun TripRecorder.charge(gun: Int = DC, kw: Double = 139.0) {
        val minutes = 6
        val from = t0 + 21 * min
        at(from, standing(41, 1020.0, 505.1, gun = gun))
        at(from + 10 * s, standing(41, 1020.0, 505.1, gun = gun, kw = kw))
        at(from + 40 * s, standing(42, 1020.0, 505.2, gun = gun, kw = kw))
        at(from + minutes * min, standing(49, 1020.0, 505.6, gun = gun, kw = kw))
    }

    /** Unplug, stand a moment, drive 30 km on: SoC 49 -> 40, 8.0 kWh. */
    private suspend fun TripRecorder.driveOn(from: Long = t0 + 28 * min) {
        at(from, standing(49, 1020.0, 505.7))
        at(from + 30 * s, driving(49, 1020.1, 505.7))
        at(from + 30 * min, driving(40, 1050.0, 513.7))
        at(from + 31 * min, diParsData(powerState = 0, soc = 40, mileage = 1050.0, totalElecConsumption = 513.7, speed = 0))
    }

    private fun assertLegs(trips: List<TripEntity>, secondStart: Long = t0 + 28 * min + 30 * s) {
        assertEquals("two trips: to the charger and after it", 2, trips.size)
        val (first, second) = trips
        assertEquals(t0, first.startTs)
        assertEquals("the trip ends at the plug-in", t0 + 21 * min, first.endTs)
        assertEquals(20.0, first.distanceKm!!, 1e-6)
        assertEquals(60, first.socStart)
        assertEquals(41, first.socEnd)
        assertEquals(5.1, first.kwhConsumed!!, 1e-6)
        assertEquals(1020.0, first.odometerEndKm!!, 1e-6)

        assertEquals("the next trip starts at the first movement after the charge", secondStart, second.startTs)
        assertEquals(30.0, second.distanceKm!!, 1e-6)
        assertEquals("its SoC starts after the charge", 49, second.socStart)
        assertEquals(40, second.socEnd)
        assertEquals("what the car drew while charging is not in the trip", 8.0, second.kwhConsumed!!, 1e-6)
        assertEquals(8.0 / 30.0 * 100.0, second.kwhPer100km!!, 1e-6)
        assertEquals(1020.0, second.odometerStartKm!!, 1e-6)
    }

    @Test
    fun `a DC charge with the car on cuts the drive into two trips`() = runTest {
        val rec = recorder()
        rec.driveToCharger()
        rec.charge()
        rec.driveOn()
        assertLegs(saved)
        assertEquals(listOf(t0 + 21 * min), stops)
    }

    @Test
    fun `an AC charge with the car on cuts the drive the same way`() = runTest {
        val rec = recorder()
        rec.driveToCharger()
        rec.charge(gun = AC, kw = 7.0)
        rec.driveOn()
        assertLegs(saved)
    }

    @Test
    fun `a passive device keeps both legs as shadow trips`() = runTest {
        val rec = recorder(passive = true)
        rec.driveToCharger()
        rec.charge()
        rec.driveOn()
        assertTrue(saved.isEmpty())
        assertLegs(shadows)
        assertEquals(listOf(t0 + 21 * min), stops)
    }

    @Test
    fun `a charger whose plug fids stay silent is seen by the energy flowing in`() = runTest {
        val rec = recorder()
        rec.driveToCharger()
        val from = t0 + 21 * min
        rec.at(from, standing(41, 1020.0, 505.1, kw = 139.0))
        rec.at(from + 5 * s, standing(41, 1020.0, 505.1, kw = 139.0))
        rec.at(from + 15 * s, standing(42, 1020.0, 505.2, kw = 139.0))
        rec.at(from + 6 * min, standing(49, 1020.0, 505.6, kw = 60.0))
        rec.driveOn()
        assertLegs(saved)
    }

    @Test
    fun `a short touch of the gun cuts nothing`() = runTest {
        val rec = recorder()
        rec.driveToCharger()
        // Plugged for 15 s, no energy, taken out again; the drive goes on.
        rec.at(t0 + 21 * min, standing(41, 1020.0, 505.1, gun = DC))
        rec.at(t0 + 21 * min + 15 * s, standing(41, 1020.0, 505.1, gun = DC))
        rec.at(t0 + 21 * min + 20 * s, standing(41, 1020.0, 505.1))
        rec.at(t0 + 22 * min, driving(41, 1020.1, 505.1))
        rec.at(t0 + 52 * min, driving(32, 1050.0, 513.1))
        rec.at(t0 + 53 * min, diParsData(powerState = 0, soc = 32, mileage = 1050.0, totalElecConsumption = 513.1, speed = 0))

        assertEquals(1, saved.size)
        assertEquals(t0, saved[0].startTs)
        assertEquals(50.0, saved[0].distanceKm!!, 1e-6)
        assertEquals(60, saved[0].socStart)
        assertEquals(32, saved[0].socEnd)
        assertTrue(stops.isEmpty())
    }

    @Test
    fun `regeneration while driving cuts nothing`() = runTest {
        val rec = recorder()
        rec.at(t0, driving(60, 1000.0, 500.0, speed = 0))
        rec.at(t0 + 1 * s, driving(60, 1000.1, 500.0))
        for (i in 1..30) {
            rec.at(t0 + i * min, diParsData(powerState = 2, soc = 60, mileage = 1000.1 + i, totalElecConsumption = 500.0,
                speed = 50, power = -40.0, chargeGunState = 1))
        }
        rec.at(t0 + 31 * min, diParsData(powerState = 0, soc = 60, mileage = 1030.1, totalElecConsumption = 500.0, speed = 0))
        assertEquals(1, saved.size)
        assertTrue(stops.isEmpty())
    }

    @Test
    fun `a charge on a parked car that never drove makes no trip out of the charge`() = runTest {
        val rec = recorder(passive = true)
        // Car switched on at the charger, charged 41 -> 80 %, switched off: no drive at all.
        rec.at(t0, standing(41, 1020.0, 505.0))
        rec.at(t0 + 1 * min, standing(41, 1020.0, 505.1, gun = DC, kw = 120.0))
        rec.at(t0 + 2 * min, standing(45, 1020.0, 505.2, gun = DC, kw = 120.0))
        rec.at(t0 + 30 * min, standing(80, 1020.0, 506.0, gun = DC, kw = 30.0))
        rec.at(t0 + 31 * min, diParsData(powerState = 0, soc = 80, mileage = 1020.0, totalElecConsumption = 506.0, speed = 0))

        assertTrue(stops.isEmpty())
        assertEquals("one standing session, as before", 1, shadows.size)
        assertEquals(0.0, shadows[0].distanceKm!!, 1e-6)
        assertNull(shadows[0].kwhPer100km)
    }

    @Test
    fun `a charge that is still running when the car is switched off leaves one trip to the charger`() = runTest {
        val rec = recorder()
        rec.driveToCharger()
        rec.charge()
        rec.at(t0 + 28 * min, diParsData(powerState = 0, soc = 49, mileage = 1020.0, totalElecConsumption = 505.6, speed = 0,
            chargeGunState = 3).copy(chargerConnectState = 1, chargeConnectIndicator = 1))

        val drives = saved.filter { (it.distanceKm ?: 0.0) > 0.0 }
        assertEquals(1, drives.size)
        assertEquals(t0 + 21 * min, drives[0].endTs)
        assertEquals(41, drives[0].socEnd)
        // The standing rest is the zero-km session any warm-up without a drive leaves.
        assertTrue(saved.filter { (it.distanceKm ?: 0.0) == 0.0 }.all { it.kwhPer100km == null })
    }

    @Test
    fun `a service restart in the middle of the charge still starts the next trip after it`() = runTest {
        val first = recorder()
        first.driveToCharger()
        first.at(t0 + 21 * min, standing(41, 1020.0, 505.1, gun = DC))
        first.at(t0 + 21 * min + 40 * s, standing(42, 1020.0, 505.2, gun = DC, kw = 139.0))
        assertEquals("the trip to the charger is closed before the restart", 1, saved.size)

        // The new process finds the trip that was opened at the plug-in: it has not moved.
        coEvery { lastState.getCurrent() } returns LastStateEntity(
            ts = t0 + 24 * min, soc = 45, mileage = 1020.0, totalElec = 505.4, openTripId = t0 + 21 * min + 40 * s,
            tripStartTs = t0 + 21 * min + 40 * s, tripStartSoc = 42, tripStartMileage = 1020.0, tripStartTotalElec = 505.2,
        )
        nowMs = t0 + 25 * min
        val second = recorder()
        second.reconcileColdStart()
        second.at(t0 + 25 * min, standing(46, 1020.0, 505.5, gun = DC, kw = 139.0))
        second.at(t0 + 27 * min, standing(49, 1020.0, 505.6, gun = DC, kw = 100.0))
        second.driveOn()

        assertLegs(saved)
        assertEquals("the restart cuts nothing a second time", listOf(t0 + 21 * min), stops)
    }

    @Test
    fun `a service restart before the charge was confirmed cuts the trip when the charge is seen again`() = runTest {
        val first = recorder()
        first.driveToCharger()
        first.at(t0 + 21 * min, standing(41, 1020.0, 505.1, gun = DC))
        assertTrue(saved.isEmpty())

        coEvery { lastState.getCurrent() } returns LastStateEntity(
            ts = t0 + 21 * min, soc = 41, mileage = 1020.0, totalElec = 505.1, openTripId = t0,
            tripStartTs = t0, tripStartSoc = 60, tripStartMileage = 1000.0, tripStartTotalElec = 500.0,
        )
        nowMs = t0 + 22 * min
        val second = recorder()
        second.reconcileColdStart()
        second.at(t0 + 22 * min, standing(43, 1020.0, 505.2, gun = DC, kw = 139.0))
        second.at(t0 + 23 * min, standing(44, 1020.0, 505.3, gun = DC, kw = 139.0))
        second.at(t0 + 27 * min, standing(49, 1020.0, 505.6, gun = DC, kw = 100.0))
        second.driveOn()

        assertEquals(2, saved.size)
        assertEquals(t0, saved[0].startTs)
        assertEquals("closed at the first tick the new process saw the charge", t0 + 22 * min, saved[0].endTs)
        assertEquals(20.0, saved[0].distanceKm!!, 1e-6)
        assertEquals(49, saved[1].socStart)
        assertEquals(30.0, saved[1].distanceKm!!, 1e-6)
        assertEquals(8.0, saved[1].kwhConsumed!!, 1e-6)
    }

    @Test
    fun `the open trip is reconciled once even when the import and the service both ask`() = runTest {
        coEvery { lastState.getCurrent() } returns LastStateEntity(
            ts = t0, soc = 40, mileage = 1050.0, totalElec = 513.7, openTripId = t0 - 30 * min,
            tripStartTs = t0 - 30 * min, tripStartSoc = 49, tripStartMileage = 1020.0, tripStartTotalElec = 505.7,
        )
        nowMs = t0 + 60 * min
        val rec = recorder()
        rec.reconcileColdStart()
        rec.reconcileColdStart()
        assertEquals(1, saved.size)
        coVerify(exactly = 1) { lastState.clearOpenTrip() }
    }
}
