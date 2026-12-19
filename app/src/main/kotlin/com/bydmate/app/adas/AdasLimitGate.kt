package com.bydmate.app.adas

/**
 * Which of Waze's limits may go to the driving computer (#106). The car takes the sent limit as
 * its sign and as the speed-limit assist's limit, and with adaptive cruise following the assist a
 * wrong low value brakes the car, so the sender is stricter than the panel and the HUD:
 *
 * - only a value a road sign carries goes out ([SIGN_VALUES]: 20..130 in tens). Waze does show
 *   others: on 5.12 it read 5 for two seconds between two 50s near a destination (18:23:18) and 5
 *   as the first read after its window came back (23:26:30); both went out and the car showed the
 *   sign 5 within 1.5 s. A refused value is not replaced by a guess: after it is confirmed the
 *   sending stops and the car is back on its own camera;
 * - a rise, or a drop of at most [SMALL_DROP_KPH], goes out at once: it cannot brake the car hard;
 * - anything else (a larger drop, the first value of a stretch, a refused value) goes out only
 *   once Waze has read it at least [CONFIRM_READS] times in a row over at least [CONFIRM_MS];
 *   until then what was going out stays. One read is not enough: Waze's limit view is read
 *   through accessibility and a single read can be a half-drawn or passing value.
 *
 * Every refusal and every held drop is logged once per value. Not thread safe: one sending loop
 * owns it.
 */
class AdasLimitGate(private val log: (String) -> Unit = {}) {

    private var sending = 0
    private var candidate = 0
    private var candidateFirstReadMs = 0L
    private var candidateLastReadMs = 0L
    private var candidateReads = 0

    /**
     * The limit to send now, 0 for none. [wazeKph] is Waze's limit (0: it shows none or its
     * reading is too old) and [readMs] the time of the read that last gave it: two calls with the
     * same [readMs] are one Waze read.
     */
    fun offer(wazeKph: Int, readMs: Long): Int {
        if (wazeKph <= 0) {
            reset()
            return 0
        }
        if (wazeKph == sending) {
            candidate = 0
            return sending
        }
        val plausible = wazeKph in SIGN_VALUES
        if (plausible && sending > 0 && wazeKph >= sending - SMALL_DROP_KPH) {
            candidate = 0
            sending = wazeKph
            return sending
        }
        if (wazeKph != candidate) {
            candidate = wazeKph
            candidateFirstReadMs = readMs
            candidateLastReadMs = readMs
            candidateReads = 1
            log(
                if (plausible) "ADAS live: limit $wazeKph held until Waze confirms it (sending ${describe(sending)})"
                else "ADAS live: limit $wazeKph refused, not a sign value (sending ${describe(sending)})",
            )
        } else if (readMs != candidateLastReadMs) {
            candidateLastReadMs = readMs
            candidateReads++
        }
        if (candidateReads >= CONFIRM_READS && candidateLastReadMs - candidateFirstReadMs >= CONFIRM_MS) {
            if (plausible) {
                candidate = 0
                sending = wazeKph
            } else {
                // The candidate stays, so a refused value Waze keeps showing is logged once.
                if (sending > 0) log("ADAS live: limit $wazeKph refused again, sending stops")
                sending = 0
            }
        }
        return sending
    }

    /** Sending stopped for another reason (no Waze limit, GNSS pause): the next value starts anew. */
    fun reset() {
        sending = 0
        candidate = 0
        candidateReads = 0
    }

    private fun describe(kph: Int) = if (kph > 0) kph.toString() else "nothing"

    companion object {
        /** The limits Ukrainian and EU signs carry that a moving car should be held to. */
        val SIGN_VALUES: Set<Int> = (MIN_KPH..MAX_KPH step STEP_KPH).toSet()
        const val MIN_KPH = 20
        const val MAX_KPH = 130
        private const val STEP_KPH = 10
        const val SMALL_DROP_KPH = 10
        const val CONFIRM_READS = 2
        const val CONFIRM_MS = 1_000L
    }
}
