package com.bydmate.app.data.charging

import com.bydmate.app.data.local.entity.ChargeSampleEntity
import com.bydmate.app.data.remote.DiParsData
import com.bydmate.app.data.remote.diParsData
import kotlin.math.roundToInt

/**
 * The six DC charges of 5, 12 and 13 December 2026 as the car logged them: one `tech:` line a
 * minute (the csv files under resources/charge-curve, no places, no addresses). [samples] spreads the minutes
 * over [stepS]-second readings by straight lines between them, which is what the 5 s sampler
 * would have seen on a curve that moves smoothly; a hole longer than 90 s stays a hole.
 */
object ChargeCurveFixtures {
    const val BASE_TS = 1_796_000_000_000L

    val ALL = listOf("20261205-1032", "20261205-1418", "20261205-1920", "20261205-2256", "20261212-1328", "20261213-1628")

    @Suppress("LongParameterList") // one parameter per column of the csv
    class Row(
        val tS: Long, val soc: Int, val remain: Double, val v: Int, val i: Double, val allowRaw: Int,
        val tMaxRaw: Int, val tMinRaw: Int, val comp: Int, val gun: Int, val bms: Int,
    )

    fun rows(name: String): List<Row> {
        val text = ChargeCurveFixtures::class.java.getResourceAsStream("/charge-curve/$name.csv")!!.bufferedReader().readText()
        return text.lineSequence().drop(1).filter { it.isNotBlank() }.map { line ->
            val c = line.split(',')
            Row(c[0].toLong(), c[1].toDouble().toInt(), c[2].toDouble(), c[3].toInt(), c[4].toDouble(), c[5].toInt(),
                c[6].toInt(), c[7].toInt(), c[8].toInt(), c[9].toInt(), c[10].toInt())
        }.toList()
    }

    /** What the driver's tick would carry for this row. */
    fun data(r: Row): DiParsData = diParsData(
        soc = r.soc, chargeGunState = r.gun, maxBatTemp = r.tMaxRaw - 40, minBatTemp = r.tMinRaw - 40,
    ).copy(
        hvVoltage = r.v, hvCurrent = r.i, batteryRemainKwh = r.remain, bmsMaxChargeKw = r.allowRaw / 10.0,
        compressorW = r.comp, bmsState = r.bms,
    )

    fun samples(name: String, stepS: Int = 5, base: Long = BASE_TS): List<ChargeSampleEntity> {
        val rows = rows(name)
        val out = mutableListOf<ChargeSampleEntity>()
        for ((n, a) in rows.withIndex()) {
            val b = rows.getOrNull(n + 1)
            out += entity(a, a.tS, 0.0, a, base)
            if (b == null || b.tS - a.tS > 90) continue
            var t = a.tS + stepS
            while (t < b.tS) {
                out += entity(a, t, (t - a.tS).toDouble() / (b.tS - a.tS), b, base)
                t += stepS
            }
        }
        return out
    }

    private fun entity(a: Row, tS: Long, f: Double, b: Row, base: Long): ChargeSampleEntity {
        fun mix(x: Double, y: Double) = x + (y - x) * f
        return ChargeSampleEntity(
            sessionKey = base,
            ts = base + tS * 1000,
            soc = mix(a.soc.toDouble(), b.soc.toDouble()).roundToInt(),
            remainKwh = mix(a.remain, b.remain),
            hvV = mix(a.v.toDouble(), b.v.toDouble()).roundToInt(),
            hvA = mix(a.i, b.i),
            bmsAllowKw = mix(a.allowRaw.toDouble(), b.allowRaw.toDouble()) / 10.0,
            batTMax = a.tMaxRaw - 40,
            batTMin = a.tMinRaw - 40,
            compressorW = mix(a.comp.toDouble(), b.comp.toDouble()).roundToInt(),
            gun = a.gun,
            bmsState = a.bms,
        )
    }
}
