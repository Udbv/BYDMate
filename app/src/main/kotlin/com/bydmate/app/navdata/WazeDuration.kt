package com.bydmate.app.navdata

/** Waze remaining-time labels -> seconds (#111). Unit words come from the language packs. */
object WazeDuration {
    private const val MAX_ETA_SECONDS = 30 * 24 * 60 * 60

    /** Waze draws no-break and narrow no-break spaces (and bidi marks) into its labels; the JVM `\s`
     *  matches none of them, so "1\u00A0h 25 min" lost its hour. Every separator becomes one plain space. */
    internal fun normalizeLabel(s: String): String =
        s.replace(LABEL_SEPARATORS, " ").replace(BIDI_MARKS, "").trim()

    private val LABEL_SEPARATORS = Regex("""[\p{Z}\s]+""")
    private val BIDI_MARKS = Regex("""[\u200B-\u200F\u202A-\u202E\u2066-\u2069\uFEFF]""")
    private val CLOCK_DURATION = Regex("""(?<![\d:.])(\d{1,3}):([0-5]\d)(?![\d:])""")
    private val UNIT_TOKEN = Regex("""(?<![-+\d.,:])(\d{1,5})\s?(\p{L}+)\.?""")
    private val HOUR_UNITS: Set<String> get() = NavPhraseTables.current.tables.flatMap { it.units["hour"].orEmpty() }.map { it.lowercase() }.toSet()
    private val MINUTE_UNITS: Set<String> get() = NavPhraseTables.current.tables.flatMap { it.units["minute"].orEmpty() }.map { it.lowercase() }.toSet()
    private val AM_PM = Regex("""(?<![\p{L}])(am|pm|a\.m|p\.m)(?![\p{L}])""", RegexOption.IGNORE_CASE)

    /** Waze duration label -> remaining seconds, 0 when unknown (the hub then keeps the last value).
     *  Forms: "1 h 25 min", "1 год 25 хв", "1 ч 25 мин", "85 min", "2 h", "1h25m", "1:25", "1:25 h",
     *  with any no-break spaces and trailing periods. A wall-clock time ("3:40 PM", "15:40") and a
     *  zero duration ("0 min") return 0. "< 1 min" is one minute. */
    fun parseSeconds(etaTime: String?): Int {
        val s = normalizeLabel(etaTime ?: return 0)
        if (s.isEmpty() || AM_PM.containsMatchIn(s)) return 0
        val hourUnits = HOUR_UNITS
        val (hours, minutes) = unitPairs(s, hourUnits, MINUTE_UNITS) ?: clockPair(s, hourUnits) ?: return 0
        if (hours > MAX_ETA_SECONDS / 3600L || minutes > MAX_ETA_SECONDS / 60L) return 0
        return plausibleEtaSeconds(hours * 3600L + minutes * 60L)
    }

    /** "1 h 25 min" and its relatives -> (hours, minutes); null when no number carries a unit. */
    private fun unitPairs(s: String, hourUnits: Set<String>, minuteUnits: Set<String>): Pair<Long, Long>? {
        var hours = 0L
        var minutes = 0L
        var seen = false
        for (m in UNIT_TOKEN.findAll(s)) {
            val n = m.groupValues[1].toLongOrNull()
            val unit = m.groupValues[2].lowercase()
            val isHour = unit in hourUnits
            // "1h25m": a bare "m" is minutes only next to hours, never metres here.
            val isMinute = unit in minuteUnits || (unit == "m" && hours > 0)
            if (n == null || !(isHour || isMinute)) continue
            if (isHour) hours += n else minutes += n
            seen = true
        }
        return if (seen) hours to minutes else null
    }

    /** "1:25" / "1:25 h" -> (hours, minutes). A bare clock of 10:00 or later is a wall-clock time. */
    private fun clockPair(s: String, hourUnits: Set<String>): Pair<Long, Long>? {
        val c = CLOCK_DURATION.find(s) ?: return null
        val h = c.groupValues[1].toLongOrNull() ?: return null
        val tail = s.substring(c.range.last + 1).trimStart().takeWhile { it.isLetter() }.lowercase()
        if (h >= 10 && tail !in hourUnits) return null
        return h to (c.groupValues[2].toLongOrNull() ?: return null)
    }

    private fun plausibleEtaSeconds(seconds: Long): Int =
        seconds.takeIf { it in 1..MAX_ETA_SECONDS.toLong() }?.toInt() ?: 0
}
