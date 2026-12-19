package com.bydmate.app.domain.battery

import org.junit.Assert.assertEquals
import org.junit.Test

class CellHighlightTest {

    private val none = CellMark.NONE
    private val dev = CellMark.DEVIATION
    private val min = CellMark.MIN
    private val max = CellMark.MAX

    @Test
    fun normalPack_hasOnlyTheMinimumMarked() {
        val marks = CellHighlight.classify(listOf(3300, 3302, 3301, 3305, 3299))
        assertEquals(listOf(none, none, none, max, min), marks)
    }

    @Test
    fun deviationOfExactly50IsNotMarked() {
        // mean 3300; 3250 is the minimum, 3350 is exactly +50
        val marks = CellHighlight.classify(listOf(3250, 3300, 3350))
        assertEquals(listOf(min, none, max), marks)
    }

    @Test
    fun deviationOf51UpIsMarked() {
        val marks = CellHighlight.classify(listOf(3249, 3300, 3351))
        assertEquals(listOf(min, none, max), marks)
    }

    @Test
    fun deviationOf51DownIsMarkedAsMinimum() {
        val marks = CellHighlight.classify(listOf(3351, 3300, 3249))
        assertEquals(listOf(max, none, min), marks)
    }

    @Test
    fun highCellFarFromMeanIsMaxNotYellow() {
        val marks = CellHighlight.classify(listOf(3300, 3300, 3300, 3300, 3400, 3290))
        assertEquals(listOf(none, none, none, none, max, min), marks)
    }

    @Test
    fun cellFarFromMeanThatIsNeitherMinNorMaxIsYellow() {
        // mean 3350; 3430 is +80 but not the top (3500), 3200 is the minimum
        val marks = CellHighlight.classify(listOf(3200, 3350, 3430, 3500, 3270))
        assertEquals(listOf(min, none, dev, max, dev), marks)
    }

    @Test
    fun maxThatIsAlsoFarFromMeanIsMaxNotYellow() {
        val marks = CellHighlight.classify(listOf(3300, 3320, 3330, 3400))
        // mean 3337.5: 3400 is +62.5 (> 50) yet it is the maximum, so blue wins over yellow
        assertEquals(listOf(min, none, none, max), marks)
    }

    @Test
    fun severalEqualMaximaAreAllMarked() {
        val marks = CellHighlight.classify(listOf(3300, 3310, 3310, 3290))
        assertEquals(listOf(none, max, max, min), marks)
    }

    @Test
    fun severalEqualMinimaAreAllMarked() {
        val marks = CellHighlight.classify(listOf(3300, 3290, 3310, 3290))
        assertEquals(listOf(none, min, max, min), marks)
    }

    @Test
    fun zerosAreIgnoredInMeanAndNeverMarked() {
        val marks = CellHighlight.classify(listOf(0, 3300, 3300, 0, 3310))
        assertEquals(listOf(none, min, min, none, max), marks)
    }

    @Test
    fun fewerThanTwoValidCellsMarksNothing() {
        assertEquals(emptyList<CellMark>(), CellHighlight.classify(emptyList()))
        assertEquals(listOf(none), CellHighlight.classify(listOf(3300)))
        assertEquals(listOf(none, none, none), CellHighlight.classify(listOf(0, 3300, 0)))
    }

    @Test
    fun allEqualCellsMarkNothing() {
        assertEquals(listOf(none, none, none, none), CellHighlight.classify(listOf(3300, 3300, 3300, 3300)))
    }

    @Test
    fun innerCellsAtExactly50FromMeanAreNotYellowAnd51Is() {
        // all packs below have mean 3300, min 3200, max 3400
        assertEquals(
            listOf(min, none, none, none, none, none, max),
            CellHighlight.classify(listOf(3200, 3250, 3350, 3300, 3300, 3300, 3400)),
        )
        assertEquals(
            listOf(min, dev, dev, none, none, none, max),
            CellHighlight.classify(listOf(3200, 3249, 3351, 3300, 3300, 3300, 3400)),
        )
    }
}
