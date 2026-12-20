package com.bydmate.app.adas

import com.bydmate.app.navdata.NavGuidanceHub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which Waze limits reach the driving computer (#106). */
class AdasLimitGateTest {

    private val lines = mutableListOf<String>()
    private val gate = AdasLimitGate { lines += it }

    /** Two reads a second apart: the gate is sending [kph]. */
    private fun settle(kph: Int, atMs: Long = 0L) {
        gate.offer(kph, atMs)
        assertEquals(kph, gate.offer(kph, atMs + 1_000))
    }

    @Test fun `the first limit of a stretch waits for a second Waze read a second later`() {
        assertEquals(0, gate.offer(50, 1_000))
        assertEquals("the same read, polled again", 0, gate.offer(50, 1_000))
        assertEquals("a second read too soon", 0, gate.offer(50, 1_400))
        assertEquals(50, gate.offer(50, 2_000))
    }

    @Test fun `5_12 18_23 - a 5 between two 50s never goes out and 50 stays`() {
        settle(50)
        // 18:23:18.828 Waze reads 5; the sender polls it four times before 50 is back at 18:23:20.9.
        repeat(4) { assertEquals(50, gate.offer(5, 10_000)) }
        assertEquals(50, gate.offer(50, 12_000))
        assertEquals(1, lines.count { "limit 5 refused" in it })
    }

    @Test fun `5_12 23_26 - a 5 as the first read sends nothing, however long Waze shows it`() {
        for (t in 0L..480_000L step 3_000L) assertEquals(0, gate.offer(5, t))
        assertEquals(listOf("ADAS live: limit 5 refused, not a sign value (sending nothing)"), lines)
    }

    @Test fun `a refused value that Waze confirms stops the sending`() {
        settle(50)
        assertEquals(50, gate.offer(5, 10_000))
        assertEquals("the car goes back to its own camera", 0, gate.offer(5, 13_000))
        assertTrue(lines.any { "sending stops" in it })
        assertEquals("and 50 has to be confirmed anew", 0, gate.offer(50, 16_000))
        assertEquals(50, gate.offer(50, 19_000))
    }

    @Test fun `19_12 20_48 - a drop from 90 to 50 goes out only after Waze confirms it`() {
        settle(90)
        // 20:48:41.496 the first read with 50; the next came at 20:48:46.162.
        assertEquals(90, gate.offer(50, 41_496))
        assertEquals(90, gate.offer(50, 41_496))
        assertEquals(50, gate.offer(50, 46_162))
        assertEquals(1, lines.count { "limit 50 held until Waze confirms it (sending 90)" in it })
    }

    @Test fun `a drop Waze takes back is never sent`() {
        settle(90)
        assertEquals(90, gate.offer(50, 10_000))
        assertEquals(90, gate.offer(90, 11_000))
        assertEquals("the count starts anew", 90, gate.offer(50, 12_000))
        assertEquals(50, gate.offer(50, 13_000))
    }

    @Test fun `a rise and a drop of ten go out at once`() {
        settle(50)
        assertEquals(90, gate.offer(90, 10_000))
        assertEquals(80, gate.offer(80, 11_000))
        assertEquals(80, gate.offer(60, 12_000))
    }

    @Test fun `only sign values pass`() {
        for (kph in listOf(1, 5, 10, 15, 25, 45, 55, 135, 140, 250, 999)) {
            val g = AdasLimitGate()
            g.offer(kph, 0)
            assertEquals("$kph", 0, g.offer(kph, 5_000))
        }
        for (kph in 20..130 step 10) {
            val g = AdasLimitGate()
            g.offer(kph, 0)
            assertEquals(kph, g.offer(kph, 5_000))
        }
    }

    @Test fun `a refused value above what goes out is not sent either`() {
        settle(50)
        assertEquals(50, gate.offer(55, 10_000))
        assertEquals(0, gate.offer(55, 12_000))
    }

    @Test fun `no Waze limit stops at once and the next value is confirmed anew`() {
        settle(90)
        assertEquals(0, gate.offer(0, 10_000))
        assertEquals(0, gate.offer(90, 11_000))
        assertEquals(90, gate.offer(90, 12_000))
    }

    @Test fun `a reset forgets a half confirmed drop`() {
        settle(90)
        gate.offer(50, 10_000)
        gate.reset()
        assertEquals(0, gate.offer(50, 12_000))
        assertEquals(50, gate.offer(50, 13_000))
    }

    @Test fun `the sender builds no frame for a limit the gate holds back`() {
        fun snap(limit: Int, readMs: Long) = NavGuidanceHub.Snapshot(speedLimit = limit, speedLimitMs = readMs)
        assertNull(AdasLimitSender.framesFor(snap(5, 0), gate))
        assertNull(AdasLimitSender.framesFor(snap(5, 3_000), gate))
        assertNull(AdasLimitSender.framesFor(snap(50, 6_000), gate))
        val frames = AdasLimitSender.framesFor(snap(50, 9_000), gate)!!
        assertEquals("SpdLmtSpeedValue=50 SpdLmtEleEyeDist=0 DistToDsttn=0 TimeToDsttn=0", frames[1].fields)
        // 50 on the wire is field 8 as one varint byte, 0x32: the frame the car took as 50 nine times in December.
        assertEquals("0a024032", frames[1].hex)
    }
}
