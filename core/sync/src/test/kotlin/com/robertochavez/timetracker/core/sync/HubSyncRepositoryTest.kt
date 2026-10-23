package com.robertochavez.timetracker.core.sync

import com.robertochavez.timetracker.core.database.dao.HubSyncRecordDao
import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class HubSyncRepositoryTest {
    private val clock = Clock.fixed(Instant.parse("2026-08-23T12:00:00Z"), ZoneOffset.UTC)

    @Test fun `unchanged failed payload remains failed until explicit action`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        repository.enqueue("day:v1:2026-08-23", HubPayloadType.DAILY_SUMMARY, "{\"value\":1}")
        dao.upsert(dao.get("day:v1:2026-08-23")!!.copy(state = HubSyncState.FAILED.name))

        repository.enqueue("day:v1:2026-08-23", HubPayloadType.DAILY_SUMMARY, "{\"value\":1}")

        assertEquals(HubSyncState.FAILED.name, dao.get("day:v1:2026-08-23")!!.state)
        assertEquals(emptyList<HubSyncRecordEntity>(), repository.transferable())
    }

    @Test fun `corrected failed payload becomes pending`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        repository.enqueue("day:v1:2026-08-23", HubPayloadType.DAILY_SUMMARY, "{\"value\":1}")
        dao.upsert(dao.get("day:v1:2026-08-23")!!.copy(state = HubSyncState.FAILED.name))

        repository.enqueue("day:v1:2026-08-23", HubPayloadType.DAILY_SUMMARY, "{\"value\":2}")

        assertEquals(HubSyncState.PENDING.name, dao.get("day:v1:2026-08-23")!!.state)
    }

    @Test fun `stale transfers requeue and failed records can be discarded`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        repository.enqueue("day:v1:2026-08-22", HubPayloadType.DAILY_SUMMARY, "{}")
        val record = dao.get("day:v1:2026-08-22")!!
        dao.upsert(record.copy(state = HubSyncState.TRANSFERRED.name, updatedAtEpochMillis = clock.millis() - 25L * 60L * 60L * 1_000L))
        repository.enqueue("project-day:v1:site:2026-08-22", HubPayloadType.PROJECT_DAY, "{}")
        dao.upsert(dao.get("project-day:v1:site:2026-08-22")!!.copy(state = HubSyncState.FAILED.name))

        repository.requeueStaleTransfers()
        repository.discardFailed()

        assertEquals(HubSyncState.PENDING.name, dao.get("day:v1:2026-08-22")!!.state)
        assertEquals(HubSyncState.DISCARDED.name, dao.get("project-day:v1:site:2026-08-22")!!.state)
    }

    @Test fun `transient failures remain transferable across periodic retries`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        val sourceId = "day:v1:2026-08-23"
        repository.enqueue(sourceId, HubPayloadType.DAILY_SUMMARY, "{}")

        repeat(5) {
            repository.transientFailure(listOf(dao.get(sourceId)!!), "temporary provider error")
            assertEquals(HubSyncState.PENDING.name, dao.get(sourceId)!!.state)
            assertEquals(1, repository.transferable().size)
        }
        repository.transientFailure(listOf(dao.get(sourceId)!!), "temporary provider error")

        assertEquals(HubSyncState.PENDING.name, dao.get(sourceId)!!.state)
        assertEquals(1, repository.transferable().size)
    }

    @Test fun `old transferred response receipt and failure cannot overwrite a corrected revision`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        val id = "day:v1:2026-08-23"
        repository.enqueue(id, HubPayloadType.DAILY_SUMMARY, "{\"minutes\":1}")
        val transmitted = dao.get(id)!!
        repository.transferred(listOf(transmitted), "old-transfer")
        repository.enqueue(id, HubPayloadType.DAILY_SUMMARY, "{\"minutes\":2}")
        val corrected = dao.get(id)!!
        repository.transferred(listOf(transmitted), "old-transfer")
        repository.failed(listOf(transmitted), "late failure")
        repository.transientFailure(listOf(transmitted), "late timeout")
        repository.applyReceipt(HubReceipt("old-transfer", setOf(id), emptyMap(), clock.instant(),
            setOf(HubRevisionReceipt(id, transmitted.revision, transmitted.contentHash))))
        assertEquals(corrected, dao.get(id))
        assertEquals(2L, corrected.revision)
        assertEquals(HubSyncState.PENDING.name, corrected.state)
    }

    @Test fun `source timestamps and revision stay fixed during transfer bookkeeping`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        repository.enqueue("day", HubPayloadType.DAILY_SUMMARY, "{}")
        val original = dao.get("day")!!
        repository.transferred(listOf(original), "transfer")
        repository.applyReceipt(HubReceipt("transfer", setOf("day"), emptyMap(), clock.instant(),
            setOf(HubRevisionReceipt("day", original.revision, original.contentHash))))
        assertEquals(original.revision, dao.get("day")!!.revision)
        assertEquals(original.sourceTimestampEpochMillis, dao.get("day")!!.sourceTimestampEpochMillis)
        assertEquals(HubSyncState.ACCEPTED.name, dao.get("day")!!.state)
    }

    @Test fun `deleted project days become monotonic tombstones and restoration advances again`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        repository.enqueue("project-day:v1:site:2026-08-22", HubPayloadType.PROJECT_DAY, "{\"onsiteMinutes\":90}")
        repository.tombstoneMissingSources(emptySet())
        val deleted = dao.get("project-day:v1:site:2026-08-22")!!
        assertTrue(deleted.deleted)
        assertEquals(2L, deleted.revision)
        repository.tombstoneMissingSources(emptySet())
        assertEquals(deleted, dao.get(deleted.sourceId))
        repository.enqueue(deleted.sourceId, HubPayloadType.PROJECT_DAY, deleted.deterministicJson)
        assertEquals(3L, dao.get(deleted.sourceId)!!.revision)
        assertEquals(false, dao.get(deleted.sourceId)!!.deleted)
    }
}

internal class FakeHubSyncRecordDao : HubSyncRecordDao {
    private val records = linkedMapOf<String, HubSyncRecordEntity>()
    private val flow = MutableStateFlow<List<HubSyncRecordEntity>>(emptyList())

    override fun observeAll(): Flow<List<HubSyncRecordEntity>> = flow
    override suspend fun getTransferable() = records.values.filter { it.state == HubSyncState.PENDING.name }
    override suspend fun requeueStaleTransfers(cutoffEpochMillis: Long) {
        records.replaceAll { _, value ->
            if (value.state == HubSyncState.TRANSFERRED.name && value.updatedAtEpochMillis < cutoffEpochMillis) {
                value.copy(state = HubSyncState.PENDING.name, transferId = null)
            } else {
                value
            }
        }
        publish()
    }
    override suspend fun get(sourceId: String) = records[sourceId]
    override suspend fun getAll() = records.values.toList()
    override suspend fun upsert(record: HubSyncRecordEntity) {
        records[record.sourceId] = record
        publish()
    }
    override suspend fun deleteAll() {
        records.clear()
        publish()
    }
    override suspend fun markAllPending() {
        records.replaceAll { _, value -> value.copy(state = HubSyncState.PENDING.name, transferId = null, sanitizedError = null) }
        publish()
    }
    override suspend fun deleteFailed() {
        records.replaceAll { _, value -> if (value.state == HubSyncState.FAILED.name) value.copy(state = HubSyncState.DISCARDED.name) else value }
        publish()
    }
    private fun publish() {
        flow.value = records.values.toList()
    }
}
