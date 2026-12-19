package com.bydmate.app.domain.battery

import kotlin.math.abs

/** How a cell tile is marked on top of its usual colour: nothing, far from the mean, the lowest, or the highest. */
enum class CellMark { NONE, DEVIATION, MIN, MAX }

/**
 * Marks the cells a driver wants to see at a glance: those further than [DEVIATION_MV] from the
 * mean of the pack, and the cell(s) with the lowest and with the highest voltage. Independent of [CellAnalyzer]'s
 * "honest conditions": it only reads the numbers as they are.
 */
object CellHighlight {

    /** A cell this far (strictly more) from the mean voltage is highlighted yellow. */
    const val DEVIATION_MV = 50

    /**
     * One mark per input cell, in the same order. A cell with 0 mV (no frame yet) or a negative
     * value is not valid: it is left out of the mean and never marked. With fewer than two valid
     * cells nothing is marked. The lowest cell(s) get [CellMark.MIN] and the highest [CellMark.MAX], both over a
     * deviation; when all valid cells are equal there is no minimum or maximum to point at.
     */
    fun classify(voltagesMv: List<Int>): List<CellMark> {
        val valid = voltagesMv.filter { it > 0 }
        if (valid.size < 2) return voltagesMv.map { CellMark.NONE }
        val mean = valid.average()
        val min = valid.min()
        val max = valid.max()
        val allEqual = max == min
        return voltagesMv.map { mv ->
            when {
                mv <= 0 -> CellMark.NONE
                !allEqual && mv == min -> CellMark.MIN
                !allEqual && mv == max -> CellMark.MAX
                abs(mv - mean) > DEVIATION_MV -> CellMark.DEVIATION
                else -> CellMark.NONE
            }
        }
    }
}
