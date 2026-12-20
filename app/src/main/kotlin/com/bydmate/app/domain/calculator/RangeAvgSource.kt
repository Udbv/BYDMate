package com.bydmate.app.domain.calculator

import com.bydmate.app.data.repository.TripRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Consumption source for RangeCalculator. Blends:
 *   - historical: seasonal gross avg over recent ~150 km + ±5 °C history (via TripRepository),
 *     fallback 18 kWh/100km.
 *   - live: avg over last [LIVE_WINDOW_KM] km of current session (via LiveTripBuffer).
 *
 * Live weight scales linearly from 0 at [LIVE_WEIGHT_FLOOR_KM] to [LIVE_WEIGHT_CAP]
 * at [LIVE_WEIGHT_FULL_KM], capped at [LIVE_WEIGHT_CAP] beyond.
 *
 * The blend is then held within [ConsumptionBounds] of the car's own history (the lowest and the
 * highest average of 100 km stretches in the last months). [ConsumptionBoundsCache] recomputes them
 * once a day or every few trips; this only asks it every [BOUNDS_CHECK_MS].
 *
 * Always returns a positive number — UI must display a value, never a dash.
 */
@Singleton
class RangeAvgSource(
    private val historicalProvider: suspend (Int?) -> Double,
    private val liveAvgProvider: suspend () -> Double?,
    private val sessionKmProvider: suspend () -> Double,
    private val boundsProvider: suspend () -> ClosedFloatingPointRange<Double>? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) : ConsumptionAvgSource {

    private var bounds: ClosedFloatingPointRange<Double>? = null
    private var boundsAt: Long? = null

    @Inject constructor(
        tripRepository: TripRepository,
        liveBuffer: LiveTripBuffer,
        boundsCache: ConsumptionBoundsCache,
    ) : this(
        historicalProvider = { temp ->
            tripRepository.getSeasonalGrossHistoricalAvg(
                exteriorTempC = temp,
                fallback = FALLBACK_KWH_PER_100KM,
            )
        },
        liveAvgProvider = { liveBuffer.avgOverLastKm(LIVE_WINDOW_KM) },
        sessionKmProvider = { liveBuffer.sessionKm() },
        boundsProvider = { boundsCache.get() },
    )

    override suspend fun recentAvgConsumption(): Double = recentAvgConsumption(null)

    /** The parts of the last answer, for the trip journal. Written and read on the poll loop only. */
    @Volatile
    override var lastBreakdown: AvgBreakdown? = null
        private set

    override suspend fun recentAvgConsumption(exteriorTempC: Int?): Double {
        val historical = historicalProvider(exteriorTempC)
        val live = liveAvgProvider()
        if (live == null) {
            val blended = sane(historical)
            val avg = withinBounds(blended)
            lastBreakdown = AvgBreakdown(historical, null, 0.0, null, blended, avg, bounds)
            return avg
        }
        val sessionKm = sessionKmProvider()
        val w = liveWeight(sessionKm)
        val blended = sane(w * live + (1.0 - w) * historical)
        val avg = withinBounds(blended)
        lastBreakdown = AvgBreakdown(historical, live, w, sessionKm, blended, avg, bounds)
        return avg
    }

    private suspend fun withinBounds(avg: Double): Double {
        val now = clock()
        val at = boundsAt
        if (at == null || now - at >= BOUNDS_CHECK_MS) {
            bounds = boundsProvider()
            boundsAt = now
        }
        return bounds?.let { avg.coerceIn(it) } ?: avg
    }

    // Last-resort gate: historical/live are already filtered at their sources
    // (TripRepository, LiveTripBuffer), but a misbehaving provider here would
    // otherwise crater the range estimate.
    private fun sane(avg: Double): Double =
        if (avg in TripRepository.AVG_SANE_KWH_PER_100KM) avg else FALLBACK_KWH_PER_100KM

    private fun liveWeight(sessionKm: Double): Double {
        if (sessionKm <= LIVE_WEIGHT_FLOOR_KM) return 0.0
        if (sessionKm >= LIVE_WEIGHT_FULL_KM) return LIVE_WEIGHT_CAP
        val span = LIVE_WEIGHT_FULL_KM - LIVE_WEIGHT_FLOOR_KM
        return (sessionKm - LIVE_WEIGHT_FLOOR_KM) / span * LIVE_WEIGHT_CAP
    }

    companion object {
        const val LIVE_WINDOW_KM = 10.0
        const val LIVE_WEIGHT_FLOOR_KM = 3.0
        const val LIVE_WEIGHT_FULL_KM = 25.0
        const val LIVE_WEIGHT_CAP = 0.5
        const val MIN_HISTORICAL_KM = 3.0
        const val FALLBACK_KWH_PER_100KM = 18.0
        val HISTORICAL_WEIGHTS = listOf(0.5, 0.3, 0.2)

        /** A trip count and a stored row: cheap, so a finished trip reaches the bounds within this. */
        const val BOUNDS_CHECK_MS = 10 * 60 * 1000L
    }
}
