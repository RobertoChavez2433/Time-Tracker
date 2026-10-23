package com.robertochavez.timetracker.core.sync

import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HubSyncCoordinator @Inject constructor(
    private val repository: HubSyncRepository,
    private val settingsStore: HubSyncSettingsStore,
    private val documentTreeTransport: DocumentTreeHubSyncTransport,
    private val summaryEnqueuer: HubSummaryEnqueuer,
    private val receiverTransport: ReceiverHubSyncTransport,
    private val deliverySession: HubDeliverySession,
) {
    fun observeStatus(): Flow<HubSyncStatus> = repository.observeStatus()

    suspend fun syncNow(): HubTransferResult? = deliverySession.run { syncLocked() }

    private suspend fun syncLocked(): HubTransferResult? {
        val transport = selectedTransport()
        summaryEnqueuer.enqueueEligible()
        repository.requeueStaleTransfers()
        val records = repository.transferable()
        if (records.isEmpty()) return null
        var lastResult: HubTransferResult? = null
        records.chunked(ReceiverProtocol.MAX_RECORDS).forEach { batch ->
            lastResult = transferBatch(transport, batch)
        }
        return lastResult
    }

    private suspend fun transferBatch(
        transport: HubSyncTransport,
        records: List<HubSyncRecordEntity>,
    ): HubTransferResult = runCatching { transport.transfer(records) }
            .onSuccess { result ->
                repository.transferred(records, result.transferId)
                if (result.acceptedSourceIds.isNotEmpty() || result.rejected.isNotEmpty()) {
                    repository.applyReceipt(
                        HubReceipt(
                            result.transferId, result.acceptedSourceIds, result.rejected, java.time.Instant.now(),
                            result.acceptedRevisions.ifEmpty {
                                records.filter { it.sourceId in result.acceptedSourceIds }
                                    .map { HubRevisionReceipt(it.sourceId, it.revision, it.contentHash) }.toSet()
                            },
                        ),
                    )
                }
            }
            .onFailure { error ->
                if (error is CancellationException) throw error
                if (error is IOException) {
                    repository.transientFailure(records, error.message ?: "Sync failed")
                } else {
                    repository.failed(records, error.message ?: "Sync failed")
                }
            }
            .getOrThrow()

    suspend fun ingestReceipts(): Int = deliverySession.run {
        val receipts = selectedTransport().readReceipts()
        receipts.forEach { repository.applyReceipt(it) }
        receipts.size
    }

    fun verifyDocumentProvider(): Boolean = documentTreeTransport.runBasicProviderCheck().also(settingsStore::recordBasicProviderCheck)

    fun recordFullProviderGate(passed: Boolean) = settingsStore.recordFullProviderGate(passed)

    suspend fun fullResync(): HubTransferResult? = deliverySession.run {
        repository.fullResync()
        syncLocked()
    }

    suspend fun reconfigureReceiver(saveConnection: () -> Unit) = deliverySession.reconfigure(saveConnection)

    suspend fun discardFailed() = repository.discardFailed()

    private fun selectedTransport(): HubSyncTransport {
        val settings = settingsStore.current()
        return when (settings.transportKind) {
            HubTransportKind.RECEIVER -> {
                require(settings.receiverEndpoint.isNotBlank()) { "Configure the receiver connection first." }
                receiverTransport
            }
            HubTransportKind.DOCUMENT_TREE -> {
                require(settings.providerGateState == HubProviderGateState.FULL_PASSED) {
                    "Complete the full work-phone OneDrive gate before enabling outbox sync."
                }
                documentTreeTransport
            }
            HubTransportKind.DIRECT_NOTION -> {
                error("Direct Notion delivery has been replaced. Configure the receiver connection.")
            }
        }
    }
}
