package com.molido.agroai.data

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Upgrading a v1.0.x (schema v7) database to 1.2.0 (schema v9) must keep greenhouses writable. */
@RunWith(AndroidJUnit4::class)
class GreenhouseUpgradeFromV7Test {
    @Test
    fun greenhouseCanBeInsertedAfterUpgradeFromSchema7() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "agro-upgrade-v7-${UUID.randomUUID()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `crop_observations` (`id` TEXT NOT NULL, `cropCode` TEXT NOT NULL, `greenhouseId` TEXT, `observedAtEpochMillis` INTEGER NOT NULL, `growthStage` TEXT NOT NULL, `temperatureCelsius` REAL, `humidityPercent` REAL, `soilPh` REAL, `soilEc` REAL, `irrigationLiters` REAL, `notes` TEXT NOT NULL, `photoUri` TEXT, `source` TEXT NOT NULL, `syncState` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `greenhouses` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `areaSquareMeters` REAL NOT NULL, `location` TEXT NOT NULL, `cultivationMethod` TEXT NOT NULL, `createdAtEpochMillis` INTEGER NOT NULL, `isActive` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_greenhouses_name` ON `greenhouses` (`name`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `crop_cycles` (`id` TEXT NOT NULL, `greenhouseId` TEXT NOT NULL, `cropCode` TEXT NOT NULL, `startDateEpochMillis` INTEGER NOT NULL, `expectedHarvestDateEpochMillis` INTEGER, `plantedAreaSquareMeters` REAL NOT NULL, `plantCount` INTEGER, `status` TEXT NOT NULL, `notes` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_crop_cycles_greenhouseId` ON `crop_cycles` (`greenhouseId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_crop_cycles_cropCode` ON `crop_cycles` (`cropCode`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `farm_activities` (`id` TEXT NOT NULL, `greenhouseId` TEXT, `cropCycleId` TEXT, `cropCode` TEXT, `type` TEXT NOT NULL, `title` TEXT NOT NULL, `quantity` REAL, `unit` TEXT, `cost` REAL, `occurredAtEpochMillis` INTEGER NOT NULL, `notes` TEXT NOT NULL, `syncState` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_farm_activities_greenhouseId` ON `farm_activities` (`greenhouseId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_farm_activities_cropCycleId` ON `farm_activities` (`cropCycleId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_farm_activities_type` ON `farm_activities` (`type`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_farm_activities_occurredAtEpochMillis` ON `farm_activities` (`occurredAtEpochMillis`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `inventory_items` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `category` TEXT NOT NULL, `quantity` REAL NOT NULL, `unit` TEXT NOT NULL, `minimumQuantity` REAL NOT NULL, `updatedAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_inventory_items_name` ON `inventory_items` (`name`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `financial_entries` (`id` TEXT NOT NULL, `greenhouseId` TEXT, `type` TEXT NOT NULL, `category` TEXT NOT NULL, `amount` REAL NOT NULL, `currency` TEXT NOT NULL, `occurredAtEpochMillis` INTEGER NOT NULL, `description` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_entries_occurredAtEpochMillis` ON `financial_entries` (`occurredAtEpochMillis`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_financial_entries_greenhouseId` ON `financial_entries` (`greenhouseId`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `sync_operations` (`id` TEXT NOT NULL, `idempotencyKey` TEXT NOT NULL, `entityType` TEXT NOT NULL, `entityId` TEXT NOT NULL, `operation` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `state` TEXT NOT NULL, `attemptCount` INTEGER NOT NULL, `createdAtEpochMillis` INTEGER NOT NULL, `nextAttemptAtEpochMillis` INTEGER NOT NULL, `lastError` TEXT, `baseVersion` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_operations_idempotencyKey` ON `sync_operations` (`idempotencyKey`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_operations_state_nextAttemptAtEpochMillis` ON `sync_operations` (`state`, `nextAttemptAtEpochMillis`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `app_metadata` (`key` TEXT NOT NULL, `value` TEXT NOT NULL, PRIMARY KEY(`key`))")
            db.execSQL("CREATE TABLE IF NOT EXISTS `sync_inbox` (`id` TEXT NOT NULL, `entityType` TEXT NOT NULL, `entityId` TEXT NOT NULL, `encryptedPayload` TEXT NOT NULL, `serverVersion` INTEGER NOT NULL, `updatedAtEpochMillis` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `state` TEXT NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_inbox_entityType_entityId_serverVersion` ON `sync_inbox` (`entityType`, `entityId`, `serverVersion`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS `business_records` (`id` TEXT NOT NULL, `recordType` TEXT NOT NULL, `title` TEXT NOT NULL, `status` TEXT NOT NULL, `payloadJson` TEXT NOT NULL, `createdAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_business_records_recordType_createdAtEpochMillis` ON `business_records` (`recordType`, `createdAtEpochMillis`)")
            db.execSQL("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
                        db.execSQL("INSERT INTO greenhouses VALUES ('gh-old','گلخانه قدیم',1500.0,'هیدوچ','SOIL',100,1)")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        helper.writableDatabase
        helper.close()

        val room = Room.databaseBuilder(context, AgroDatabase::class.java, name)
            .addMigrations(AgroDatabase.MIGRATION_7_8, AgroDatabase.MIGRATION_8_9)
            .build()
        try {
            runBlocking {
                room.greenhouseDao().insert(
                    GreenhouseEntity(id = "gh-new", name = "گلخانه جدید", areaSquareMeters = 1200.0, location = "هیدوچ", cultivationMethod = "هیدروپونیک", primaryCrop = "گوجه‌فرنگی")
                )
                val old = room.greenhouseDao().find("gh-old")!!
                assertEquals("SOIL", old.cultivationMethod)
                assertEquals("", old.primaryCrop)
                val new = room.greenhouseDao().find("gh-new")!!
                assertEquals("گوجه‌فرنگی", new.primaryCrop)
                assertEquals(1200.0, new.areaSquareMeters, 0.0)
            }
        } finally {
            room.close()
            context.deleteDatabase(name)
        }
    }
}
