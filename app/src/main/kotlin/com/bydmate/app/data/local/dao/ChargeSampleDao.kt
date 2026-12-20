package com.bydmate.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.bydmate.app.data.local.entity.ChargeSampleEntity

@Dao
interface ChargeSampleDao {
    @Insert
    suspend fun insertAll(samples: List<ChargeSampleEntity>)

    @Query("SELECT * FROM charge_samples WHERE charge_id = :chargeId ORDER BY ts")
    suspend fun getByCharge(chargeId: Long): List<ChargeSampleEntity>

    @Query("SELECT * FROM charge_samples WHERE session_key = :sessionKey ORDER BY ts")
    suspend fun getBySession(sessionKey: Long): List<ChargeSampleEntity>

    @Query("SELECT COUNT(*) FROM charge_samples WHERE charge_id = :chargeId")
    suspend fun countByCharge(chargeId: Long): Int

    /** The newest sample no charge row has claimed yet: where a restarted process picks the session up. */
    @Query("SELECT * FROM charge_samples WHERE charge_id IS NULL ORDER BY ts DESC LIMIT 1")
    suspend fun lastUnlinked(): ChargeSampleEntity?

    /** Hands the session to the charge row the detector wrote. Returns how many samples it claimed. */
    @Query("UPDATE charge_samples SET charge_id = :chargeId WHERE session_key = :sessionKey AND charge_id IS NULL")
    suspend fun link(sessionKey: Long, chargeId: Long): Int

    /** Samples of a session that never got a charge row (a drive-off before the catch-up, a refused charge). */
    @Query("DELETE FROM charge_samples WHERE charge_id IS NULL AND ts < :cutoff")
    suspend fun deleteUnlinkedBefore(cutoff: Long): Int

    @Query("SELECT COUNT(*) FROM charge_samples")
    suspend fun getCount(): Int

    /**
     * Keeps the first sample of every [intervalMs] slot of a DC session (gun 3) older than [cutoff]
     * and drops the rest; sessions of another kind are left alone, see [thinOldAc].
     */
    @Query("""
        DELETE FROM charge_samples
        WHERE ts < :cutoff AND gun = 3
        AND id NOT IN (
            SELECT MIN(id) FROM charge_samples
            WHERE ts < :cutoff AND gun = 3
            GROUP BY session_key, (ts / :intervalMs)
        )
    """)
    suspend fun thinOldDc(cutoff: Long, intervalMs: Long): Int

    /** The same for every session that is not DC: an AC plug, or a gun the car did not name. */
    @Query("""
        DELETE FROM charge_samples
        WHERE ts < :cutoff AND (gun IS NULL OR gun != 3)
        AND id NOT IN (
            SELECT MIN(id) FROM charge_samples
            WHERE ts < :cutoff AND (gun IS NULL OR gun != 3)
            GROUP BY session_key, (ts / :intervalMs)
        )
    """)
    suspend fun thinOldAc(cutoff: Long, intervalMs: Long): Int
}
