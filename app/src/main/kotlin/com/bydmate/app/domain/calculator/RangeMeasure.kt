package com.bydmate.app.domain.calculator

import com.bydmate.app.domain.prediction.PredictionLevel
import com.bydmate.app.domain.prediction.SpeedClass
import java.util.Locale

/** Which of the car's own limits, if any, held the blended consumption in place. */
enum class BoundHit { NONE, LOWER, UPPER }

/**
 * How [RangeAvgSource] arrived at its consumption: the historical part, the live part and its
 * weight, the blend before the limits, the answer, and the limits themselves. Read only by the
 * trip journal (see [RangeLines]); no calculation depends on it.
 */
data class AvgBreakdown(
    val historical: Double,
    val live: Double?,
    val liveWeight: Double,
    /** Distance of the current session when the live part counted; null when it was not asked. */
    val sessionKm: Double?,
    /** The blend before the limits. */
    val blended: Double,
    val avg: Double,
    val bounds: ClosedFloatingPointRange<Double>?,
) {
    val boundHit: BoundHit
        get() = when {
            bounds == null || avg == blended -> BoundHit.NONE
            avg >= bounds.endInclusive -> BoundHit.UPPER
            avg <= bounds.start -> BoundHit.LOWER
            else -> BoundHit.NONE
        }
}

/**
 * The car's state when the app first gave a range in a session: what the owner saw as the range
 * "at the start", and what it was made of. Kept for the trips that start in that session so the
 * trip summary can set the shown range against what the drive really cost.
 */
data class RangeStart(
    val ts: Long,
    val rangeKm: Double,
    val remainingKwh: Double,
    val avgKwhPer100: Double,
    val capacityKwh: Double,
    val soc: Int,
    val extTempC: Int?,
    val batTempC: Int?,
) {
    fun encode(): String = listOf(
        ts.toString(), num(rangeKm), num(remainingKwh), num(avgKwhPer100), num(capacityKwh), soc.toString(),
        extTempC?.toString().orEmpty(), batTempC?.toString().orEmpty(),
    ).joinToString(FIELD)

    companion object {
        private const val FIELD = ";"
        private const val FIELDS = 8

        fun decode(text: String): RangeStart? {
            val f = text.split(FIELD)
            if (f.size != FIELDS) return null
            return runCatching {
                RangeStart(
                    ts = f[0].toLong(),
                    rangeKm = f[1].toDouble(),
                    remainingKwh = f[2].toDouble(),
                    avgKwhPer100 = f[3].toDouble(),
                    capacityKwh = f[4].toDouble(),
                    soc = f[5].toInt(),
                    extTempC = f[6].takeIf { it.isNotEmpty() }?.toInt(),
                    batTempC = f[7].takeIf { it.isNotEmpty() }?.toInt(),
                )
            }.getOrNull()
        }

        private fun num(v: Double) = String.format(Locale.US, "%.3f", v)

        /** The start that belongs to a trip beginning at [tripStartTs]: the newest not after it, and not too long before. */
        fun matching(starts: List<RangeStart>, tripStartTs: Long): RangeStart? =
            starts.filter { it.ts <= tripStartTs + MATCH_AFTER_MS && tripStartTs - it.ts <= MATCH_BEFORE_MS }
                .maxByOrNull { it.ts }

        /** A trip is stored a little before the app's own session notices the car (clock and tick skew). */
        const val MATCH_AFTER_MS = 2 * 60_000L

        /** Longest a car stays on, parked, between the first range and the drive. */
        const val MATCH_BEFORE_MS = 6 * 3_600_000L
    }
}

