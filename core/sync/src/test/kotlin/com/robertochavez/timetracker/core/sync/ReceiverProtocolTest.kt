package com.robertochavez.timetracker.core.sync

import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ReceiverProtocolTest {
    @Test fun `canonical JSON matches receiver Unicode sorting escaping and decimal-string contract`() {
        val payload = JSONObject().put("z", "Café 🚧 </script>\n").put("a", 17).put("miles", "12.5")
        assertEquals("{\"a\":17,\"miles\":\"12.5\",\"z\":\"Café 🚧 </script>\\n\"}", ReceiverJson.canonical(payload))
        val nested = JSONObject().put("z", JSONArray().put(JSONObject().put("b", 2).put("a", true))).put("a", JSONObject.NULL)
        assertEquals("{\"a\":null,\"z\":[{\"a\":true,\"b\":2}]}", ReceiverJson.canonical(nested))
    }

    @Test fun `batch identities survive retries and preserve original colon source IDs`() {
        val record = record()
        val batch = ReceiverProtocol.batch(listOf(record))
        assertEquals(ReceiverJson.canonical(batch), ReceiverJson.canonical(ReceiverProtocol.batch(listOf(record.copy(attemptCount = 99)))))
        val envelope = batch.getJSONArray("records").getJSONObject(0)
        assertTrue(envelope.getString("id").matches(Regex("[A-Za-z0-9_-]{1,128}")))
        assertEquals(record.sourceId, envelope.getJSONObject("payload").getString("sourceId"))
        assertEquals("2026-10-23T12:00:00Z", envelope.getString("source_timestamp"))
        assertFalse(envelope.getBoolean("deleted"))
        assertEquals(7L, envelope.getLong("revision"))
    }

    @Test fun `receipt must acknowledge exact revision and hash even when source ID matches`() {
        val record = record()
        val batch = ReceiverProtocol.batch(listOf(record))
        val receipt = JSONObject().put("id", batch.getString("id")).put("state", "received")
            .put("records", JSONArray().put(JSONObject().put("id", ReceiverProtocol.sourceId(record.sourceId))
                .put("revision", record.revision).put("sha256", record.contentHash).put("current", false)))
        assertEquals(setOf(HubRevisionReceipt(record.sourceId, 7, record.contentHash)),
            ReceiverProtocol.receipt(receipt, batch, listOf(record)).acceptedRevisions)
        receipt.getJSONArray("records").getJSONObject(0).put("revision", 6)
        assertThrows(IllegalArgumentException::class.java) { ReceiverProtocol.receipt(receipt, batch, listOf(record)) }
        receipt.getJSONArray("records").getJSONObject(0).put("revision", 7).put("sha256", "incorrect")
        assertThrows(IllegalArgumentException::class.java) { ReceiverProtocol.receipt(receipt, batch, listOf(record)) }
    }

    @Test fun `missing or non-durable receipt cannot acknowledge any source`() {
        val record = record()
        val batch = ReceiverProtocol.batch(listOf(record))
        assertThrows(IllegalArgumentException::class.java) {
            ReceiverProtocol.receipt(JSONObject().put("id", batch.getString("id")).put("state", "pending"), batch, listOf(record))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ReceiverProtocol.receipt(JSONObject().put("id", batch.getString("id")).put("state", "received").put("records", JSONArray()),
                batch, listOf(record))
        }
    }

    private fun record(): HubSyncRecordEntity {
        val source = "day:v1:2026-10-23"
        val json = ReceiverJson.canonical(JSONObject().put("sourceId", source).put("date", "2026-10-23").put("status", "provisional"))
        return HubSyncRecordEntity(source, "DAILY_SUMMARY", json, ReceiverJson.sha256(json), "PENDING", null, 0,
            1792756800000, 1792756800000, null, null, revision = 7, sourceTimestampEpochMillis = 1792756800000)
    }
}
