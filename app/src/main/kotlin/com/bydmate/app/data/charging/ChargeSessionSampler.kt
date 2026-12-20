package com.bydmate.app.data.charging

import android.util.Log
import com.bydmate.app.data.local.dao.ChargeSampleDao
import com.bydmate.app.data.local.entity.ChargeSampleEntity
import com.bydmate.app.data.remote.DiParsData
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Writes the charging curve: one row of what the car reports every few seconds while the plug is in
 * and the pack takes energy. It is fed by the polling loop of TrackingService next to the charge
 * detector and does nothing else; the charge row it belongs to is made by the detector after the
 * gun comes out, and [ChargeCurveFinalizer] joins the two.
 *
 * A session opens on the first tick with the plug in and a current into the pack (or the BMS in the
 * charging state), and closes when the plug comes out or the current has been absent for
 * [IDLE_CLOSE_MS]. DC (gun 3) is sampled every [DC_INTERVAL_MS], AC every [AC_INTERVAL_MS], and
 * out of turn when the current jumps by more than [JUMP_SHARE]. Rows wait in memory and go to the
 * database once a minute, so a killed process loses a minute at most; the process that comes back
 * mid-charge continues the session its predecessor left (same [ChargeSampleEntity.sessionKey]).
 *
 * While the head unit sleeps, nothing runs here: an overnight AC charge has no curve.
 */
@Singleton
class ChargeSessionSampler @Inject constructor(
    private val dao: ChargeSampleDao,
) {
    companion object {
        private const val TAG = "ChargeSampler"
        const val DC_INTERVAL_MS = 5_000L
        const val AC_INTERVAL_MS = 30_000L
        const val FLUSH_EVERY_MS = 60_000L

        /** No current this long with the plug in: the charge is over (or paused for good). */
        const val IDLE_CLOSE_MS = 10 * 60_000L

        /** A restarted process continues the session of a sample no older than this. */
        const val RESUME_WITHIN_MS = IDLE_CLOSE_MS

        /** A current change over this share of the last row's is written at once. */
        const val JUMP_SHARE = 0.05
        private const val JUMP_MIN_A = 3.0
        private const val MIN_GAP_MS = 1_000L
        private const val STARTS_AT_A = 1.0
        private const val BMS_CHARGING = 1
        private const val GUN_DC = 3
        private const val DC_GUESS_KW = 25.0
        private const val CELL_MV = 1000.0
        private const val MAX_WAITING = 2_000
    }

    private class Open(
        val key: Long,
        var lastRowTs: Long,
        var lastRowA: Double?,
        var lastCurrentTs: Long,
        var dc: Boolean,
    )

    private val mutex = Mutex()
    private var open: Open? = null
    private val buffer = ArrayList<ChargeSampleEntity>()
    private var lastFlushTs = 0L

    /** One tick of the polling loop. Cheap: a row is written to memory at most every few seconds. */
    suspend fun onSample(data: DiParsData, now: Long = System.currentTimeMillis()) {
        mutex.withLock {
            val plugged = AutoserviceChargingDetector.plugInserted(
                data.chargerConnectState, data.chargeConnectIndicator, data.chargeGunState,
            )
            val amps = data.hvCurrent
            val charging = (amps != null && amps < -STARTS_AT_A) || data.bmsState == BMS_CHARGING
            var session = open
            if (session != null && (!plugged || now - session.lastCurrentTs > IDLE_CLOSE_MS)) {
                closeLocked("plug=$plugged", now)
                session = null
            }
            if (session == null) {
                if (!plugged || !charging) return
                session = openLocked(now)
            }
            if (charging) session.lastCurrentTs = now
            session.dc = isDc(data, amps, session.dc)
            if (due(session, data, charging, now)) {
                buffer += rowOf(session.key, data, now)
                session.lastRowTs = now
                session.lastRowA = amps
            }
            if (buffer.isNotEmpty() && now - lastFlushTs >= FLUSH_EVERY_MS) flushLocked(now)
        }
    }

    /** Ends the open session, if any, and writes what is waiting. The charge detector calls it through the finalizer. */
    suspend fun closeAndFlush(now: Long = System.currentTimeMillis()) {
        mutex.withLock {
            closeLocked("finalize", now)
            flushLocked(now)
        }
    }

    private suspend fun openLocked(now: Long): Open {
        // A process that died mid-charge left its rows with no charge row: carry on under their key.
        val resumed = runCatching { dao.lastUnlinked() }.getOrNull()
            ?.takeIf { now - it.ts in 0..RESUME_WITHIN_MS }
        val session = Open(
            key = resumed?.sessionKey ?: now,
            lastRowTs = 0L,
            lastRowA = null,
            lastCurrentTs = now,
            dc = false,
        )
        open = session
        if (buffer.isEmpty()) lastFlushTs = now
        Log.i(TAG, "session open key=${session.key} resumed=${resumed != null}")
        return session
    }

    private suspend fun closeLocked(why: String, now: Long) {
        val session = open ?: return
        open = null
        Log.i(TAG, "session close key=${session.key} why=$why rows_waiting=${buffer.size}")
        // The charge detector looks for these rows right after the gun comes out.
        flushLocked(now)
    }

    @Suppress("TooGenericExceptionCaught") // any database failure keeps the rows for the next flush
    private suspend fun flushLocked(now: Long) {
        lastFlushTs = now
        if (buffer.isEmpty()) return
        val rows = buffer.toList()
        try {
            dao.insertAll(rows)
            buffer.clear()
        } catch (e: Exception) {
            // Keep the rows for the next flush, but not without bound: a broken database must not eat the heap.
            Log.w(TAG, "flush failed rows=${rows.size}: ${e.message}")
            if (buffer.size > MAX_WAITING) buffer.subList(0, buffer.size - MAX_WAITING).clear()
        }
    }

    private fun due(session: Open, data: DiParsData, charging: Boolean, now: Long): Boolean {
        val since = now - session.lastRowTs
        if (session.lastRowTs == 0L) return true
        if (since < MIN_GAP_MS) return false
        val interval = if (session.dc && charging) DC_INTERVAL_MS else AC_INTERVAL_MS
        if (since >= interval) return true
        val a = data.hvCurrent
        val last = session.lastRowA
        return a != null && last != null && abs(a - last) > maxOf(JUMP_MIN_A, abs(last) * JUMP_SHARE)
    }

    /** DC when the gun says so; a gun the car did not name falls back on the power. */
    private fun isDc(data: DiParsData, amps: Double?, was: Boolean): Boolean = when (data.chargeGunState) {
        GUN_DC -> true
        null, 0 -> {
            val kw = data.hvVoltage?.let { v -> amps?.let { v * -it / 1000.0 } }
            if (kw != null) kw >= DC_GUESS_KW else was
        }
        else -> false
    }

    private fun rowOf(key: Long, d: DiParsData, now: Long) = ChargeSampleEntity(
        sessionKey = key,
        ts = now,
        soc = d.soc,
        remainKwh = d.batteryRemainKwh,
        hvV = d.hvVoltage,
        hvA = d.hvCurrent,
        bmsAllowKw = d.bmsMaxChargeKw,
        batTMax = d.maxBatTemp,
        batTMin = d.minBatTemp,
        extT = d.exteriorTemp,
        cellMvMax = d.maxCellVoltage?.let { (it * CELL_MV).roundToInt() },
        cellMvMin = d.minCellVoltage?.let { (it * CELL_MV).roundToInt() },
        compressorW = d.compressorW,
        gun = d.chargeGunState,
        bmsState = d.bmsState,
    )
}