/**
 * Whether a drive began with a cold battery.
 *
 * The rule: the battery was under [BATTERY_BELOW_C] when the drive started AND the car had stood
 * at least [SOAK_MIN_MS] since the previous drive ended. Either alone is not enough: a battery at
 * 12 °C ten minutes after the last drive still holds that drive's heat, and a car that stood for
 * a day in July is not cold. Unknown inputs give null, never a guess.
 *
 * Why these numbers. Code: the consumption model groups by 10 °C bands of outside temperature,
 * and the manual range table keys on battery temperature, so the battery's temperature is what the
 * app already takes as the driver; the trip recorder cuts the warm-up off a trip, so the first
 * kilometres of a stored trip are exactly where the pack and cabin are brought up to temperature.
 * Data is thin: the December 2026 logs hold five cold-soaked starts (2 h or more standing, pack at
 * 13 °C or less) whose first 8 km could be measured, at 27-47 kWh/100 km against 21-45 later in
 * the same drives, and the 31 October backup has no battery temperature at all. That does not
 * settle the thresholds, so they are working values: every summary line carries the raw `bat0`
 * and `soak`, and the rule can be re-fitted from them without a new build.
 */
object ColdStart {
    const val BATTERY_BELOW_C = 15.0
    const val SOAK_MIN_MS = 2 * 3_600_000L

    fun isCold(batteryTempC: Double?, soakMs: Long?): Boolean? {
        if (batteryTempC == null || soakMs == null) return null
        return batteryTempC < BATTERY_BELOW_C && soakMs >= SOAK_MIN_MS
    }
}

/** What a finished drive looked like next to what the app expected of it. */
data class RangeTripSummary(
    val tripId: Long,
    /** [com.bydmate.app.data.local.entity.TripEntity.source]: who wrote the trip (a recovered one has estimated energy). */
    val source: String?,
    /** Local start time, "yyyy-MM-dd'T'HH:mm". */
    val at: String,
    val km: Double,
    val minutes: Long?,
    val avgSpeedKmh: Double?,
    val socStart: Int?,
    val socEnd: Int?,
    /** Forecast of the trip-page card ([com.bydmate.app.domain.prediction.ConsumptionModel]), kWh. */
    val forecastKwh: Double?,
    val actualKwh: Double?,
    val extStartC: Int?,
    val extMinC: Double?,
    val batStartC: Int?,
    val soakMs: Long?,
    val cold: Boolean?,
    val speedClass: SpeedClass?,
    val level: PredictionLevel?,
    val trainedOn: Int?,
    /** The range the app showed when the session began, km. */
    val rangeAtStartKm: Double?,
    /** The range that start would have given at the drive's own consumption, km. */
    val rangeAtActualKm: Double?,
    val remainingAtStartKwh: Double?,
    val avgAtStart: Double?,
) {
    /** actual against forecast, per cent: above 0 the drive cost more than the card expected. */
    val deviationPct: Double?
        get() {
            val fc = forecastKwh ?: return null
            val act = actualKwh ?: return null
            return if (fc > 0.0) (act / fc - 1.0) * PERCENT else null
        }

    /** The text after the `RANGE-TRIP` tag: key=value, no coordinates or addresses. */
    fun line(): String = RangeLines.trip(this)

    companion object {
        private const val PERCENT = 100.0

        /** The range [remainingKwh] gives at a consumption of [per100]; null for a non-positive input. */
        fun rangeAt(remainingKwh: Double?, per100: Double?): Double? =
            when {
                remainingKwh == null || per100 == null -> null
                remainingKwh <= 0.0 || per100 <= 0.0 -> null
                else -> remainingKwh / per100 * PERCENT
            }
    }
}

/**
 * Lets a step line through once per percent of SOC going down: the first reading of a drive, then
 * every new low. A rise (regeneration, a charge with the car on) is only noted; a rise of more
 * than [RESET_RISE] percent starts the count again, so the next drive down is logged from there.
 */
class StepGate {
    private var low: Int? = null

    fun accept(soc: Int?): Boolean {
        if (soc == null) return false
        val known = low
        return when {
            known == null || soc > known + RESET_RISE -> {
                low = soc
                true
            }
            soc < known -> {
                low = soc
                true
            }
            else -> false
        }
    }

    fun reset() {
        low = null
    }

    private companion object {
        const val RESET_RISE = 3
    }
}

/**
 * Journal lines of the range measurement; one place, so the format is tested once. The functions
 * give the text after the tag: the journal adds [STEP_TAG] or [TRIP_TAG] in front.
 */
