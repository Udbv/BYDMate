package com.bydmate.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One reading of the charging curve: what the car reports while the plug is in. The power is not
 * stored, it is [hvV] × [hvA] (the current is negative while the pack takes energy).
 *
 * [sessionKey] is the time of the session's first sample; it keeps the samples together until the
 * charge detector writes the charge row, which happens after the gun comes out and sets [chargeId].
 * The `req_*` and `evse_kw` columns are a reserve for signals a sensor recording may confirm one
 * day: they stay NULL.
 */
@Suppress("LongParameterList") // one constructor parameter per table column
@Entity(
    tableName = "charge_samples",
    foreignKeys = [
        ForeignKey(
            entity = ChargeEntity::class,
            parentColumns = ["id"],
            childColumns = ["charge_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["charge_id", "ts"]),
        Index(value = ["session_key"]),
    ],
)
data class ChargeSampleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_key") val sessionKey: Long,
    @ColumnInfo(name = "charge_id") val chargeId: Long? = null,
    val ts: Long,
    val soc: Int? = null,
    @ColumnInfo(name = "remain_kwh") val remainKwh: Double? = null,
    @ColumnInfo(name = "hv_v") val hvV: Int? = null,
    @ColumnInfo(name = "hv_a") val hvA: Double? = null,
    @ColumnInfo(name = "bms_allow_kw") val bmsAllowKw: Double? = null,
    @ColumnInfo(name = "bms_allow_a") val bmsAllowA: Double? = null,
    @ColumnInfo(name = "bat_t_max") val batTMax: Int? = null,
    @ColumnInfo(name = "bat_t_min") val batTMin: Int? = null,
    @ColumnInfo(name = "ext_t") val extT: Int? = null,
    @ColumnInfo(name = "cell_mv_max") val cellMvMax: Int? = null,
    @ColumnInfo(name = "cell_mv_min") val cellMvMin: Int? = null,
    @ColumnInfo(name = "compressor_w") val compressorW: Int? = null,
    val gun: Int? = null,
    @ColumnInfo(name = "bms_state") val bmsState: Int? = null,
    @ColumnInfo(name = "req_v") val reqV: Double? = null,
    @ColumnInfo(name = "req_a") val reqA: Double? = null,
    @ColumnInfo(name = "evse_kw") val evseKw: Double? = null,
) {
    /** Power into the pack in kW, 0 when the pack gives or takes nothing; null when V or I is unknown. */
    val powerKw: Double?
        get() {
            val v = hvV ?: return null
            val a = hvA ?: return null
            return if (a < 0.0) v * -a / WATTS_PER_KW else 0.0
        }

    private companion object {
        const val WATTS_PER_KW = 1000.0
    }
}
