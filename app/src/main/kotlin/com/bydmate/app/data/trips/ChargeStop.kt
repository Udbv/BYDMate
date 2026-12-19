package com.bydmate.app.data.trips

import com.bydmate.app.data.charging.AutoserviceChargingDetector
import com.bydmate.app.data.remote.DiParsData

/**
 * A charge that begins while the car is on (2026-12: drive to the charger, plug in without
 * switching off, drive on). The ignition never drops, so without this the drive to the charger,
 * the charge and the drive after it are one trip: its SoC ends above its start and its time holds
 * the whole charge.
 *
 * Two signals, each must hold while the car stands:
 * - the plug is in (the same three fids the charge detector reads) for [PLUG_CONFIRM_MS]: a gun
 *   touched and taken out again is not a charge;
 * - energy flows into the pack ([CHARGING_KW] or more) for [POWER_CONFIRM_MS]: a standing EV has
 *   no other source, and it covers a firmware whose plug fids stay silent with the car on. Not on
 *   a DM-i hybrid, whose engine charges the pack at a standstill.
 *
 * The trip ends at the first tick of the signal, not at the confirmation.
 */
internal class ChargeStop {

    /** One tick with the time it was read at. */
    data class Tick(val ts: Long, val data: DiParsData)

    private var first: Tick? = null
    private var powerSince: Long? = null

    fun clear() {
        first = null
        powerSince = null
    }

    /**
     * Feed a tick that carries the [signal]. Returns the first tick of this charge once the charge
     * is confirmed, null while it is not.
     */
    fun confirmed(data: DiParsData, hybrid: Boolean, nowMs: Long): Tick? {
        val start = first?.takeIf { samePlace(it.data, data) } ?: Tick(nowMs, data).also {
            first = it
            powerSince = null
        }
        if (charging(data, hybrid)) {
            if (powerSince == null) powerSince = nowMs
        } else {
            powerSince = null
        }
        val byPower = powerSince?.let { nowMs - it >= POWER_CONFIRM_MS } == true
        val byPlug = plugged(data) && nowMs - start.ts >= PLUG_CONFIRM_MS
        return if (byPower || byPlug) start else null
    }

    private fun samePlace(a: DiParsData, b: DiParsData): Boolean {
        val from = a.mileage ?: return true
        val to = b.mileage ?: return true
        return to - from < MOVED_KM
    }

    companion object {
        /** The plug must stay in this long: a short touch of the gun cuts nothing. */
        const val PLUG_CONFIRM_MS = 30_000L

        /** Energy must flow in this long. */
        const val POWER_CONFIRM_MS = 10_000L

        /** Power into the pack (negative on the wire) that only a charger gives a standing car, kW. */
        const val CHARGING_KW = 1.0

        private const val MOVED_KM = 0.05

        /** The car stands and is plugged in or takes energy. */
        fun signal(data: DiParsData, hybrid: Boolean): Boolean =
            (data.speed ?: 0) == 0 && (plugged(data) || charging(data, hybrid))

        private fun plugged(data: DiParsData): Boolean = AutoserviceChargingDetector.plugInserted(
            data.chargerConnectState, data.chargeConnectIndicator, data.chargeGunState,
        )

        private fun charging(data: DiParsData, hybrid: Boolean): Boolean =
            !hybrid && (data.power ?: 0.0) <= -CHARGING_KW
    }
}
