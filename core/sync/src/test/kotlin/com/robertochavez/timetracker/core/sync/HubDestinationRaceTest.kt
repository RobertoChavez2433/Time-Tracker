package com.robertochavez.timetracker.core.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class HubDestinationRaceTest {
    private val clock = Clock.fixed(Instant.parse("2026-10-23T12:00:00Z"), ZoneOffset.UTC)

    @Test fun `saving a new destination waits for old response then requeues exact source for new delivery`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        val session = HubDeliverySession(repository)
        repository.enqueue("day", HubPayloadType.DAILY_SUMMARY, "{}")
        val sent = dao.get("day")!!
        val response = CompletableDeferred<Unit>()
        var destination = "old"
        val events = mutableListOf<String>()
        val transfer = launch(start = CoroutineStart.UNDISPATCHED) {
            session.run {
                repository.transferred(listOf(sent), "old-transfer")
                response.await()
                repository.applyReceipt(HubReceipt("old-transfer", setOf("day"), emptyMap(), clock.instant(),
                    setOf(HubRevisionReceipt("day", sent.revision, sent.contentHash))))
                events += "old-response-applied"
            }
        }
        val save = launch(start = CoroutineStart.UNDISPATCHED) {
            session.reconfigure {
                destination = "new"
                events += "new-destination-saved"
            }
        }
        assertFalse(save.isCompleted)
        assertEquals("old", destination)
        response.complete(Unit)
        transfer.join()
        save.join()
        assertEquals(listOf("old-response-applied", "new-destination-saved"), events)
        val pending = repository.transferable().single()
        assertEquals(sent.revision, pending.revision)
        assertEquals(sent.contentHash, pending.contentHash)
        assertNull(pending.transferId)
        assertEquals("new", destination)
        // A delayed legacy receipt cannot undo the requeue either.
        repository.applyReceipt(HubReceipt("old-transfer", setOf("day"), emptyMap(), clock.instant()))
        assertEquals(HubSyncState.PENDING.name, dao.get("day")!!.state)
    }

    @Test fun `failed configuration save still leaves a durable retry instead of accepted old destination state`() = runBlocking {
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        val session = HubDeliverySession(repository)
        repository.enqueue("day", HubPayloadType.DAILY_SUMMARY, "{}")
        dao.upsert(dao.get("day")!!.copy(state = HubSyncState.ACCEPTED.name, transferId = "old"))
        val failure = runCatching { session.reconfigure { error("storage unavailable") } }
        assertTrue(failure.isFailure)
        assertEquals(HubSyncState.PENDING.name, dao.get("day")!!.state)
        assertNull(dao.get("day")!!.transferId)
    }
}
