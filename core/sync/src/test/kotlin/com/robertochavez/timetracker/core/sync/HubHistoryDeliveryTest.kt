package com.robertochavez.timetracker.core.sync

import com.robertochavez.timetracker.core.common.model.AwaySession
import com.robertochavez.timetracker.core.common.model.WorkSiteSession
import com.robertochavez.timetracker.core.testing.FakePayPeriodSettingsRepository
import com.robertochavez.timetracker.core.testing.FakeTrackingRepository
import com.robertochavez.timetracker.core.testing.FakeWorkScheduleRepository
import com.robertochavez.timetracker.core.testing.FakeWorkSiteSessionRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class HubHistoryDeliveryTest {
    @Test fun `all historical source days are delivered without empty-day filler and removals become tombstones`() = runBlocking {
        val clock = Clock.fixed(Instant.parse("2026-10-23T12:00:00Z"), ZoneOffset.UTC)
        val oldStart = Instant.parse("2020-01-02T12:00:00Z")
        val oldEnd = Instant.parse("2020-01-02T14:00:00Z")
        val tracking = FakeTrackingRepository(listOf(AwaySession("old", oldStart, oldEnd, drivenMiles = 12.5)))
        val sites = FakeWorkSiteSessionRepository(listOf(WorkSiteSession("visit", "site-1", oldStart, oldEnd, "Actual site")))
        val dao = FakeHubSyncRecordDao()
        val repository = HubSyncRepository(dao, clock)
        val enqueuer = HubSummaryEnqueuer(tracking, sites, FakeWorkScheduleRepository(), FakePayPeriodSettingsRepository(),
            repository, HubPayloadBuilder(), clock)

        enqueuer.enqueueEligible()

        val day = dao.get("day:v1:2020-01-02")!!
        assertEquals("12.5", JSONObject(day.deterministicJson).getString("drivenMiles"))
        assertEquals(setOf("day:v1:2020-01-02", "project-day:v1:site-1:2020-01-02"), dao.getAll().map { it.sourceId }.toSet())
        assertEquals("", JSONObject(dao.get("project-day:v1:site-1:2020-01-02")!!.deterministicJson).getString("projectNumber"))
        sites.sessions.value = emptyList()
        enqueuer.enqueueEligible()
        assertTrue(dao.get("project-day:v1:site-1:2020-01-02")!!.deleted)
        assertEquals(2L, dao.get("project-day:v1:site-1:2020-01-02")!!.revision)
        assertFalse(dao.get(day.sourceId)!!.deleted)
        tracking.sessions.value = emptyList()
        enqueuer.enqueueEligible()
        assertTrue(dao.get(day.sourceId)!!.deleted)
    }
}
