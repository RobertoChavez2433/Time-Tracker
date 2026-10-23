package com.robertochavez.timetracker.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Transaction
import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface HubSyncRecordDao {
    @Query("SELECT * FROM hub_sync_records ORDER BY updatedAtEpochMillis DESC")
    fun observeAll(): Flow<List<HubSyncRecordEntity>>

    @Query("SELECT * FROM hub_sync_records WHERE state = 'PENDING' ORDER BY updatedAtEpochMillis ASC")
    suspend fun getTransferable(): List<HubSyncRecordEntity>

    @Query(
        "UPDATE hub_sync_records SET state = 'PENDING', transferId = NULL " +
            "WHERE state = 'TRANSFERRED' AND updatedAtEpochMillis < :cutoffEpochMillis",
    )
    suspend fun requeueStaleTransfers(cutoffEpochMillis: Long)

    @Query("SELECT * FROM hub_sync_records WHERE sourceId = :sourceId LIMIT 1")
    suspend fun get(sourceId: String): HubSyncRecordEntity?

    @Query("SELECT * FROM hub_sync_records")
    suspend fun getAll(): List<HubSyncRecordEntity>

    @Transaction
    suspend fun enqueueRevision(record: HubSyncRecordEntity) {
        val existing = get(record.sourceId)
        if (existing?.contentHash == record.contentHash && existing.deleted == record.deleted) return
        upsert(
            record.copy(
                revision = (existing?.revision ?: 0) + 1,
                createdAtEpochMillis = existing?.createdAtEpochMillis ?: record.createdAtEpochMillis,
            ),
        )
    }

    /** The transaction compares the entire snapshot, including transfer state.
     * An old HTTP response must never restore old JSON over a newer revision.
     */
    @Transaction
    suspend fun replaceIfCurrent(expected: HubSyncRecordEntity, replacement: HubSyncRecordEntity): Boolean {
        if (get(expected.sourceId) != expected) return false
        upsert(replacement)
        return true
    }

    @Upsert
    suspend fun upsert(record: HubSyncRecordEntity)

    @Query("DELETE FROM hub_sync_records")
    suspend fun deleteAll()

    @Query("UPDATE hub_sync_records SET state = 'PENDING', transferId = NULL, sanitizedError = NULL")
    suspend fun markAllPending()

    // Retain the revision counter when the user discards a failed transfer.
    @Query("UPDATE hub_sync_records SET state = 'DISCARDED' WHERE state = 'FAILED'")
    suspend fun deleteFailed()
}
