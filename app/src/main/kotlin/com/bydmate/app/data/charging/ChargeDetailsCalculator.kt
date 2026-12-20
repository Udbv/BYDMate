package com.bydmate.app.data.charging

import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.local.entity.ChargeLimitVerdict
import com.bydmate.app.data.local.entity.ChargeSampleEntity
import kotlin.math.roundToInt

/** What the charge row says about the session: it bounds the share of the charge the samples cover. */
data class ChargeContext(
    val socStart: Int? = null,
    val socEnd: Int? = null,
    val kwhCharged: Double? = null,
)

/** What one sample says about who holds the power back, see [ChargeDetailsCalculator]. */
enum class SampleMode {
    /** Not charging now (the plug is in, the pack takes nothing). */
    IDLE,

    /** Too few neighbours in the window to say anything. */
    SPARSE,

    /** Flat current, the car allows much more: the station's current ceiling. */
    SHELF_CURRENT,

    /** Flat power, a sinking current: the station's power ceiling. */
    SHELF_POWER,

    /** Neither flat nor the car's doing: the station's output wanders. */
    UNSTABLE,

    /** The power sits at the BMS allowance, or the SoC is in the top of the range: the car limits. */
    BMS,
}

/** The details of a session, and the mode of every sample that led to the verdict. */
data class ChargeAnalysis(
    val details: ChargeDetailsEntity,
    val samples: List<ChargeSampleEntity>,
    val modes: List<SampleMode>,
    /** Mean of the battery temperature extremes over the charge, for the charge row. */
    val batTempAvg: Double?,
)

/**
 * Turns the samples of one charge into its summary and the verdict «who limited the power».
 *
 * The car does not tell what the station can give, so the verdict is read off the shape of the
 * curve over a 90 s window around each sample:
 *  - the current stays within 1.5 % while the car allows much more power than flows (BMS allowance
 *    more than a third above the power): the station's current ceiling;
 *  - the power stays flat while the current sinks: the station's power ceiling;
 *  - the power sits at the BMS allowance, or the SoC is above 85 %: the car limits;
 *  - none of these and the current wanders: the station's output varies («steps»).
 * Where a whole session shows two shelves of different level, or a quarter of it wanders, it is
 * «steps»: the station shares its power with another post.
 *
 * Pure: samples in, numbers out. A session with under half of its charge covered, or shorter than
 * three minutes, gets no verdict.
 */
@Suppress("TooManyFunctions") // one small step of the arithmetic each; splitting would only scatter it
object ChargeDetailsCalculator {
    /** Samples further apart than this are not one stretch: nothing is integrated across them. */
    const val GAP_MS = 150_000L

    /** Half of the 90 s window the shape is read in. */
    internal const val WINDOW_HALF_MS = 45_000L

    /** |I| above this many amps is charging. */
    internal const val CHARGING_A = 5.0

    internal const val MIN_COVERAGE_PCT = 50
    internal const val MIN_SESSION_MS = 180_000L

    /** The current, or the power, counts as flat when its spread over the window is under this. */
    private const val FLAT_SPREAD = 0.015

    /** The power is at the BMS allowance from this share of it. */
    private const val NEAR_BMS_SHARE = 0.75

    /** From this SoC the taper is the car's. */
    private const val TAIL_SOC = 85

    /** A shelf shorter than this is chance, not a station ceiling. */
    private const val MIN_SHELF_MS = 90_000L

    /** Shelves whose levels differ by less than this share are one level. */
    private const val SAME_LEVEL = 0.08

    private const val STEPS_UNSTABLE_SHARE = 0.25
    private const val STATION_SHARE = 0.20
    private const val CAR_SHARE = 0.5
    private const val MIN_WINDOW_SAMPLES = 3
    private const val MIN_WINDOW_SPAN_MS = 30_000L
    private const val POWER_SHELF_SINK = 0.01
    private const val CLIMB_FROM_SOC = 10
    private const val CLIMB_TO_SOC = 80
    private const val MS_PER_HOUR = 3_600_000.0
    private const val PERCENT = 100.0
    private const val MV_PER_V = 1000.0

