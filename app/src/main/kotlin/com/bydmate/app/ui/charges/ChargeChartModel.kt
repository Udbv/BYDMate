package com.bydmate.app.ui.charges

import com.bydmate.app.data.charging.ChargeDetailsCalculator
import com.bydmate.app.data.local.entity.ChargeSampleEntity

/** What the horizontal axis of the charge chart shows. */
enum class ChartAxis { TIME, SOC }

/** The curves the chart can draw; [DASHED] ones are limits, not readings. */
enum class CurveSeries(val dashed: Boolean = false) {
    POWER, CURRENT, VOLTAGE, SOC, TEMP_MAX, TEMP_MIN, ALLOW(dashed = true);

    fun valueOf(s: ChargeSampleEntity): Double? = when (this) {
        POWER -> s.powerKw
        CURRENT -> s.hvA?.let { if (it < 0.0) -it else 0.0 }
        VOLTAGE -> s.hvV?.toDouble()
        SOC -> s.soc?.toDouble()
        TEMP_MAX -> s.batTMax?.toDouble()
        TEMP_MIN -> s.batTMin?.toDouble()
        ALLOW -> s.bmsAllowKw
    }
}

/** One point of a curve: x on the chosen axis, the reading, and the index of its sample. */
data class ChartPoint(val x: Double, val y: Double, val index: Int)

/**
 * The chart's data, apart from the drawing: each curve as runs of points. A run ends where a
 * reading is missing or where the samples are further apart than [ChargeDetailsCalculator.GAP_MS]
 * (the head unit slept): the line breaks there instead of joining across the hole.
 */
class ChargeChartModel(val samples: List<ChargeSampleEntity>, val axis: ChartAxis) {

    private fun xOf(s: ChargeSampleEntity): Double? = when (axis) {
        ChartAxis.TIME -> s.ts.toDouble()
        ChartAxis.SOC -> s.soc?.toDouble()
    }

    val xRange: ClosedFloatingPointRange<Double>? = samples.mapNotNull { xOf(it) }
        .let { xs -> if (xs.isEmpty()) null else xs.min()..xs.max() }

    fun runs(series: CurveSeries): List<List<ChartPoint>> {
        val runs = mutableListOf<MutableList<ChartPoint>>()
        var current: MutableList<ChartPoint>? = null
        var prevTs = Long.MIN_VALUE
        samples.forEachIndexed { i, s ->
            val x = xOf(s)
            val y = series.valueOf(s)
            val broken = current != null && s.ts - prevTs > ChargeDetailsCalculator.GAP_MS
            if (x == null || y == null || broken) current = null
            if (x != null && y != null) {
                val run = current ?: mutableListOf<ChartPoint>().also { runs += it; current = it }
                run += ChartPoint(x, y, i)
            }
            prevTs = s.ts
        }
        return runs
    }

    /** The reading range of a curve, for scaling; null when it has no readings. */
    fun yRange(series: CurveSeries): ClosedFloatingPointRange<Double>? {
        val ys = samples.mapNotNull { series.valueOf(it) }
        return if (ys.isEmpty()) null else ys.min()..ys.max()
    }

    /** The sample nearest to [fraction] (0..1) of the x range. */
    fun nearest(fraction: Double): Int? {
        val range = xRange ?: return null
        val target = range.start + (range.endInclusive - range.start) * fraction.coerceIn(0.0, 1.0)
        return samples.indices.filter { xOf(samples[it]) != null }
            .minByOrNull { kotlin.math.abs(xOf(samples[it])!! - target) }
    }
}
