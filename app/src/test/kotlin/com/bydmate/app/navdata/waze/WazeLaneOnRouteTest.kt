package com.bydmate.app.navdata.waze

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which lanes of a strip the route takes, on strips drawn the way Waze draws them: 78 x 78 cells
 * on a dark bar, the route's arrows white and the rest grey (the lit and dim branches of the
 * 2026-12-16 drive measured 243 and 118).
 *
 * The owner saw one lane lit on the HUD where Waze lit two that both go straight on. The two
 * lanes there are different arrows - a plain straight one and a straight one with a turn branch -
 * so they hold different amounts of ink, and a rule that averages a whole cell calls the thinner
 * arrow "dim".
 */
class WazeLaneOnRouteTest {

    private val size = 78
    private val gap = 20
    /** Dark enough that a grey straight arrow scores about the 55 the drive logged for one. */
    private val dark = 0xFF0A0A0A.toInt()
    private val white = 0xFFF5F5F5.toInt()
    private val grey = 0xFF767676.toInt()

    private class Strip(val w: Int, val h: Int, bg: Int) {
        val px = IntArray(w * h) { bg }
        fun rect(x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
            for (y in y0..y1) for (x in x0..x1) if (x in 0 until w && y in 0 until h) px[y * w + x] = c
        }
        fun headUp(cx: Int, top: Int, half: Int, len: Int, c: Int) {
            for (dy in 0 until len) {
                val hw = half * dy / len
                rect(cx - hw, top + dy, cx + hw, top + dy, c)
            }
        }
        fun headRight(right: Int, cy: Int, half: Int, len: Int, c: Int) {
            for (dx in 0 until len) {
                val hh = half * dx / len
                rect(right - dx, cy - hh, right - dx, cy + hh, c)
            }
        }
        fun headLeft(left: Int, cy: Int, half: Int, len: Int, c: Int) {
            for (dx in 0 until len) {
                val hh = half * dx / len
                rect(left + dx, cy - hh, left + dx, cy + hh, c)
            }
        }
    }

    private fun strip(lanes: Int) = Strip(lanes * size + (lanes - 1) * gap, size, dark)

    private fun cells(lanes: Int): List<WazeLaneSegmenter.Box> = List(lanes) { i ->
        val x = i * (size + gap)
        WazeLaneSegmenter.Box(x, 0, x + size, size)
    }

    private fun Strip.straight(lane: Int, color: Int) {
        val x = lane * (size + gap)
        rect(x + 37, 16, x + 41, 74, color)
        headUp(x + 39, 4, 10, 14, color)
    }

    /** Straight on with a branch to the right, each in its own colour. */
    private fun Strip.straightAndRight(lane: Int, straight: Int, right: Int) {
        val x = lane * (size + gap)
        rect(x + 30, 40, x + 58, 44, right)
        headRight(x + 72, 42, 9, 13, right)
        rect(x + 28, 16, x + 32, 74, straight)
        headUp(x + 30, 4, 9, 12, straight)
    }

    private fun Strip.leftTurn(lane: Int, color: Int) {
        val x = lane * (size + gap)
        rect(x + 46, 26, x + 50, 74, color)
        rect(x + 19, 22, x + 50, 26, color)
        headLeft(x + 5, 24, 10, 14, color)
    }

    private fun onRoute(strip: Strip, lanes: Int): BooleanArray =
        WazeLaneSegmenter.onRoute(strip.px, strip.w, cells(lanes))

    @Test fun `two lanes that both go straight on are both on the route`() {
        // Left turn only (off the route) | straight | straight or right, going straight.
        val s = strip(3).apply {
            leftTurn(0, grey)
            straight(1, white)
            straightAndRight(2, straight = white, right = grey)
        }
        // The whole-cell mean the lanes used to be judged by: the plain arrow falls short of
        // nine tenths of the one with a branch, although both are drawn in the same white.
        val means = cells(3).map { WazeLaneSegmenter.cellScore(s.px, s.w, it.left, it.top, it.width, it.height) }
        assertTrue(means[1] < means[2] * WazeLaneSegmenter.ON_ROUTE_FRACTION)

        assertArrayEquals(booleanArrayOf(false, true, true), onRoute(s, 3))
    }

    @Test fun `a lit turn lane and a lit straight lane with less ink are both on the route`() {
        val s = strip(2).apply {
            leftTurn(0, white)
            straight(1, white)
        }
        assertArrayEquals(booleanArrayOf(true, true), onRoute(s, 2))
    }

    @Test fun `a dim lane with more ink than the lit one stays off the route`() {
        val s = strip(2).apply {
            straight(0, white)
            straightAndRight(1, straight = grey, right = grey)
        }
        assertArrayEquals(booleanArrayOf(true, false), onRoute(s, 2))
    }

    @Test fun `one lit lane among dim ones is the only one on the route`() {
        val s = strip(3).apply {
            leftTurn(0, grey)
            leftTurn(1, white)
            straight(2, grey)
        }
        assertArrayEquals(booleanArrayOf(false, true, false), onRoute(s, 3))
    }

    @Test fun `a cell outside the buffer and an empty strip are never on the route`() {
        val s = strip(1).apply { straight(0, white) }
        val outside = WazeLaneSegmenter.Box(size, 0, 2 * size, size)
        assertArrayEquals(
            booleanArrayOf(true, false),
            WazeLaneSegmenter.onRoute(s.px, s.w, cells(1) + outside),
        )
        assertArrayEquals(BooleanArray(0), WazeLaneSegmenter.onRoute(s.px, s.w, emptyList()))
    }
}