    fun analyze(samples: List<ChargeSampleEntity>, context: ChargeContext = ChargeContext()): ChargeAnalysis? {
        val s = samples.sortedBy { it.ts }
        if (s.isEmpty()) return null
        val integ = integrate(s)
        val modes = classify(s)
        val coverage = coveragePct(s, context, integ.coveredMs)
        val verdict = verdict(s, modes, coverage)
        val charging = s.filter { it.isCharging() }
        val first = s.first()
        val last = s.last()
        val details = ChargeDetailsEntity(
            chargeId = 0,
            startedTs = first.ts,
            endedTs = last.ts,
            coveragePct = coverage,
            extTStart = s.firstNotNullOfOrNull { it.extT },
            extTMin = s.mapNotNull { it.extT }.minOrNull(),
            batTMaxStart = s.firstNotNullOfOrNull { it.batTMax },
            batTMaxPeak = s.mapNotNull { it.batTMax }.maxOrNull(),
            batTMaxEnd = s.lastNotNullOfOrNull { it.batTMax },
            batTMinStart = s.firstNotNullOfOrNull { it.batTMin },
            batTMinPeak = s.mapNotNull { it.batTMin }.maxOrNull(),
            batTMinEnd = s.lastNotNullOfOrNull { it.batTMin },
            vStart = charging.firstNotNullOfOrNull { it.hvV },
            vEnd = charging.lastNotNullOfOrNull { it.hvV },
            vMax = s.mapNotNull { it.hvV }.maxOrNull(),
            iMaxA = charging.mapNotNull { it.hvA }.minOrNull()?.let { -it },
            pMaxKw = charging.mapNotNull { it.powerKw }.maxOrNull(),
            pAvgKw = if (integ.chargingMs > 0) integ.kwh / (integ.chargingMs / MS_PER_HOUR) else null,
            kwhIntegrated = integ.kwh.takeIf { integ.chargingMs > 0 },
            bmsAllowKwStart = s.firstNotNullOfOrNull { it.bmsAllowKw },
            bmsAllowKwMin = charging.mapNotNull { it.bmsAllowKw }.minOrNull(),
            t1080S = climbSeconds(s),
            compressorWh = integ.compressorWh.takeIf { s.any { it.compressorW != null } },
            limitVerdict = verdict.verdict.name,
            limitSharePct = verdict.sharePct,
            stationCeilingA = verdict.ceilingA,
            stationCeilingKw = verdict.ceilingKw,
        )
        val tempMids = s.mapNotNull { x ->
            val hi = x.batTMax
            val lo = x.batTMin
            if (hi != null && lo != null) (hi + lo) / 2.0 else null
        }
        return ChargeAnalysis(details, s, modes, tempMids.takeIf { it.isNotEmpty() }?.average())
    }

    /**
     * Fills what the detector leaves empty in a new charge row: the peak and mean power, the battery
     * temperatures, the outside temperature and the cell voltages. A value already in the row stays.
     */
    fun fillCharge(charge: ChargeEntity, analysis: ChargeAnalysis): ChargeEntity {
        val d = analysis.details
        val cellMin = analysis.samples.mapNotNull { it.cellMvMin }.filter { it > 0 }.minOrNull()
        val cellMax = analysis.samples.mapNotNull { it.cellMvMax }.filter { it > 0 }.maxOrNull()
        return charge.copy(
            maxPowerKw = charge.maxPowerKw ?: d.pMaxKw,
            avgPowerKw = charge.avgPowerKw ?: d.pAvgKw,
            batTempAvg = charge.batTempAvg ?: analysis.batTempAvg,
            batTempMax = charge.batTempMax ?: d.batTMaxPeak?.toDouble(),
            batTempMin = charge.batTempMin ?: analysis.samples.mapNotNull { it.batTMin }.minOrNull()?.toDouble(),
            exteriorTemp = charge.exteriorTemp ?: d.extTStart,
            cellVoltageMin = charge.cellVoltageMin ?: cellMin?.let { it / MV_PER_V },
            cellVoltageMax = charge.cellVoltageMax ?: cellMax?.let { it / MV_PER_V },
        )
    }

    // ---- sums over time ----------------------------------------------------------------

    private class Integrals(val kwh: Double, val chargingMs: Long, val coveredMs: Long, val compressorWh: Double)

    private fun integrate(s: List<ChargeSampleEntity>): Integrals {
        var kwh = 0.0
        var chargingMs = 0L
        var coveredMs = 0L
        var compressorWh = 0.0
        for (i in 0 until s.size - 1) {
            val a = s[i]
            val b = s[i + 1]
            val dt = b.ts - a.ts
            if (dt <= 0 || dt > GAP_MS) continue
            coveredMs += dt
            val pa = a.powerKw
            val pb = b.powerKw
            if (pa != null && pb != null) {
                kwh += (pa + pb) / 2.0 * dt / MS_PER_HOUR
                if (pa > 0.0 || pb > 0.0) chargingMs += dt
            }
            val ca = a.compressorW ?: 0
            val cb = b.compressorW ?: 0
            compressorWh += (ca + cb) / 2.0 * dt / MS_PER_HOUR
        }
        return Integrals(kwh, chargingMs, coveredMs, compressorWh)
    }

