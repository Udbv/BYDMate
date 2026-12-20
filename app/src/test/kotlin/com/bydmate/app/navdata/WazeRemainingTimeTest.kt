package com.bydmate.app.navdata

import com.bydmate.app.diagnostics.TraceRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** #111: the remaining time Waze writes, in every form and locale, with the spaces it really uses. */
class WazeRemainingTimeTest {

    @get:Rule val trace = TraceRecorder()

    @Before fun setUp() {
        NaviPhraseFixtures.load()
        WazeEtaFormatLog.reset()
    }

    private val nb = "\u00A0"
    private val nnb = "\u202F"
    private fun eta(s: String?) = WazeGuidanceParser.parseDurationSeconds(s)
    private val h25 = 85 * 60

    @Test fun `hours and minutes in every locale`() {
        listOf(
            "1 год 25 хв", "1 h 25 min", "1 ч 25 мин", "1 hr 25 mins", "1 hour 25 minutes",
            "1 година 25 хвилин", "1 час 25 минут", "1h 25m", "1h25m", "1 год. 25 хв.", "1 ч. 25 мин.",
            "1 小时 25 分钟", "1 hod 25 min",
        ).forEach { assertEquals(it, h25, eta(it)) }
    }

    @Test fun `no-break and narrow no-break spaces keep the hours`() {
        // The 19.12 bug: the JVM \s skips these, "1<nb>год 5 хв" used to read as 5 min.
        assertEquals(65 * 60, eta("1${nb}год 5${nb}хв"))
        assertEquals(65 * 60, eta("1${nnb}h${nb}5${nnb}min"))
        assertEquals(h25, eta("1${nb}h${nb}25${nb}min"))
        assertEquals(2 * 3600, eta("2${nb}год"))
        assertEquals(25 * 60, eta("25${nnb}хв"))
        assertEquals(h25, eta("\u200E1 h 25 min\u200F"))
    }

    @Test fun `minutes only and hours only`() {
        assertEquals(85 * 60, eta("85 min"))
        assertEquals(85 * 60, eta("85 хв"))
        assertEquals(25 * 60, eta("25 мин"))
        assertEquals(2 * 3600, eta("2 год"))
        assertEquals(2 * 3600, eta("2 h"))
        assertEquals(3 * 3600, eta("3 ч"))
    }

    @Test fun `colon form`() {
        assertEquals(h25, eta("1:25"))
        assertEquals(h25, eta("1:25 h"))
        assertEquals(h25, eta("1:25 год"))
        assertEquals(12 * 3600 + 5 * 60, eta("12:05 h"))
    }

    @Test fun `wall clock and junk are unknown not zero minutes`() {
        assertEquals(0, eta("15:40"))
        assertEquals(0, eta("3:40 PM"))
        assertEquals(0, eta("arrive"))
        assertEquals(0, eta(""))
        assertEquals(0, eta(null))
    }

    @Test fun `next to the destination`() {
        assertEquals(0, eta("0 хв"))
        assertEquals(0, eta("0 min"))
        assertEquals(60, eta("< 1 хв"))
        assertEquals(60, eta("<1 min"))
        assertEquals(60, eta("1 min"))
        assertEquals(60, eta("< 1${nb}min"))
    }

    @Test fun `distance with no-break spaces`() {
        assertEquals(128_000, WazeGuidanceParser.parseDistanceText("128${nb}km"))
        assertEquals(128_000, WazeGuidanceParser.parseDistanceText("128${nnb}км"))
        assertEquals(1200, WazeGuidanceParser.parseDistanceText("1,2${nb}км"))
        assertEquals(350, WazeGuidanceParser.parseDistanceText("350${nb}м"))
    }

    @Test fun `format log writes the raw string once per shape`() {
        WazeEtaFormatLog.note("1 год 25 хв", h25)
        WazeEtaFormatLog.note("2 год 40 хв", 9600)       // same shape: silent
        WazeEtaFormatLog.note("55 хв", 55 * 60)          // new shape
        WazeEtaFormatLog.note("гм?", 0)                  // unknown: logged
        WazeEtaFormatLog.note("гм?", 0)
        val lines = trace.events().filter { "eta-format" in it }
        assertEquals(3, lines.size)
        assertTrue(lines[0], "raw=1_???_25_??" in lines[0] && "cp=433" in lines[0])
        assertTrue(lines[2], "known=false" in lines[2])
    }

    @Test fun `a long or odd string is counted not logged`() {
        WazeEtaFormatLog.note("Вулиця Шевченка 12 вул. дуже довга назва тут", 0)
        val line = trace.events().single { "eta-format" in it }
        assertTrue(line, "Шевченка" !in line)
    }
}
