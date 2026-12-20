package com.bydmate.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * What the curve of one charge adds up to, one row per charge row (deleted with it). All of it is
 * derived from the samples in `charge_samples` by ChargeDetailsCalculator; a charge without
 * samples has no row here.
 *
 * Temperatures are °C as the car reports them (the −40 shift is already taken off). The station
 * ceiling columns are what the shape of the curve shows, not what the station announces: the car
 * does not receive the nameplate.
 */
@Suppress("LongParameterList") // one constructor parameter per table column
@Entity(
    tableName = "charge_details",
    foreignKeys = [
        ForeignKey(
            entity = ChargeEntity::class,
            parentColumns = ["id"],
            childColumns = ["charge_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ChargeDetailsEntity(
    @PrimaryKey @ColumnInfo(name = "charge_id") val chargeId: Long,
    /** First and last sample of the session: when the app saw the charge, not when the charge row was written. */
    @ColumnInfo(name = "started_ts") val startedTs: Long,
    @ColumnInfo(name = "ended_ts") val endedTs: Long,
    /** Share of the charge the samples cover, 0..100. */
    @ColumnInfo(name = "coverage_pct") val coveragePct: Int,
    @ColumnInfo(name = "ext_t_start") val extTStart: Int? = null,
    @ColumnInfo(name = "ext_t_min") val extTMin: Int? = null,
    @ColumnInfo(name = "bat_t_max_start") val batTMaxStart: Int? = null,
    @ColumnInfo(name = "bat_t_max_peak") val batTMaxPeak: Int? = null,
    @ColumnInfo(name = "bat_t_max_end") val batTMaxEnd: Int? = null,
    @ColumnInfo(name = "bat_t_min_start") val batTMinStart: Int? = null,
    @ColumnInfo(name = "bat_t_min_peak") val batTMinPeak: Int? = null,
    @ColumnInfo(name = "bat_t_min_end") val batTMinEnd: Int? = null,
    @ColumnInfo(name = "v_start") val vStart: Int? = null,
    @ColumnInfo(name = "v_end") val vEnd: Int? = null,
    @ColumnInfo(name = "v_max") val vMax: Int? = null,
    @ColumnInfo(name = "i_max_a") val iMaxA: Double? = null,
    @ColumnInfo(name = "p_max_kw") val pMaxKw: Double? = null,
    @ColumnInfo(name = "p_avg_kw") val pAvgKw: Double? = null,
    /** Energy into the pack, integrated from V × I over the covered time. */
    @ColumnInfo(name = "kwh_integrated") val kwhIntegrated: Double? = null,
    @ColumnInfo(name = "bms_allow_kw_start") val bmsAllowKwStart: Double? = null,
    @ColumnInfo(name = "bms_allow_kw_min") val bmsAllowKwMin: Double? = null,
    /** Seconds from 10 % to 80 % SoC, only when the samples hold the whole climb. */
    @ColumnInfo(name = "t_10_80_s") val t1080S: Int? = null,
    @ColumnInfo(name = "compressor_wh") val compressorWh: Double? = null,
    /** [ChargeLimitVerdict] name; null when nothing could be said. */
    @ColumnInfo(name = "limit_verdict") val limitVerdict: String? = null,
    /** Share of the covered charging time the verdict's cause held, 0..100. */
    @ColumnInfo(name = "limit_share_pct") val limitSharePct: Int? = null,
    @ColumnInfo(name = "station_ceiling_a") val stationCeilingA: Double? = null,
    @ColumnInfo(name = "station_ceiling_kw") val stationCeilingKw: Double? = null,
)

/** Who held the power of a charge back, as far as the shape of the curve says. */
enum class ChargeLimitVerdict {
    /** A flat current while the voltage climbs and the car allows more: the station's current ceiling. */
    STATION_CURRENT,

    /** A flat power with a sinking current: the station's power ceiling. */
    STATION_POWER,

    /** The current switches between levels without the car asking for it: the station shares its power. */
    STEPS,

    /** The current follows the BMS allowance or the top of the SoC range: the car limits. */
    CAR,

    /** Too little data. */
    UNKNOWN,
}
