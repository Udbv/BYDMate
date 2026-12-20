package com.bydmate.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.bydmate.app.data.local.entity.ChargeDetailsEntity

@Dao
interface ChargeDetailsDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(details: ChargeDetailsEntity)

    @Query("SELECT * FROM charge_details WHERE charge_id = :chargeId")
    suspend fun getByCharge(chargeId: Long): ChargeDetailsEntity?

    @Query("SELECT COUNT(*) FROM charge_details")
    suspend fun getCount(): Int
}
