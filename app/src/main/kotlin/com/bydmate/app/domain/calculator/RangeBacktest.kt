package com.bydmate.app.domain.calculator

import com.bydmate.app.data.local.entity.TripEntity
import com.bydmate.app.data.repository.TripRepository
import com.bydmate.app.domain.prediction.SpeedClass
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Walk-forward check of the range forecast, the counterpart of
 * [com.bydmate.app.domain.prediction.evaluate] for the number the dashboard shows.
 *
 * At a checkpoint (the start of a trip, not closer than half the target distance to the previous
 * checkpoint) the consumption the app would have used is computed from the trips *before* it, and
 * set against what the next [Settings.targetKm] km really took. Nothing here reads the future into
 * the forecast; the future is only the thing it is compared with.
 *
 * Pure: trips in, numbers out. The hindsight in the groups (speed class of the stretch that
 * followed) is for reading the table, not something the app knows at the start.
 */
object RangeBacktest {

    /** The consumption (kWh/100 km) the app would use at a checkpoint; null when it has none. */
    fun interface Predictor {
        fun predict(history: List<TripEntity>, exteriorTempC: Int?): Double?
    }

    /** The formula the app runs now: [RangeHistoryMath.seasonalGrossConsumption], with or without the temperature blend. */
    class Current(private val useTemperature: Boolean = false) : Predictor {
        override fun predict(history: List<TripEntity>, exteriorTempC: Int?): Double? =
            RangeHistoryMath.seasonalGrossConsumption(history, if (useTemperature) exteriorTempC else null)
    }

    /**
     * The recent-distance part of the formula alone over the last [windowKm] km of trips (the app
     * uses 150): the rows count as in [RangeHistoryMath], and with under [MIN_WINDOW_KM] of them
     * there is no forecast. For trying other windows against the real one.
     */
    class Window(private val windowKm: Double) : Predictor {
        override fun predict(history: List<TripEntity>, exteriorTempC: Int?): Double? {
            var kwh = 0.0
            var km = 0.0
            val rows = history.asReversed().asSequence().mapNotNull(::rowOf)
            for ((k, e) in rows) {
                kwh += e
                km += k
                if (km >= windowKm) break
            }
            return if (km >= MIN_WINDOW_KM) kwh / km * PER_100 else null
        }
    }

    /** Distance and energy of a trip when both are present and non-negative. */
    private fun rowOf(trip: TripEntity): Pair<Double, Double>? {
        val k = trip.distanceKm ?: return null
        val e = trip.kwhConsumed ?: return null
        return if (k.isFinite() && e.isFinite() && k >= 0.0 && e >= 0.0) k to e else null
    }

    data class Settings(
        /** Distance of the stretch the forecast is checked on. */
        val targetKm: Double = 100.0,
        /** Trips that must exist before the first checkpoint. */
        val minHistoryTrips: Int = 40,
        /** A checkpoint comes only when this share of [targetKm] has been driven since the last. */
        val spacing: Double = 0.5,
        /** Whether a checkpoint's outside temperature goes to the predictor. */
        val useTemperature: Boolean = false,
    )

    data class Checkpoint(
        val startTs: Long,
        val predicted: Double,
        val actual: Double,
        val speedClass: SpeedClass?,
        val cold: Boolean?,
    ) {
        /** Actual minus predicted, kWh/100 km: above 0 the app promised too much range. */
        val error: Double get() = actual - predicted
        val relErrorPct: Double get() = error / actual * PER_100
    }

    data class Stats(val n: Int, val bias: Double, val mae: Double, val maePct: Double, val p90Pct: Double, val rmse: Double)

    data class Report(
        val label: String,
        val checkpoints: List<Checkpoint>,
    ) {
        val all: Stats? get() = stats(checkpoints)
        val byClass: Map<SpeedClass, Stats>
            get() = checkpoints.groupBy { it.speedClass }
                .mapNotNull { (speedClass, group) -> speedClass?.let { c -> stats(group)?.let { c to it } } }
                .toMap().toSortedMap()
        val cold: Stats? get() = stats(checkpoints.filter { it.cold == true })
        val warm: Stats? get() = stats(checkpoints.filter { it.cold == false })

        /** Rows of the table: the whole run, each speed class, cold and warm starts. */
        fun rows(): List<Pair<String, Stats?>> = buildList {
            add(label to all)
            byClass.forEach { (c, s) -> add("  ${c.name.lowercase(Locale.US)}" to s) }
            add("  cold start" to cold)
            add("  warm start" to warm)
        }
    }

