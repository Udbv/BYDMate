package com.bydmate.app.data.local

import android.content.Context
import com.bydmate.app.data.local.dao.IdleDrainDao
import com.bydmate.app.data.local.dao.TripDao
import com.bydmate.app.data.local.dao.TripPointDao
import com.bydmate.app.data.local.dao.TripTombstoneDao
import com.bydmate.app.data.local.entity.TripEntity
import com.bydmate.app.data.local.entity.TripTombstoneEntity
import com.bydmate.app.data.repository.LastSessionRepository
import com.bydmate.app.data.repository.SettingsRepository
import com.bydmate.app.data.repository.TripRepository
import com.bydmate.app.data.trips.ShadowTripResolver
import com.bydmate.app.data.trips.TripSource
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A charge with the car on: BYD's one record over the drive to the charger, the charge and the
 * drive after it is not imported when the app's own two legs stand for it.
 */
class HistoryImporterChargeSplitTest {

    private val energyDataReader = mockk<EnergyDataReader>(relaxed = true)
    private val tripRepository = mockk<TripRepository>(relaxed = true)
    private val tripDao = mockk<TripDao>(relaxed = true)
    private val settingsRepository = mockk<SettingsRepository>(relaxed = true)
    private val tombstones = mockk<TripTombstoneDao>(relaxed = true)
    private val resolver = mockk<ShadowTripResolver>(relaxed = true)
    private val nowMs = 1_794_000_000_000L
    private val nowSec = nowMs / 1000L
    private var reconciled = 0

    private fun importer() = HistoryImporter(
        context = mockk<Context>(relaxed = true),
        energyDataReader = energyDataReader,
        tripRepository = tripRepository,
        tripDao = tripDao,
        tripPointDao = mockk<TripPointDao>(relaxed = true),
        idleDrainDao = mockk<IdleDrainDao>(relaxed = true),
        settingsRepository = settingsRepository,
        lastSessionRepository = mockk<LastSessionRepository>(relaxed = true),
        tripTombstoneDao = tombstones,
        costCalculator = mockk(relaxed = true),
        odometerMarks = mockk(relaxed = true),
        vehicleKind = com.bydmate.app.data.nativestack.kindMonitor(),
        counterSnapshotDao = mockk(relaxed = true),
        counterSnapshotWriter = mockk(relaxed = true),
        lastStateDao = mockk(relaxed = true),
        shadowTrips = resolver,
        beforeImport = { reconciled++ },
    ).also { it.clock = { nowMs } }

    /** 2026-12-05: one BYD record 19:16-22:58, 225 km, with a 30-min DC charge 1.3 km after its start. */
    private val record = BydTripRecord(
        id = 900L, startTimestamp = nowSec - 4 * 3600L, endTimestamp = nowSec - 600L,
        duration = 4 * 3600L - 600L, tripKm = 225.2, electricityKwh = 65.6,
    )
    private val legs = listOf(
        TripEntity(startTs = record.startTimestamp * 1000L + 30_000L, distanceKm = 1.3, source = TripSource.NATIVE_FALLBACK),
        TripEntity(startTs = record.startTimestamp * 1000L + 34 * 60_000L, distanceKm = 223.9, source = TripSource.NATIVE_FALLBACK),
    )

    init {
        coEvery { settingsRepository.getLastEnergyImportTs() } returns nowSec - 8 * 3600L
        coEvery { settingsRepository.isEnergyIdsRecycled() } returns true
        coEvery { settingsRepository.getBatteryCapacity() } returns 100.0
        every { energyDataReader.peekSourceChanged(any()) } returns true
        coEvery { energyDataReader.readTripsSince(any()) } returns listOf(record)
        coEvery { tripDao.getByBydId(any()) } returns null
        coEvery { tripDao.getSameTripByTime(any(), any()) } returns null
        coEvery { tripDao.getOverlappingOwnTripId(any(), any()) } returns null
        coEvery { tombstones.exists(any()) } returns false
    }

    @Test
    fun `a BYD record over a charge with the car on is not imported when the own legs stand for it`() = runTest {
        coEvery {
            resolver.legsOfChargeSplit(record.startTimestamp * 1000L, record.endTimestamp * 1000L, 225.2)
        } returns legs

        importer().syncFromEnergyData()

        coVerify(exactly = 0) { tripRepository.insertTrip(any()) }
        coVerify(exactly = 0) { tripRepository.updateTrip(any()) }
        // Never again, also after a watermark reset: the same mark a deleted trip leaves.
        val stone = slot<TripTombstoneEntity>()
        coVerify(exactly = 1) { tombstones.insert(capture(stone)) }
        assertEquals(900L, stone.captured.bydId)
        assertEquals(record.startTimestamp * 1000L, stone.captured.startTs)
        // The watermark still moves past the record, and the legs are resolved after the import.
        coVerify { settingsRepository.setLastEnergyImportTs(record.startTimestamp) }
        coVerify(exactly = 1) { resolver.resolve(true, nowMs) }
    }

    @Test
    fun `the own leg is not taken over by the record it stands for`() = runTest {
        // The leg to the charger was saved during the charge; without the check BYD's record
        // would turn that row into the whole 225 km.
        coEvery { resolver.legsOfChargeSplit(any(), any(), any()) } returns legs
        coEvery { tripDao.getSameTripByTime(any(), any()) } returns legs[0].copy(id = 55L)

        importer().syncFromEnergyData()

        coVerify(exactly = 0) { tripRepository.updateTrip(any()) }
    }

    @Test
    fun `a record the legs do not account for is imported as before`() = runTest {
        coEvery { resolver.legsOfChargeSplit(any(), any(), any()) } returns null

        importer().syncFromEnergyData()

        val inserted = slot<TripEntity>()
        coVerify(exactly = 1) { tripRepository.insertTrip(capture(inserted)) }
        assertEquals(900L, inserted.captured.bydId)
        assertEquals(225.2, inserted.captured.distanceKm!!, 1e-9)
        coVerify(exactly = 0) { tombstones.insert(any()) }
    }

    @Test
    fun `the trip the old process left open is closed before the import reads BYD's record`() = runTest {
        coEvery { resolver.legsOfChargeSplit(any(), any(), any()) } answers {
            assertEquals("the open trip must be a shadow by now", 1, reconciled)
            legs
        }
        importer().runSync()
        assertEquals(1, reconciled)
        coVerifyOrder {
            resolver.legsOfChargeSplit(any(), any(), any())
            resolver.resolve(true, nowMs)
        }
    }
}
