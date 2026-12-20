package com.bydmate.app.domain.calculator

import android.content.Context
import android.util.Log
import com.bydmate.app.data.remote.DiParsData
import com.bydmate.app.diagnostics.TripDebugLog
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Where a measurement line goes: the logcat recording and the trip journal, both of which reach the owner's bot. */
fun interface RangeSink {
    fun emit(tag: String, body: String)
}

/**
 * The line goes to logcat at INFO (a `Log.d` is stripped from the release build, which is why the
 * old `range:` rows never reached a log) under the service's own tag, which the recording
 * already filters on, and to the trip journal under its own.
 */
internal object JournalSink : RangeSink {
    private const val LOGCAT_TAG = "TrackingService"

    override fun emit(tag: String, body: String) {
        Log.i(LOGCAT_TAG, "$tag $body")
        TripDebugLog.event(tag, body)
    }
}

/** The ranges the app showed when sessions began, kept for the trips of those sessions. */
@Singleton
class RangeStartStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<RangeStart> =
        prefs.getString(KEY_STARTS, "").orEmpty().lines().mapNotNull { RangeStart.decode(it) }

    @Synchronized
    fun has(ts: Long): Boolean = all().any { it.ts == ts }

    /** Adds [start]; one per session, the newest [MAX_KEPT] stay. */
    @Synchronized
    fun record(start: RangeStart) {
        val kept = (all().filter { it.ts != start.ts } + start).sortedBy { it.ts }.takeLast(MAX_KEPT)
        prefs.edit().putString(KEY_STARTS, kept.joinToString("\n") { it.encode() }).apply()
    }

    companion object {
        const val PREFS_NAME = "range_measure"
        private const val KEY_STARTS = "starts"
        private const val MAX_KEPT = 40
    }
}

/**
 * The per-percent breakdown of the range during a drive, and the note of what the range was when
 * the drive's session began. Called on every poll tick with the estimate the dashboard shows;
 * changes nothing the owner sees.
 */
@Singleton
class RangeMeasureLog(
    private val hasStart: (Long) -> Boolean,
    private val recordStart: (RangeStart) -> Unit,
    private val sink: RangeSink,
) {
    @Inject constructor(starts: RangeStartStore) : this(starts::has, starts::record, JournalSink)

    private val gate = StepGate()
    private var noteSession: Long? = null

    /**
     * [sessionStartTs] is the widget session's start, null while the car is off; [tripKm] how far
     * the session has come. [estimate] is null when the app has no range to show.
     */
    fun onTick(sessionStartTs: Long?, tripKm: Double?, estimate: RangeEstimate?, data: DiParsData) {
        if (sessionStartTs == null) {
            gate.reset()
            return
        }
        val soc = data.soc ?: return
        if (estimate == null) return
        noteStart(sessionStartTs, tripKm, estimate, soc, data)
        if (!gate.accept(soc)) return
        sink.emit(
            RangeLines.STEP_TAG,
            RangeLines.step(
                soc = soc,
                rangeKm = estimate.rangeKm,
                remainingKwh = estimate.remainingKwh,
                capacityKwh = estimate.capacityKwh,
                avgKwhPer100 = estimate.avgKwhPer100,
                breakdown = estimate.breakdown,
                bmsRemainKwh = data.batteryRemainKwh,
                extTempC = data.exteriorTemp,
            ),
        )
    }

    /**
     * The first range of a session counts as "the range at the start", unless the session is
     * already on its way (a restarted service), when the number would be the range of the middle
     * of a drive.
     */
    private fun noteStart(sessionStartTs: Long, tripKm: Double?, estimate: RangeEstimate, soc: Int, data: DiParsData) {
        if (noteSession == sessionStartTs) return
        noteSession = sessionStartTs
        if ((tripKm ?: 0.0) >= START_NOTE_MAX_KM || hasStart(sessionStartTs)) return
        recordStart(
            RangeStart(
                ts = sessionStartTs,
                rangeKm = estimate.rangeKm,
                remainingKwh = estimate.remainingKwh,
                avgKwhPer100 = estimate.avgKwhPer100,
                capacityKwh = estimate.capacityKwh,
                soc = soc,
                extTempC = data.exteriorTemp,
                batTempC = data.avgBatTemp,
            ),
        )
    }

    private companion object {
        const val START_NOTE_MAX_KM = 1.0
    }
}
