package com.robertochavez.timetracker.core.sync

import com.robertochavez.timetracker.core.database.dao.HubSyncRecordDao
import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HubSyncRepository @Inject constructor(private val dao: HubSyncRecordDao, private val clock: Clock) {
    fun observeStatus(): Flow<HubSyncStatus> = dao.observeAll().map { records ->
        HubSyncStatus(
            pending = records.count { it.state == HubSyncState.PENDING.name || it.state == HubSyncState.TRANSFERRED.name },
            failed = records.count { it.state == HubSyncState.FAILED.name },
            accepted = records.count { it.state == HubSyncState.ACCEPTED.name },
            lastMessage = records.firstOrNull()?.let { "${it.state.lowercase()} · ${it.sourceId}" } ?: "No records queued",
        )
    }

    suspend fun enqueue(sourceId: String, type: HubPayloadType, json: String, deleted: Boolean = false) {
        val now = clock.millis()
        val canonical = ReceiverJson.canonical(JSONObject(json))
        val hash = ReceiverJson.sha256(canonical)
        dao.enqueueRevision(
            HubSyncRecordEntity(
                sourceId = sourceId,
                payloadType = type.name,
                deterministicJson = canonical,
                contentHash = hash,
                state = HubSyncState.PENDING.name,
                transferId = null,
                attemptCount = 0,
                createdAtEpochMillis = now,
                updatedAtEpochMillis = now,
                lastAttemptAtEpochMillis = null,
                sanitizedError = null,
                sourceTimestampEpochMillis = now,
                deleted = deleted,
            ),
        )
    }

    suspend fun tombstoneMissingSources(currentSourceIds: Set<String>) {
        dao.getAll().filter { !it.deleted && it.sourceId !in currentSourceIds }.forEach { old ->
            enqueue(old.sourceId, HubPayloadType.valueOf(old.payloadType), old.deterministicJson, deleted = true)
        }
    }

    suspend fun transferable(): List<HubSyncRecordEntity> = dao.getTransferable()

    suspend fun requeueStaleTransfers() = dao.requeueStaleTransfers(clock.millis() - STALE_TRANSFER_MILLIS)

    suspend fun transferred(records: List<HubSyncRecordEntity>, transferId: String) =
        update(records, HubSyncState.TRANSFERRED, transferId, null)

    suspend fun applyReceipt(receipt: HubReceipt) {
        val exact = receipt.acceptedRevisions.associateBy { it.sourceId }
        (receipt.acceptedSourceIds + exact.keys).forEach { sourceId ->
            dao.get(sourceId)?.let { current ->
                val revision = exact[sourceId]
                val matches = if (revision != null) {
                    current.revision == revision.revision && current.contentHash == revision.sha256
                } else {
                    // Legacy bridge receipts are safe only while the transfer
                    // ID still belongs to the unchanged current snapshot.
                    current.transferId == receipt.transferId
                }
                if (matches && current.transferId == receipt.transferId) {
                    update(listOf(current), HubSyncState.ACCEPTED, receipt.transferId, null)
                }
            }
        }
        receipt.rejected.forEach { (sourceId, reason) ->
            dao.get(sourceId)?.takeIf { it.transferId == receipt.transferId }
                ?.let { update(listOf(it), HubSyncState.FAILED, receipt.transferId, sanitize(reason)) }
        }
    }

    suspend fun failed(records: List<HubSyncRecordEntity>, error: String) = update(records, HubSyncState.FAILED, null, sanitize(error))

    suspend fun transientFailure(records: List<HubSyncRecordEntity>, error: String) {
        val now = clock.millis()
        val sanitized = sanitize(error)
        records.forEach { record ->
            val attemptCount = record.attemptCount + 1
            dao.replaceIfCurrent(
                record,
                record.copy(
                    state = HubSyncState.PENDING.name,
                    transferId = null,
                    attemptCount = attemptCount,
                    updatedAtEpochMillis = now,
                    lastAttemptAtEpochMillis = now,
                    sanitizedError = sanitized,
                ),
            )
        }
    }

    suspend fun fullResync() {
        dao.markAllPending()
    }

    suspend fun discardFailed() = dao.deleteFailed()

    private suspend fun update(records: List<HubSyncRecordEntity>, state: HubSyncState, transferId: String?, error: String?) {
        val now = clock.millis()
        records.forEach { record ->
            dao.replaceIfCurrent(
                record,
                record.copy(
                    state = state.name,
                    transferId = transferId ?: record.transferId,
                    attemptCount = record.attemptCount + if (state == HubSyncState.TRANSFERRED || state == HubSyncState.FAILED) 1 else 0,
                    updatedAtEpochMillis = now,
                    lastAttemptAtEpochMillis = now,
                    sanitizedError = error,
                ),
            )
        }
    }

    private fun sanitize(value: String): String = value.replace(Regex("[\\r\\n]+"), " ").take(240)

    private companion object {
        const val STALE_TRANSFER_MILLIS = 24L * 60L * 60L * 1_000L
    }
}
