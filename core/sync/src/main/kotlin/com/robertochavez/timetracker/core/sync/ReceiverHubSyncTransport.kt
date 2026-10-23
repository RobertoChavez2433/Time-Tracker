package com.robertochavez.timetracker.core.sync

import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReceiverHubSyncTransport @Inject constructor(
    private val settingsStore: HubSyncSettingsStore,
    private val tokenStore: NotionTokenStore,
) : HubSyncTransport {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(30, TimeUnit.SECONDS).build()

    override suspend fun transfer(records: List<HubSyncRecordEntity>): HubTransferResult = withContext(Dispatchers.IO) {
        require(records.size <= ReceiverProtocol.MAX_RECORDS) { "Receiver batch is too large" }
        val endpoint = settingsStore.current().receiverEndpoint
        require(endpoint.startsWith("https://")) { "Configure an HTTPS receiver endpoint first" }
        val token = tokenStore.readReceiver(endpoint) ?: error("Enter the receiver credential first")
        val batch = ReceiverProtocol.batch(records)
        val body = ReceiverJson.canonical(batch)
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Receiver batch exceeds the request limit" }
        val request = Request.Builder().url(endpoint.trimEnd('/') + "/v1/tracker/batches")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            if (response.code in setOf(408, 429) || response.code >= 500) throw IOException("Receiver temporarily unavailable")
            require(response.isSuccessful) { "Receiver rejected the batch (HTTP ${response.code})" }
            ReceiverProtocol.receipt(JSONObject(response.body?.string() ?: throw IOException("Missing receiver receipt")), batch, records)
        }
    }

    private companion object {
        const val MAX_BYTES = 2 * 1024 * 1024
    }
}

internal object ReceiverProtocol {
    const val MAX_RECORDS = 100
    fun sourceId(original: String): String = "tracker_" + ReceiverJson.sha256(original)

    fun batch(records: List<HubSyncRecordEntity>): JSONObject {
        val envelopes = JSONArray()
        records.sortedBy { it.sourceId }.forEach { record ->
            val payload = JSONObject(record.deterministicJson)
            require(ReceiverJson.sha256(ReceiverJson.canonical(payload)) == record.contentHash) { "Queued content hash does not match" }
            envelopes.put(
                JSONObject().put("id", sourceId(record.sourceId)).put("revision", record.revision)
                    .put("sha256", record.contentHash)
                    .put("source_timestamp", Instant.ofEpochMilli(record.sourceTimestampEpochMillis).toString())
                    .put("timezone", "America/Detroit")
                    .put("status", payload.optString("status", "final"))
                    .put("deleted", record.deleted).put("payload", payload),
            )
        }
        val id = "batch_" + ReceiverJson.sha256(ReceiverJson.canonical(envelopes))
        return JSONObject().put("id", id).put("records", envelopes)
    }

    fun receipt(json: JSONObject, batch: JSONObject, records: List<HubSyncRecordEntity>): HubTransferResult {
        require(json.getString("id") == batch.getString("id") && json.getString("state") == "received") {
            "Receiver did not acknowledge durable receipt"
        }
        val byId = records.associateBy { sourceId(it.sourceId) }
        val receipts = json.getJSONArray("records")
        require(receipts.length() == records.size) { "Receiver receipt omitted records" }
        val accepted = mutableSetOf<HubRevisionReceipt>()
        val seen = mutableSetOf<String>()
        for (index in 0 until receipts.length()) {
            val item = receipts.getJSONObject(index)
            val id = item.getString("id")
            require(seen.add(id)) { "Receiver receipt duplicated a record" }
            val record = byId[id] ?: error("Receiver acknowledged an unknown record")
            require(item.getLong("revision") == record.revision && item.getString("sha256") == record.contentHash) {
                "Receiver acknowledged a different revision"
            }
            // `current` is a historical receipt property. Durable receipt still
            // acknowledges this exact older revision, not the current source.
            accepted += HubRevisionReceipt(record.sourceId, record.revision, record.contentHash)
        }
        return HubTransferResult(batch.getString("id"), accepted.map { it.sourceId }.toSet(), acceptedRevisions = accepted)
    }
}