    /** Share of the charge the samples hold: the time between them with no gap, times the part of the SoC climb they saw. */
    private fun coveragePct(s: List<ChargeSampleEntity>, context: ChargeContext, coveredMs: Long): Int {
        val span = s.last().ts - s.first().ts
        val time = if (span <= 0) 1.0 else (coveredMs.toDouble() / span).coerceIn(0.0, 1.0)
        val from = context.socStart
        val to = context.socEnd
        val firstSoc = s.firstNotNullOfOrNull { it.soc }
        val lastSoc = s.lastNotNullOfOrNull { it.soc }
        val climb = if (firstSoc != null && lastSoc != null) lastSoc - firstSoc else null
        val chargeClimb = if (from != null && to != null) to - from else 0
        val soc = if (chargeClimb > 0 && climb != null) {
            (climb.toDouble() / chargeClimb).coerceIn(0.0, 1.0)
        } else {
            1.0
        }
        return (time * soc * PERCENT).roundToInt()
    }

    private fun climbSeconds(s: List<ChargeSampleEntity>): Int? {
        val from = s.indexOfFirst { (it.soc ?: -1) >= CLIMB_FROM_SOC }
        val to = s.indexOfFirst { (it.soc ?: -1) >= CLIMB_TO_SOC }
        val startedLow = (s.firstOrNull { it.soc != null }?.soc ?: Int.MAX_VALUE) <= CLIMB_FROM_SOC
        if (!startedLow || from < 0 || to <= from) return null
        for (i in from until to) if (s[i + 1].ts - s[i].ts > GAP_MS) return null
        return ((s[to].ts - s[from].ts) / 1000).toInt()
    }

    // ---- the shape of the curve --------------------------------------------------------

    private fun ChargeSampleEntity.isCharging(): Boolean = (hvA ?: 0.0) < -CHARGING_A

    private fun classify(s: List<ChargeSampleEntity>): List<SampleMode> {
        val modes = MutableList(s.size) { SampleMode.IDLE }
        var lo = 0
        var hi = 0
        for (i in s.indices) {
            if (!s[i].isCharging()) continue
            while (s[i].ts - s[lo].ts > WINDOW_HALF_MS) lo++
            if (hi < i) hi = i
            while (hi + 1 < s.size && s[hi + 1].ts - s[i].ts <= WINDOW_HALF_MS) hi++
            modes[i] = modeOf(s, i, lo, hi)
        }
        dropShortShelves(s, modes)
        return modes
    }

    @Suppress("CyclomaticComplexMethod") // the decision table of the verdict, kept in one place on purpose
    private fun modeOf(s: List<ChargeSampleEntity>, i: Int, lo: Int, hi: Int): SampleMode {
        val window = (lo..hi).map { s[it] }.filter { it.isCharging() && it.powerKw != null }
        val span = (window.lastOrNull()?.ts ?: 0L) - (window.firstOrNull()?.ts ?: 0L)
        if (window.size < MIN_WINDOW_SAMPLES || span < MIN_WINDOW_SPAN_MS) return SampleMode.SPARSE
        val amps = window.map { -(it.hvA ?: 0.0) }
        val powers = window.map { it.powerKw ?: 0.0 }
        val medA = median(amps)
        val medP = median(powers)
        if (medA <= 0.0 || medP <= 0.0) return SampleMode.SPARSE
        val spreadA = (amps.max() - amps.min()) / medA
        val spreadP = (powers.max() - powers.min()) / medP
        val trend = (amps.last() - amps.first()) / medA
        val allow = s[i].bmsAllowKw
        val soc = s[i].soc
        val nearBms = allow != null && medP >= NEAR_BMS_SHARE * allow
        val shelfAllowed = !nearBms && (allow != null || soc == null || soc < TAIL_SOC)
        return when {
            shelfAllowed && spreadA < FLAT_SPREAD -> SampleMode.SHELF_CURRENT
            shelfAllowed && spreadP < FLAT_SPREAD && trend <= -POWER_SHELF_SINK -> SampleMode.SHELF_POWER
            nearBms || (soc != null && soc >= TAIL_SOC) -> SampleMode.BMS
            else -> SampleMode.UNSTABLE
        }
    }

    /** Runs of one shelf mode shorter than [MIN_SHELF_MS] are not a ceiling: the output only wandered through there. */
    private fun dropShortShelves(s: List<ChargeSampleEntity>, modes: MutableList<SampleMode>) {
        for (run in shelfRuns(s, modes)) {
            if (run.durationMs(s) < MIN_SHELF_MS) for (i in run.indices) modes[i] = SampleMode.UNSTABLE
        }
    }

    private class Run(val mode: SampleMode, val first: Int, val last: Int) {
        val indices get() = first..last
        fun durationMs(s: List<ChargeSampleEntity>) = s[last].ts - s[first].ts
    }

