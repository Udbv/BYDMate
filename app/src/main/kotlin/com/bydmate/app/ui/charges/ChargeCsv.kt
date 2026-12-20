package com.bydmate.app.ui.charges

import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.data.local.entity.ChargeEntity
import com.bydmate.app.data.local.entity.ChargeSampleEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The CSV of one charge: a few `#` lines with the summary, then one row per sample. No places, no addresses. */
object ChargeCsv {
    const val HEADER = "ts_ms,time,soc,remain_kwh,hv_v,hv_a,power_kw,bms_allow_kw,bat_t_max,bat_t_min," +
        "ext_t,cell_mv_max,cell_mv_min,compressor_w,gun,bms_state"

    fun build(charge: ChargeEntity, details: ChargeDetailsEntity?, samples: List<ChargeSampleEntity>): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val lines = mutableListOf(
            "# charge ${charge.id} ${charge.type ?: "?"} soc ${charge.socStart ?: ""}->${charge.socEnd ?: ""} " +
                "kwh ${num(charge.kwhCharged)}",
        )
        if (details != null) lines += summary(details)
        lines += HEADER
        samples.mapTo(lines) { row(it, time) }
        return lines.joinToString("\n", postfix = "\n")
    }

    private fun summary(d: ChargeDetailsEntity): String = listOf(
        "coverage_pct" to d.coveragePct,
        "p_max_kw" to num(d.pMaxKw),
        "p_avg_kw" to num(d.pAvgKw),
        "i_max_a" to num(d.iMaxA),
        "v_start" to d.vStart,
        "v_end" to d.vEnd,
        "kwh_integrated" to num(d.kwhIntegrated),
        "t_10_80_s" to d.t1080S,
        "compressor_wh" to num(d.compressorWh),
        "verdict" to d.limitVerdict,
        "station_ceiling_a" to num(d.stationCeilingA),
        "station_ceiling_kw" to num(d.stationCeilingKw),
    ).joinToString(" ", prefix = "# details ") { (k, v) -> "$k=${v ?: ""}" }

    private fun row(s: ChargeSampleEntity, time: SimpleDateFormat): String = listOf(
        s.ts, time.format(Date(s.ts)), s.soc, num(s.remainKwh), s.hvV, num(s.hvA), num(s.powerKw), num(s.bmsAllowKw),
        s.batTMax, s.batTMin, s.extT, s.cellMvMax, s.cellMvMin, s.compressorW, s.gun, s.bmsState,
    ).joinToString(",") { it?.toString() ?: "" }

    private fun num(v: Double?): String = v?.let { String.format(Locale.US, "%.2f", it) } ?: ""
}
