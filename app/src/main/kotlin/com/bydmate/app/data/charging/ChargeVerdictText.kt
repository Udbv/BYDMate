package com.bydmate.app.data.charging

import androidx.annotation.StringRes
import com.bydmate.app.R
import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.local.entity.ChargeLimitVerdict
import com.bydmate.app.util.AppStrings
import kotlin.math.roundToInt

/** A string resource with its arguments, resolved by whoever shows it: the page or the Telegram summary. */
data class UiText(@StringRes val id: Int, val args: List<Any> = emptyList())

/** The words for what [ChargeDetailsCalculator] concluded, and the short Telegram summary of a DC charge. */
object ChargeVerdictText {

    fun verdict(d: ChargeDetailsEntity): UiText {
        val kind = d.limitVerdict?.let { name -> ChargeLimitVerdict.entries.firstOrNull { it.name == name } }
        return when (kind) {
            ChargeLimitVerdict.STATION_CURRENT ->
                d.stationCeilingA?.let { UiText(R.string.charge_verdict_station_current, listOf(it.roundToInt())) }
                    ?: UiText(R.string.charge_verdict_unknown)
            ChargeLimitVerdict.STATION_POWER ->
                d.stationCeilingKw?.let { UiText(R.string.charge_verdict_station_power, listOf(it.roundToInt())) }
                    ?: UiText(R.string.charge_verdict_unknown)
            ChargeLimitVerdict.STEPS ->
                d.stationCeilingA?.let { UiText(R.string.charge_verdict_steps_max, listOf(it.roundToInt())) }
                    ?: UiText(R.string.charge_verdict_steps)
            ChargeLimitVerdict.CAR -> UiText(R.string.charge_verdict_car)
            ChargeLimitVerdict.UNKNOWN, null -> UiText(R.string.charge_verdict_unknown)
        }
    }

    /**
     * The message after a DC charge: SoC from–to, kWh, the peak power, the battery temperature and
     * the verdict. Plain text with no markup characters in it (the reporter sends HTML).
     */
    @Suppress("SpreadOperator") // at most two format arguments
    fun telegramSummary(strings: AppStrings, charge: ChargeEntity, d: ChargeDetailsEntity): String {
        val socRange = if (charge.socStart != null && charge.socEnd != null) "${charge.socStart}% → ${charge.socEnd}%" else "—"
        val lines = mutableListOf(strings.get(R.string.charge_tg_title, socRange))
        val kwh = charge.kwhCharged?.let { "%.1f".format(it) } ?: "—"
        val peak = d.pMaxKw?.roundToInt()
        lines += if (peak != null) strings.get(R.string.charge_tg_energy_peak, kwh, peak) else strings.get(R.string.charge_tg_energy, kwh)
        val tStart = d.batTMaxStart
        val tPeak = d.batTMaxPeak
        if (tStart != null && tPeak != null) lines += strings.get(R.string.charge_tg_temp, tStart, tPeak)
        val v = verdict(d)
        lines += strings.get(v.id, *v.args.toTypedArray())
        return lines.joinToString("\n") { it.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") }
    }
}