    private fun shelfRuns(s: List<ChargeSampleEntity>, modes: List<SampleMode>): List<Run> {
        val runs = mutableListOf<Run>()
        var i = 0
        while (i < modes.size) {
            val m = modes[i]
            if (m != SampleMode.SHELF_CURRENT && m != SampleMode.SHELF_POWER) { i++; continue }
            var j = i
            while (j + 1 < modes.size && modes[j + 1] == m && s[j + 1].ts - s[j].ts <= GAP_MS) j++
            runs += Run(m, i, j)
            i = j + 1
        }
        return runs
    }

    // ---- the verdict -------------------------------------------------------------------

    private class Verdict(
        val verdict: ChargeLimitVerdict,
        val sharePct: Int?,
        val ceilingA: Double?,
        val ceilingKw: Double?,
    )

    private fun verdict(s: List<ChargeSampleEntity>, modes: List<SampleMode>, coverage: Int): Verdict {
        val unknown = Verdict(ChargeLimitVerdict.UNKNOWN, null, null, null)
        val charging = s.indices.filter { s[it].isCharging() }
        val chargingSpan = if (charging.isEmpty()) 0L else s[charging.last()].ts - s[charging.first()].ts
        if (coverage < MIN_COVERAGE_PCT || chargingSpan < MIN_SESSION_MS) return unknown
        val weight = DoubleArray(s.size) { weightOf(s, it) }
        fun share(vararg of: SampleMode): Double {
            val total = charging.sumOf { weight[it] }
            if (total <= 0.0) return 0.0
            return charging.filter { modes[it] in of }.sumOf { weight[it] } / total
        }
        val shelfCurrent = share(SampleMode.SHELF_CURRENT)
        val shelfPower = share(SampleMode.SHELF_POWER)
        val unstable = share(SampleMode.UNSTABLE)
        val car = share(SampleMode.BMS)
        val runs = shelfRuns(s, modes)
        val levels = distinctLevels(s, runs)
        return when {
            levels >= 2 || unstable >= STEPS_UNSTABLE_SHARE -> {
                val top = runs.filter { it.mode == SampleMode.SHELF_CURRENT }.maxOfOrNull { median(it.indices.map { i -> -(s[i].hvA ?: 0.0) }) }
                Verdict(ChargeLimitVerdict.STEPS, pct(unstable + shelfCurrent + shelfPower), top, null)
            }
            shelfCurrent + shelfPower >= STATION_SHARE -> if (shelfCurrent >= shelfPower) {
                val idx = runs.filter { it.mode == SampleMode.SHELF_CURRENT }.flatMap { it.indices.toList() }
                Verdict(
                    ChargeLimitVerdict.STATION_CURRENT, pct(shelfCurrent),
                    median(idx.map { -(s[it].hvA ?: 0.0) }), median(idx.mapNotNull { s[it].powerKw }),
                )
            } else {
                val idx = runs.filter { it.mode == SampleMode.SHELF_POWER }.flatMap { it.indices.toList() }
                Verdict(ChargeLimitVerdict.STATION_POWER, pct(shelfPower), null, median(idx.mapNotNull { s[it].powerKw }))
            }
            car >= CAR_SHARE -> Verdict(ChargeLimitVerdict.CAR, pct(car), null, null)
            else -> unknown
        }
    }

    private fun pct(share: Double) = (share * PERCENT).roundToInt().coerceIn(0, 100)

    /** The time one sample stands for: half the way to each neighbour, none across a gap. */
    private fun weightOf(s: List<ChargeSampleEntity>, i: Int): Double {
        fun side(dt: Long) = if (dt in 1..GAP_MS) dt.toDouble() else 0.0
        val before = if (i > 0) side(s[i].ts - s[i - 1].ts) else 0.0
        val after = if (i < s.size - 1) side(s[i + 1].ts - s[i].ts) else 0.0
        return (before + after) / 2.0
    }

    /** How many different current levels the shelves of the session hold. */
    private fun distinctLevels(s: List<ChargeSampleEntity>, runs: List<Run>): Int {
        val levels = runs.filter { it.mode == SampleMode.SHELF_CURRENT }
            .map { median(it.indices.map { i -> -(s[i].hvA ?: 0.0) }) }
            .sorted()
        var count = 0
        var anchor = Double.NaN
        for (level in levels) {
            if (count == 0 || (level - anchor) / level >= SAME_LEVEL) {
                count++
                anchor = level
            }
        }
        return count
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val v = values.sorted()
        val mid = v.size / 2
        return if (v.size % 2 == 1) v[mid] else (v[mid - 1] + v[mid]) / 2.0
    }

    private fun <T, R : Any> List<T>.lastNotNullOfOrNull(transform: (T) -> R?): R? {
        for (i in indices.reversed()) transform(this[i])?.let { return it }
        return null
    }

}
