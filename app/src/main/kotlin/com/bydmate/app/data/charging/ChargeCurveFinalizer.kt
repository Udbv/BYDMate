package com.bydmate.app.data.charging

import android.util.Log
import com.bydmate.app.data.local.dao.ChargeDetailsDao
import com.bydmate.app.data.local.dao.ChargeSampleDao
import com.bydmate.app.data.local.entity.ChargeDetailsEntity
import com.bydmate.app.data.repository.ChargeRepository
import com.bydmate.app.data.repository.SettingsRepository
import com.bydmate.app.util.AppStrings
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Joins the curve to the charge row. The charge detector writes the row after the gun comes out
 * (SESSION_CREATED); this takes the newest session of samples no charge has claimed, gives it the
 * row's id, adds the summary (`charge_details`), fills the empty columns of the row and, for a DC
 * charge, sends the short summary to the bot when the driver has it on.
 *
 * It never throws: the charge row exists whatever happens here.
 */
@Singleton
@Suppress("LongParameterList") // one dependency per thing it joins
class ChargeCurveFinalizer @Inject constructor(
    private val sampler: ChargeSessionSampler,
    private val sampleDao: ChargeSampleDao,
    private val detailsDao: ChargeDetailsDao,
    private val chargeRepo: ChargeRepository,
    private val settings: SettingsRepository,
    private val summarySink: ChargeSummarySink,
    private val strings: AppStrings,
) {
    companion object {
        private const val TAG = "ChargeCurve"

        /** The newest session counts for a charge only when it ended no earlier than this before the row was written. */
        const val MAX_AGE_MS = 6 * 60 * 60_000L

        /** The SoC the samples saw may differ from the row's by this much and still be the same charge. */
        private const val SOC_TOLERANCE = 3
    }

    sealed interface Outcome {
        /** The car recorded nothing: the head unit slept through the charge. */
        data object NoSamples : Outcome

        /** There are samples, but they do not belong to this charge row. */
        data object NotThisCharge : Outcome
        data class Linked(val details: ChargeDetailsEntity) : Outcome
        data class Failed(val message: String?) : Outcome
    }

    @Suppress("TooGenericExceptionCaught") // the charge row exists whatever happens here
    suspend fun onChargeCreated(chargeId: Long, now: Long = System.currentTimeMillis()): Outcome = try {
        link(chargeId, now)
    } catch (e: Exception) {
        Log.w(TAG, "charge#$chargeId: ${e.message}", e)
        Outcome.Failed(e.message)
    }

    private suspend fun link(chargeId: Long, now: Long): Outcome {
        sampler.closeAndFlush(now)
        val charge = chargeRepo.getChargeById(chargeId) ?: return Outcome.NoSamples
        val newest = sampleDao.lastUnlinked() ?: return Outcome.NoSamples.also { Log.i(TAG, "charge#$chargeId: no samples") }
        if (now - newest.ts > MAX_AGE_MS) return Outcome.NotThisCharge
        val samples = sampleDao.getBySession(newest.sessionKey).filter { it.chargeId == null }
        if (!socFits(samples.mapNotNull { it.soc }, charge.socStart, charge.socEnd)) {
            Log.i(TAG, "charge#$chargeId: the samples' SoC does not fit ${charge.socStart}..${charge.socEnd}")
            return Outcome.NotThisCharge
        }
        sampleDao.link(newest.sessionKey, chargeId)
        val analysis = ChargeDetailsCalculator.analyze(
            samples.map { it.copy(chargeId = chargeId) },
            ChargeContext(charge.socStart, charge.socEnd, charge.kwhCharged),
        ) ?: return Outcome.NoSamples
        val details = analysis.details.copy(chargeId = chargeId)
        detailsDao.upsert(details)
        val filled = ChargeDetailsCalculator.fillCharge(charge, analysis)
        if (filled != charge) chargeRepo.updateCharge(filled)
        Log.i(
            TAG,
            "charge#$chargeId linked rows=${samples.size} coverage=${details.coveragePct}% " +
                "verdict=${details.limitVerdict} pmax=${details.pMaxKw?.toInt()} kwh=${details.kwhIntegrated?.let { "%.1f".format(it) }}",
        )
        if (isDc(charge.type, samples.firstOrNull()?.gun) && settings.isTgChargeSummaryEnabled()) {
            runCatching { summarySink.send(chargeId, ChargeVerdictText.telegramSummary(strings, filled, details)) }
                .onFailure { Log.w(TAG, "charge#$chargeId summary not sent: ${it.message}") }
        }
        return Outcome.Linked(details)
    }

    /** The SoC the samples saw overlaps the climb the charge row records, give or take [SOC_TOLERANCE]. */
    private fun socFits(socs: List<Int>, from: Int?, to: Int?): Boolean {
        if (from == null || to == null || socs.isEmpty()) return true
        return socs.max() >= from - SOC_TOLERANCE && socs.min() <= to + SOC_TOLERANCE
    }

    private fun isDc(type: String?, gun: Int?): Boolean = type == "DC" || (type == null && gun == 3)
}
