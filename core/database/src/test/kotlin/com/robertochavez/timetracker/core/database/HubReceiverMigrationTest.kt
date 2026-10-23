package com.robertochavez.timetracker.core.database

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.robertochavez.timetracker.core.database.entity.HubSyncRecordEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HubReceiverMigrationTest {
    @Test fun `additive migration preserves queued payload and source timestamp independently of transfer bookkeeping`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(null).callback(
                object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("""CREATE TABLE hub_sync_records (
                            sourceId TEXT PRIMARY KEY NOT NULL, payloadType TEXT NOT NULL, deterministicJson TEXT NOT NULL,
                            contentHash TEXT NOT NULL, state TEXT NOT NULL, transferId TEXT, attemptCount INTEGER NOT NULL,
                            createdAtEpochMillis INTEGER NOT NULL, updatedAtEpochMillis INTEGER NOT NULL,
                            lastAttemptAtEpochMillis INTEGER, sanitizedError TEXT)""")
                        db.execSQL("INSERT INTO hub_sync_records VALUES ('day','DAILY_SUMMARY','{}','hash','PENDING',NULL,2,100,999,999,NULL)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                },
            ).build(),
        )
        try {
            val db = helper.writableDatabase
            TimeTrackerMigrations.MIGRATION_13_14.migrate(db)
            db.query("SELECT deterministicJson, revision, sourceTimestampEpochMillis, deleted, updatedAtEpochMillis FROM hub_sync_records").use {
                it.moveToFirst()
                assertEquals("{}", it.getString(0))
                assertEquals(1L, it.getLong(1))
                assertEquals(100L, it.getLong(2))
                assertEquals(0, it.getInt(3))
                assertEquals(999L, it.getLong(4))
            }
        } finally {
            helper.close()
        }
    }

    @Test fun `Room snapshot CAS rejects stale responses and preserves monotonic revision after discarded failures`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, TimeTrackerDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = database.hubSyncRecordDao()
            val old = HubSyncRecordEntity("day", "DAILY_SUMMARY", "{}", "old", "PENDING", null, 0, 100, 100, null, null)
            dao.enqueueRevision(old)
            val sent = dao.get("day")!!
            dao.enqueueRevision(old.copy(contentHash = "new", deterministicJson = "{\"minutes\":1}"))
            assertFalse(dao.replaceIfCurrent(sent, sent.copy(state = "ACCEPTED")))
            assertEquals("{\"minutes\":1}", dao.get("day")!!.deterministicJson)
            assertEquals(2L, dao.get("day")!!.revision)
            dao.upsert(dao.get("day")!!.copy(state = "FAILED"))
            dao.deleteFailed()
            dao.enqueueRevision(old.copy(contentHash = "restored"))
            assertEquals(3L, dao.get("day")!!.revision)
        } finally {
            database.close()
        }
    }
}
