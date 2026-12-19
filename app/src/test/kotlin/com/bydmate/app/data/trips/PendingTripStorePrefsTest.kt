package com.bydmate.app.data.trips

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bydmate.app.data.local.entity.TripEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Shadow trips survive a process restart (the head unit dies with the car) with every field. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class PendingTripStorePrefsTest {

    private fun store() = PendingTripStorePrefs(
        ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(PendingTripStorePrefs.PREFS_NAME, Context.MODE_PRIVATE),
    )

    private val trip = TripEntity(
        startTs = 1_000L, endTs = 2_000L, distanceKm = 29.2, kwhConsumed = 10.0, kwhPer100km = 34.2,
        socStart = 99, socEnd = 88, exteriorTemp = -1, exteriorTempEnd = 0,
        odometerStartKm = 35193.4, odometerEndKm = 35222.6, source = TripSource.NATIVE_FALLBACK,
    )

    @Test
    fun `a shadow trip comes back from disk as it was stored`() {
        store().add(trip)
        val back = store().all().single()
        assertEquals(trip, back)
        assertNull(back.fuelLiters)
    }

    @Test
    fun `the same start replaces, remove drops, the list is bounded`() {
        val s = store()
        s.add(trip)
        s.add(trip.copy(distanceKm = 30.0))
        assertEquals(30.0, s.all().single().distanceKm!!, 1e-9)
        s.remove(1_000L)
        assertEquals(0, s.all().size)
        repeat(PendingTripStorePrefs.MAX_PENDING + 5) { s.add(trip.copy(startTs = it.toLong())) }
        assertEquals(PendingTripStorePrefs.MAX_PENDING, s.all().size)
        assertEquals(5L, s.all().first().startTs)
    }

    @Test
    fun `charge stops survive a restart, sorted and bounded`() {
        store().addChargeStop(2_000L)
        store().addChargeStop(1_000L)
        store().addChargeStop(2_000L)
        assertEquals(listOf(1_000L, 2_000L), store().chargeStops())
        val s = store()
        repeat(PendingTripStorePrefs.MAX_CHARGE_STOPS + 5) { s.addChargeStop(10_000L + it) }
        assertEquals(PendingTripStorePrefs.MAX_CHARGE_STOPS, s.chargeStops().size)
        // The shadow trips live under another key of the same file.
        s.add(trip)
        assertEquals(1, s.all().size)
        assertEquals(PendingTripStorePrefs.MAX_CHARGE_STOPS, store().chargeStops().size)
    }
}
