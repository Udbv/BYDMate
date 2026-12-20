package com.bydmate.app.data.local

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.bydmate.app.data.local.dao.ChargePointDao
import com.bydmate.app.data.local.dao.ChargeSampleDao
import com.bydmate.app.data.local.dao.TripPointDao
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Daily worker that thins old data points to save disk space.
 *
 * Thinning tiers:
 * - trip points: full resolution for 30 days, then ~1 point per 5 sec (the trip window
 *   cursor needs dense points; energy stays exact through the cumulative counter)
 * - charge points: full resolution for 7 days, ~1 per 15 sec up to 30 days, then ~1 per 60 sec
 * - charge samples (the charging curve): full resolution for 180 days, then DC ~1 per 15 sec and
 *   AC ~1 per 2 min; samples no charge row ever claimed go after 7 days
 */
@HiltWorker
class DataThinningWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val tripPointDao: TripPointDao,
    private val chargePointDao: ChargePointDao,
    private val chargeSampleDao: ChargeSampleDao,
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "DataThinning"
        const val WORK_NAME = "data_thinning"
        private const val DAYS_7_MS = 7L * 24 * 60 * 60 * 1000
        private const val DAYS_30_MS = 30L * 24 * 60 * 60 * 1000
        private const val INTERVAL_15S = 15_000L
        private const val INTERVAL_60S = 60_000L
        private const val INTERVAL_5S = 5_000L
        private const val DAYS_180_MS = 180L * 24 * 60 * 60 * 1000
        private const val INTERVAL_2MIN = 120_000L

        /** How long samples that no charge row claimed are kept: a charge row is written right after the plug comes out. */
        const val UNLINKED_SAMPLES_KEEP_MS = DAYS_7_MS

        internal suspend fun thin(
            tripPointDao: TripPointDao,
            chargePointDao: ChargePointDao,
            now: Long,
            chargeSampleDao: ChargeSampleDao? = null,
        ) {
            val cutoff30 = now - DAYS_30_MS
            val cutoff7 = now - DAYS_7_MS
            tripPointDao.thinOldPoints(cutoff30, INTERVAL_5S)
            chargePointDao.thinOldPoints(cutoff7, INTERVAL_15S)
            chargePointDao.thinOldPoints(cutoff30, INTERVAL_60S)
            chargeSampleDao?.let { samples ->
                samples.deleteUnlinkedBefore(now - UNLINKED_SAMPLES_KEEP_MS)
                val cutoff180 = now - DAYS_180_MS
                samples.thinOldDc(cutoff180, INTERVAL_15S)
                samples.thinOldAc(cutoff180, INTERVAL_2MIN)
            }
        }
    }

    override suspend fun doWork(): Result {
        return try {
            val now = System.currentTimeMillis()
            val tripsBefore = tripPointDao.getCount()
            val chargesBefore = chargePointDao.getCount()
            val samplesBefore = chargeSampleDao.getCount()

            thin(tripPointDao, chargePointDao, now, chargeSampleDao)

            val tripsAfter = tripPointDao.getCount()
            val chargesAfter = chargePointDao.getCount()
            val tripsDeleted = tripsBefore - tripsAfter
            val chargesDeleted = chargesBefore - chargesAfter
            val samplesDeleted = samplesBefore - chargeSampleDao.getCount()

            if (tripsDeleted > 0 || chargesDeleted > 0 || samplesDeleted > 0) {
                Log.i(TAG, "Thinned: trip_points $tripsBefore→$tripsAfter (-$tripsDeleted), charge_points $chargesBefore→$chargesAfter (-$chargesDeleted), charge_samples -$samplesDeleted")
            }

            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Data thinning failed: ${e.message}", e)
            Result.retry()
        }
    }
}