    /** The checkpoints of a run over [trips], in any order. */
    fun run(
        trips: List<TripEntity>,
        predictor: Predictor,
        label: String,
        settings: Settings = Settings(),
    ): Report {
        val sorted = trips.filter(::countsForRange).sortedBy { it.startTs }
        val checkpoints = ArrayList<Checkpoint>()
        var odometer = 0.0
        var lastCheckpointAt = Double.NEGATIVE_INFINITY
        for (i in sorted.indices) {
            val trip = sorted[i]
            val due = i > settings.minHistoryTrips && odometer - lastCheckpointAt >= settings.targetKm * settings.spacing
            if (due) {
                val history = sorted.subList(0, i)
                val predicted = predictor.predict(history, if (settings.useTemperature) trip.exteriorTemp else null)
                val stretch = stretchFrom(sorted, i, settings.targetKm)
                if (predicted != null && stretch != null) {
                    lastCheckpointAt = odometer
                    checkpoints += Checkpoint(
                        startTs = trip.startTs,
                        predicted = predicted,
                        actual = stretch.per100,
                        speedClass = stretch.avgSpeedKmh?.let { SpeedClass.of(it) },
                        cold = ColdStart.isCold(trip.batTempMin ?: trip.batTempAvg, soakBefore(sorted, i)),
                    )
                }
            }
            odometer += trip.distanceKm ?: 0.0
        }
        return Report(label, checkpoints)
    }

    /** The table as text: one row per group, the numbers of the report's section 4. */
    fun table(reports: List<Report>): String = buildString {
        appendLine(String.format(Locale.US, "%-34s %4s %7s %6s %6s %5s %5s", "group", "n", "bias", "MAE", "MAE%", "p90%", "RMSE"))
        for (report in reports) {
            for ((name, s) in report.rows()) {
                if (s == null) {
                    appendLine(String.format(Locale.US, "%-34s %4d", name, 0))
                } else {
                    appendLine(
                        String.format(
                            Locale.US, "%-34s %4d %+7.2f %6.2f %6.1f %5.0f %5.2f",
                            name, s.n, s.bias, s.mae, s.maePct, s.p90Pct, s.rmse,
                        ),
                    )
                }
            }
        }
    }

    internal fun stats(points: List<Checkpoint>): Stats? {
        if (points.isEmpty()) return null
        val rel = points.map { abs(it.relErrorPct) }.sorted()
        return Stats(
            n = points.size,
            bias = points.map { it.error }.average(),
            mae = points.map { abs(it.error) }.average(),
            maePct = rel.average(),
            p90Pct = rel[(rel.size * P90).toInt().coerceAtMost(rel.size - 1)],
            rmse = sqrt(points.map { it.error * it.error }.average()),
        )
    }

    /** A trip with a distance and energy that make sense as driving (the rows the calibration was run on). */
    internal fun countsForRange(trip: TripEntity): Boolean {
        val km = trip.distanceKm ?: return false
        val kwh = trip.kwhConsumed ?: return false
        return km > 0.0 && kwh >= 0.0 && kwh / km * PER_100 in TripRepository.AVG_SANE_KWH_PER_100KM
    }

    private class Stretch(val per100: Double, val avgSpeedKmh: Double?)

    /** The trips from [from] on, whole, until they add up to [targetKm]; null when the history ends first. */
    private fun stretchFrom(sorted: List<TripEntity>, from: Int, targetKm: Double): Stretch? {
        var kwh = 0.0
        var km = 0.0
        var hours = 0.0
        var hoursKnown = true
        for (j in from until sorted.size) {
            val t = sorted[j]
            kwh += t.kwhConsumed ?: 0.0
            km += t.distanceKm ?: 0.0
            val h = tripHours(t)
            if (h == null) hoursKnown = false else hours += h
            if (km >= targetKm) {
                return Stretch(kwh / km * PER_100, if (hoursKnown && hours > 0.0) km / hours else null)
            }
        }
        return null
    }

    private fun tripHours(t: TripEntity): Double? {
        val speed = t.avgSpeedKmh
        val km = t.distanceKm ?: return null
        if (speed != null && speed > 0.0) return km / speed
        val end = t.endTs ?: return null
        val h = (end - t.startTs) / MS_PER_HOUR
        return h.takeIf { it > 0.0 }
    }

    /** How long the car stood before trip [index]: its start minus the latest end of the trips before it. */
    private fun soakBefore(sorted: List<TripEntity>, index: Int): Long? {
        val end = sorted.subList(0, index).mapNotNull { it.endTs }.maxOrNull() ?: return null
        return (sorted[index].startTs - end).takeIf { it >= 0 }
    }

    /** Window sizes of the report's section 4, km. */
    val SECTION_4_WINDOWS = listOf(150.0, 300.0, 500.0, 1000.0, 3000.0)

    private const val PER_100 = 100.0
    private const val MIN_WINDOW_KM = 30.0
    private const val P90 = 0.9
    private const val MS_PER_HOUR = 3_600_000.0
}
