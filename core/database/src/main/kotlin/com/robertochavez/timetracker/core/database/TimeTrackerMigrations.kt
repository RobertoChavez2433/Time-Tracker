package com.robertochavez.timetracker.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object TimeTrackerMigrations {
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `work_locations` (
                    `id` TEXT NOT NULL,
                    `latitude` REAL NOT NULL,
                    `longitude` REAL NOT NULL,
                    `radiusMeters` REAL NOT NULL,
                    `updatedAtEpochMillis` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
        }
    }

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `work_presence` (
                    `id` TEXT NOT NULL,
                    `atWork` INTEGER NOT NULL,
                    `updatedAtEpochMillis` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
        }
    }

    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `work_locations` ADD COLUMN `label` TEXT NOT NULL DEFAULT 'Work site'")
        }
    }

    val MIGRATION_4_5: Migration = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `work_site_sessions` (
                    `id` TEXT NOT NULL,
                    `workLocationId` TEXT NOT NULL,
                    `startEpochMillis` INTEGER NOT NULL,
                    `endEpochMillis` INTEGER,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_work_site_sessions_workLocationId` ON `work_site_sessions` (`workLocationId`)")
        }
    }

    val MIGRATION_5_6: Migration = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `work_site_sessions` ADD COLUMN " +
                    "`workLocationLabelSnapshot` TEXT NOT NULL DEFAULT 'Work site'",
            )
        }
    }

    val MIGRATION_6_7: Migration = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Kept as an explicit no-op so existing 6 -> 7 upgrade paths remain valid.
        }
    }

    val MIGRATION_7_8: Migration = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM `work_site_sessions` WHERE `id` LIKE 'legacy-site-span-%'")
        }
    }

    val MIGRATION_8_9: Migration = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DELETE FROM `work_site_sessions` WHERE `id` LIKE 'legacy-site-%'")
        }
    }

    val MIGRATION_9_10: Migration = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS `drive_movement_observations`")
            db.execSQL("UPDATE `activity_intervals` SET `bucket` = 'NEEDS_REVIEW' WHERE `bucket` = 'UNCLASSIFIED'")
        }
    }

    val MIGRATION_10_11: Migration = object : Migration(10, 11) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `work_locations` ADD COLUMN `address` TEXT")
        }
    }

    val MIGRATION_11_12: Migration = object : Migration(11, 12) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `pay_period_settings` ADD COLUMN `cadence` TEXT NOT NULL DEFAULT 'BIWEEKLY'",
            )
            db.execSQL(
                "UPDATE `work_locations` SET `radiusMeters` = 1609.344 WHERE `radiusMeters` < 1609.344",
            )
        }
    }

    val MIGRATION_12_13: Migration = object : Migration(12, 13) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `work_locations` ADD COLUMN `projectNumber` TEXT")
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_work_locations_projectNumber` " +
                    "ON `work_locations` (`projectNumber`)",
            )
            db.execSQL("ALTER TABLE `work_site_sessions` ADD COLUMN `projectNumberSnapshot` TEXT")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `hub_sync_records` (
                    `sourceId` TEXT NOT NULL,
                    `payloadType` TEXT NOT NULL,
                    `deterministicJson` TEXT NOT NULL,
                    `contentHash` TEXT NOT NULL,
                    `state` TEXT NOT NULL,
                    `transferId` TEXT,
                    `attemptCount` INTEGER NOT NULL,
                    `createdAtEpochMillis` INTEGER NOT NULL,
                    `updatedAtEpochMillis` INTEGER NOT NULL,
                    `lastAttemptAtEpochMillis` INTEGER,
                    `sanitizedError` TEXT,
                    PRIMARY KEY(`sourceId`)
                )
                """.trimIndent(),
            )
        }
    }

    val MIGRATION_13_14: Migration = object : Migration(13, 14) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `hub_sync_records` ADD COLUMN `revision` INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE `hub_sync_records` ADD COLUMN `sourceTimestampEpochMillis` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE `hub_sync_records` ADD COLUMN `deleted` INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE `hub_sync_records` SET `sourceTimestampEpochMillis` = `createdAtEpochMillis`")
        }
    }

    val ALL: Array<Migration> =
        arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_12_13,
            MIGRATION_13_14,
        )
}
