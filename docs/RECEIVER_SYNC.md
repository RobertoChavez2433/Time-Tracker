# Receiver delivery

Work Hub connection setup accepts an HTTPS base address and a receiver credential.
The credential is encrypted with Android Keystore AES-GCM and bound to that
address. The direct Notion selection is replaced by receiver delivery; existing
local tracking records and old connection metadata are retained.

Connected WorkManager jobs request delivery and receipt maintenance every thirty
minutes. Android may delay jobs. Sync now uses the same Room outbox. Network
failures remain pending for later jobs; permanent server rejections retain the
record as failed. Saving corrected connection settings requeues all records.

Every actual day with an away/worksite source record is summarized using the
existing calculators, including all historical records. Empty gaps do not create
days. Removed daily/project-day sources produce explicit tombstones. Unmatched
worksites retain their onsite totals with an empty project number. Mileage stays
at daily level and is never divided among projects.

`POST /v1/tracker/batches` carries a deterministic batch ID and records containing
an envelope ID, monotonic revision, payload SHA256, source timestamp, timezone,
provisional/final status, deletion flag, and original summary payload. The envelope
ID is `tracker_` plus the SHA256 of the original `sourceId`; original colon-bearing
IDs remain inside the payload. Payload hashes use sorted-key, compact UTF-8 JSON
with Unicode unescaped; decimal miles remain strings and minute/count values
are integer JSON numbers. Batch IDs and source timestamps do not change during
transfer bookkeeping or retries.

A receipt must acknowledge the exact transmitted batch, source, revision, and
hash. Room transactions compare the current complete snapshot before applying
responses. An old success, receipt, timeout, or failure cannot overwrite a newer
revision. Discarding failed queue entries retains revision counters; restoring
the source or explicitly resyncing remains possible. Received means durable
receiver storage, while downstream Notion filing may still be pending.

Receiver reconfiguration, delivery/receipt handling, and full resync share one
serialized session. A destination change waits for an in-flight response, then
durably marks every record pending and clears old transfer IDs before replacing
credentials or the address. This order preserves delivery if the process dies
during setup and prevents an old destination's response from acknowledging the
new destination's queue.

Room version 14 adds revision, source timestamp, and deletion fields without
deleting tracking data. Existing queue source timestamps initialize from their
first queued time, not their mutable last-transfer time.

Unit tests cover receipt mismatch, Unicode JSON, old-response races, source
removals/restoration, historical days without filler, and the additive migration.
Run source/build checks on server-main. Device installation remains conditional
on verified installed-source provenance and a matching signing identity; this
change does not authorize replacement or data clearing.
