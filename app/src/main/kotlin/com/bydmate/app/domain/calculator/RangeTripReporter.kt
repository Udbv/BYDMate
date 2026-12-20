package com.bydmate.app.domain.calculator

import android.content.Context
import android.util.Log
import com.bydmate.app.data.local.entity.TripEntity
import com.bydmate.app.data.repository.TripRepository
import com.bydmate.app.domain.prediction.SpeedClass
import com.bydmate.app.domain.prediction.TripConditions
import com.bydmate.app.domain.prediction.TripForecast
import com.bydmate.app.domain.prediction.TripForecaster
import com.bydmate.app.domain.prediction.TripProfile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** The trips already reported, so a line is written once however often the check runs. */
interface ReportedTrips {
    fun contains(id: Long): Boolean
    fun add(ids: Collection<Long>)

    /** True until the first [add]: the first run must not write the whole history. */
    val untouched: Boolean
}

/**
 * Writes one `RANGE-TRIP` line for each stored trip not yet reported: what the trip-page card
 * forecast, what the drive used, and what the range showed at its start would have been at the
 * drive's own consumption. The line is for reading offline from the Telegram logs; it changes
 * nothing the owner sees.
 *
 * It looks at stored trips rather than hooking each place a trip is written, because there are
 * several (the BYD import, the app's own recorder, a shadow trip resolved later): whichever way
 * a trip arrives, the next check finds it. The checks run after the import at service start and
 * shortly after a session ends.
 */
@Singleton
class RangeTripReporter(
    private val trips: suspend () -> List<TripEntity>,
    private val forecast: suspend (TripEntity) -> TripForecast,
    private val starts: () -> List<RangeStart>,
    private val reported: ReportedTrips,
    private val sink: RangeSink,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(
        tripRepository: TripRepository,
        forecaster: TripForecaster,
        startStore: RangeStartStore,
        @ApplicationContext context: Context,
    ) : this(
        trips = { tripRepository.getAllTrips().first() },
        forecast = forecaster::forecast,
        starts = startStore::all,
        reported = PrefsReportedTrips(context),
        sink = JournalSink,
    )

    private val mutex = Mutex()

    /** Reports the new trips, oldest first; the number written. Never throws. */
    suspend fun reportNew(): Int = mutex.withLock {
        runCatching { reportLocked() }
            .onFailure { Log.w(TAG, "range trip report failed: ${it.javaClass.simpleName}: ${it.message}") }
            .getOrDefault(0)
    }

    private suspend fun reportLocked(): Int {
        val all = trips().filter { it.id != 0L }.sortedBy { it.startTs }
        val first = reported.untouched
        val now = nowMs()
        val fresh = all.filter { isReportable(it) && !reported.contains(it.id) }
            .filter { !first || now - it.startTs <= FIRST_RUN_LOOKBACK_MS }
            .takeLast(MAX_PER_RUN)
        val knownStarts = starts()
        for (trip in fresh) {
            val card = runCatching { forecast(trip) }
                .onFailure { Log.w(TAG, "forecast of trip ${trip.id} failed: ${it.javaClass.simpleName}") }
                .getOrElse { noForecast(trip) }
            val summary = summarize(trip, card, all, RangeStart.matching(knownStarts, trip.startTs))
            sink.emit(RangeLines.TRIP_TAG, summary.line())
        }
        // Everything stored so far is settled: on the first run the older trips are skipped for good.
        reported.add(if (first) all.filter { isReportable(it) }.map { it.id } else fresh.map { it.id })
        return fresh.size
    }

    companion object {
        private const val TAG = "RangeTripReporter"

        /** Shorter drives are a car moved, not a drive. */
        const val MIN_KM = 1.0
        private const val MAX_PER_RUN = 8
        private const val FIRST_RUN_LOOKBACK_MS = 24 * 3_600_000L
        private const val MS_PER_MIN = 60_000L

        internal fun isReportable(trip: TripEntity): Boolean =
            trip.endTs != null && (trip.distanceKm ?: 0.0) >= MIN_KM

        /**
         * The summary of [trip] from its forecast, the stored trips ([all], for the standing time
         * before it) and the range noted when its session began ([start]).
         */
        internal fun summarize(
            trip: TripEntity,
            forecast: TripForecast,
            all: List<TripEntity>,
            start: RangeStart?,
        ): RangeTripSummary {
            val km = trip.distanceKm ?: 0.0
            val soak = soakBefore(trip, all)
            val battery = start?.batTempC
            val actualPer100 = forecast.actualPer100 ?: trip.kwhPer100km
            val avgSpeed = trip.avgSpeedKmh ?: forecast.conditions.avgSpeedKmh
            return RangeTripSummary(
                tripId = trip.id,
                source = trip.source,
                at = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).format(Date(trip.startTs)),
                km = km,
                minutes = trip.endTs?.let { (it - trip.startTs) / MS_PER_MIN },
                avgSpeedKmh = avgSpeed,
                socStart = trip.socStart,
                socEnd = trip.socEnd,
                forecastKwh = forecast.expectedKwh,
                actualKwh = trip.kwhConsumed,
                extStartC = trip.exteriorTemp,
                extMinC = forecast.profile.tempMinC,
                batStartC = battery,
                soakMs = soak,
                cold = ColdStart.isCold(battery?.toDouble(), soak),
                speedClass = avgSpeed?.let { SpeedClass.of(it) },
                level = forecast.prediction?.level,
                trainedOn = forecast.trainedOn,
                rangeAtStartKm = start?.rangeKm,
                rangeAtActualKm = RangeTripSummary.rangeAt(start?.remainingKwh, actualPer100),
                remainingAtStartKwh = start?.remainingKwh,
                avgAtStart = start?.avgKwhPer100,
            )
        }

        /** The card of a trip whose forecast could not be made: only what the trip itself holds. */
        internal fun noForecast(trip: TripEntity) = TripForecast(
            conditions = TripConditions(trip.exteriorTemp?.toDouble(), null, trip.avgSpeedKmh),
            profile = TripProfile(null, null, 0.0, 0.0),
            prediction = null,
            expectedKwh = null,
            distanceKm = trip.distanceKm,
            actualKwh = trip.kwhConsumed,
            actualPer100 = trip.kwhPer100km,
            accuracy = null,
            trainedOn = 0,
        )

        /** How long the car stood before [trip]: from the latest end of the trips before it. */
        internal fun soakBefore(trip: TripEntity, all: List<TripEntity>): Long? {
            val end = all.filter { it.id != trip.id && it.startTs < trip.startTs }
                .mapNotNull { it.endTs }.maxOrNull() ?: return null
            return (trip.startTs - end).takeIf { it >= 0 }
        }
    }
}

/** The reported ids in the app's preferences, the newest [MAX_KEPT]. */
internal class PrefsReportedTrips(context: Context) : ReportedTrips {
    private val prefs = context.getSharedPreferences(RangeStartStore.PREFS_NAME, Context.MODE_PRIVATE)

    private fun ids(): List<Long> =
        prefs.getString(KEY_REPORTED, null)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()

    override val untouched: Boolean get() = !prefs.contains(KEY_REPORTED)

    override fun contains(id: Long): Boolean = ids().contains(id)

    override fun add(ids: Collection<Long>) {
        val kept = (ids() + ids).distinct().takeLast(MAX_KEPT)
        prefs.edit().putString(KEY_REPORTED, kept.joinToString(",")).apply()
    }

    private companion object {
        const val KEY_REPORTED = "reported_trips"
        const val MAX_KEPT = 400
    }
}