object RangeLines {

    const val STEP_TAG = "RANGE"
    const val TRIP_TAG = "RANGE-TRIP"

    /**
     * The range breakdown at a 1 % step of SOC: what the app showed and what it was made of.
     * [bmsRemainKwh] is the pack's own energy reading, which the formula does not use.
     */
    @Suppress("LongParameterList") // one value per column of the line
    fun step(
        soc: Int,
        rangeKm: Double,
        remainingKwh: Double,
        capacityKwh: Double,
        avgKwhPer100: Double,
        breakdown: AvgBreakdown?,
        bmsRemainKwh: Double?,
        extTempC: Int?,
    ): String {
        val carry = soc / PERCENT * capacityKwh - remainingKwh
        val limit = breakdown?.boundHit ?: BoundHit.NONE
        val bounds = breakdown?.bounds
        return line(
            "soc" to soc.toString(),
            "rng" to fmt(rangeKm, 0),
            "rem" to fmt(remainingKwh, 2),
            "cap" to fmt(capacityKwh, 1),
            "carry" to fmt(carry, 3),
            "avg" to fmt(avgKwhPer100, 1),
            "hist" to opt(breakdown?.historical, 1),
            "live" to opt(breakdown?.live, 1),
            "w" to opt(breakdown?.liveWeight, 2),
            "skm" to opt(breakdown?.sessionKm, 1),
            "pre" to opt(breakdown?.blended, 1),
            "bnd" to limit.name.lowercase(Locale.US),
            "lim" to if (bounds == null) "-" else "${fmt(bounds.start, 1)}-${fmt(bounds.endInclusive, 1)}",
            "bms" to opt(bmsRemainKwh, 1),
            "ext" to (extTempC?.toString() ?: "-"),
        )
    }

    fun trip(s: RangeTripSummary): String = line(
        "id" to s.tripId.toString(),
        "src" to (s.source ?: "-"),
        "at" to s.at,
        "km" to fmt(s.km, 1),
        "min" to (s.minutes?.toString() ?: "-"),
        "v" to opt(s.avgSpeedKmh, 0),
        "soc" to if (s.socStart == null || s.socEnd == null) "-" else "${s.socStart}-${s.socEnd}",
        "fc" to opt(s.forecastKwh, 1),
        "act" to opt(s.actualKwh, 1),
        "dev" to (s.deviationPct?.let { String.format(Locale.US, "%+.1f", it) } ?: "-"),
    ) + " " + tripConditions(s) + " " + tripRange(s)

    private fun tripConditions(s: RangeTripSummary): String = line(        "ext0" to (s.extStartC?.toString() ?: "-"),
        "extmin" to opt(s.extMinC, 0),
        "bat0" to (s.batStartC?.toString() ?: "-"),
        "soak" to (s.soakMs?.let { "${it / MS_PER_MIN}m" } ?: "-"),
        "cold" to when (s.cold) {
            true -> "1"
            false -> "0"
            null -> "?"
        },
        "cls" to (s.speedClass?.name?.lowercase(Locale.US) ?: "-"),
        "lvl" to (s.level?.name?.lowercase(Locale.US) ?: "-"),
        "n" to (s.trainedOn?.toString() ?: "-"),
    )

    private fun tripRange(s: RangeTripSummary): String = line(
        "rng0" to opt(s.rangeAtStartKm, 0),
        "rngact" to opt(s.rangeAtActualKm, 0),
        "rem0" to opt(s.remainingAtStartKwh, 1),
        "avg0" to opt(s.avgAtStart, 1),
    )

    private fun line(vararg parts: Pair<String, String>): String =
        parts.joinToString(" ") { (key, value) -> "$key=$value" }

    private fun fmt(v: Double, digits: Int): String = String.format(Locale.US, "%.${digits}f", v)

    private fun opt(v: Double?, digits: Int): String = if (v == null || !v.isFinite()) "-" else fmt(v, digits)

    private const val PERCENT = 100.0
    private const val MS_PER_MIN = 60_000L
}
