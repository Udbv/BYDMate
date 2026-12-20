package com.bydmate.app.data.charging

import com.bydmate.app.data.local.dao.ChargeSampleDao
import com.bydmate.app.data.local.entity.ChargeSampleEntity

/** The sample table in memory, with the same meaning as the SQL of the real DAO. */
class FakeChargeSampleDao : ChargeSampleDao {
    val rows = mutableListOf<ChargeSampleEntity>()
    private var nextId = 1L
    var failInserts = false

    override suspend fun insertAll(samples: List<ChargeSampleEntity>) {
        if (failInserts) error("disk full")
        samples.forEach { rows += it.copy(id = nextId++) }
    }

    override suspend fun getByCharge(chargeId: Long) = rows.filter { it.chargeId == chargeId }.sortedBy { it.ts }
    override suspend fun getBySession(sessionKey: Long) = rows.filter { it.sessionKey == sessionKey }.sortedBy { it.ts }
    override suspend fun countByCharge(chargeId: Long) = rows.count { it.chargeId == chargeId }
    override suspend fun lastUnlinked() = rows.filter { it.chargeId == null }.maxByOrNull { it.ts }

    override suspend fun link(sessionKey: Long, chargeId: Long): Int {
        var n = 0
        rows.replaceAll { if (it.sessionKey == sessionKey && it.chargeId == null) { n++; it.copy(chargeId = chargeId) } else it }
        return n
    }

    override suspend fun deleteUnlinkedBefore(cutoff: Long) = rows.count { it.chargeId == null && it.ts < cutoff }
        .also { rows.removeAll { r -> r.chargeId == null && r.ts < cutoff } }

    override suspend fun getCount() = rows.size
    override suspend fun thinOldDc(cutoff: Long, intervalMs: Long) = 0
    override suspend fun thinOldAc(cutoff: Long, intervalMs: Long) = 0
}
