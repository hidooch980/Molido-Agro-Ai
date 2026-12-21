package com.molido.agroai.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CropObservationEntity::class,
        GreenhouseEntity::class,
        CropCycleEntity::class,
        FarmActivityEntity::class,
        InventoryItemEntity::class,
        FinancialEntryEntity::class,
        SyncOperationEntity::class,
        AppMetadataEntity::class,
        SyncInboxEntity::class,
        BusinessRecordEntity::class
    ],
    version = 9,
    exportSchema = true
)
abstract class AgroDatabase : RoomDatabase() {
    abstract fun cropObservationDao(): CropObservationDao
    abstract fun greenhouseDao(): GreenhouseDao
    abstract fun cropCycleDao(): CropCycleDao
    abstract fun farmActivityDao(): FarmActivityDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun financeDao(): FinanceDao
    abstract fun syncOperationDao(): SyncOperationDao
    abstract fun appMetadataDao(): AppMetadataDao
    abstract fun syncInboxDao(): SyncInboxDao
    abstract fun businessRecordDao(): BusinessRecordDao

    companion object {


        /**
         * Wave 1 (1.2.0): money columns become integer rials.
         * farm_activities.cost and financial_entries.amount were REAL (Double); recreate both
         * tables with INTEGER columns, rounding any fractional legacy value to the nearest rial.
         * Quantities/areas stay REAL in this wave (documented remainder).
         */
        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS farm_activities_new (id TEXT NOT NULL, greenhouseId TEXT, cropCycleId TEXT, cropCode TEXT, type TEXT NOT NULL, title TEXT NOT NULL, quantity REAL, unit TEXT, cost INTEGER, occurredAtEpochMillis INTEGER NOT NULL, notes TEXT NOT NULL, syncState TEXT NOT NULL, PRIMARY KEY(id))")
                db.execSQL("INSERT INTO farm_activities_new (id, greenhouseId, cropCycleId, cropCode, type, title, quantity, unit, cost, occurredAtEpochMillis, notes, syncState) SELECT id, greenhouseId, cropCycleId, cropCode, type, title, quantity, unit, CASE WHEN cost IS NULL THEN NULL ELSE CAST(ROUND(cost) AS INTEGER) END, occurredAtEpochMillis, notes, syncState FROM farm_activities")
                db.execSQL("DROP TABLE farm_activities")
                db.execSQL("ALTER TABLE farm_activities_new RENAME TO farm_activities")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_greenhouseId ON farm_activities(greenhouseId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_cropCycleId ON farm_activities(cropCycleId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_type ON farm_activities(type)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_occurredAtEpochMillis ON farm_activities(occurredAtEpochMillis)")
                db.execSQL("CREATE TABLE IF NOT EXISTS financial_entries_new (id TEXT NOT NULL, greenhouseId TEXT, type TEXT NOT NULL, category TEXT NOT NULL, amount INTEGER NOT NULL, currency TEXT NOT NULL, occurredAtEpochMillis INTEGER NOT NULL, description TEXT NOT NULL, PRIMARY KEY(id))")
                db.execSQL("INSERT INTO financial_entries_new (id, greenhouseId, type, category, amount, currency, occurredAtEpochMillis, description) SELECT id, greenhouseId, type, category, CAST(ROUND(amount) AS INTEGER), currency, occurredAtEpochMillis, description FROM financial_entries")
                db.execSQL("DROP TABLE financial_entries")
                db.execSQL("ALTER TABLE financial_entries_new RENAME TO financial_entries")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_financial_entries_occurredAtEpochMillis ON financial_entries(occurredAtEpochMillis)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_financial_entries_greenhouseId ON financial_entries(greenhouseId)")
            }
        }

        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE greenhouses ADD COLUMN primaryCrop TEXT NOT NULL DEFAULT ''")
            }
        }

        val MIGRATION_6_7: Migration = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS business_records (id TEXT NOT NULL, recordType TEXT NOT NULL, title TEXT NOT NULL, status TEXT NOT NULL, payloadJson TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_business_records_recordType_createdAtEpochMillis ON business_records(recordType, createdAtEpochMillis)")
            }
        }

        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_operations ADD COLUMN baseVersion INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS app_metadata (key TEXT NOT NULL, value TEXT NOT NULL, PRIMARY KEY(key))")
            }
        }

        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_inbox (id TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, encryptedPayload TEXT NOT NULL, serverVersion INTEGER NOT NULL, updatedAtEpochMillis INTEGER NOT NULL, deleted INTEGER NOT NULL, state TEXT NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_sync_inbox_entityType_entityId_serverVersion ON sync_inbox(entityType, entityId, serverVersion)")
            }
        }

        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS sync_operations (id TEXT NOT NULL, idempotencyKey TEXT NOT NULL, entityType TEXT NOT NULL, entityId TEXT NOT NULL, operation TEXT NOT NULL, payloadJson TEXT NOT NULL, state TEXT NOT NULL, attemptCount INTEGER NOT NULL, createdAtEpochMillis INTEGER NOT NULL, nextAttemptAtEpochMillis INTEGER NOT NULL, lastError TEXT, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_sync_operations_idempotencyKey ON sync_operations(idempotencyKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_sync_operations_state_nextAttemptAtEpochMillis ON sync_operations(state, nextAttemptAtEpochMillis)")
            }
        }

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS greenhouses (id TEXT NOT NULL, name TEXT NOT NULL, areaSquareMeters REAL NOT NULL, location TEXT NOT NULL, cultivationMethod TEXT NOT NULL, createdAtEpochMillis INTEGER NOT NULL, isActive INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_greenhouses_name ON greenhouses(name)")
                db.execSQL("CREATE TABLE IF NOT EXISTS crop_cycles (id TEXT NOT NULL, greenhouseId TEXT NOT NULL, cropCode TEXT NOT NULL, startDateEpochMillis INTEGER NOT NULL, expectedHarvestDateEpochMillis INTEGER, plantedAreaSquareMeters REAL NOT NULL, plantCount INTEGER, status TEXT NOT NULL, notes TEXT NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_crop_cycles_greenhouseId ON crop_cycles(greenhouseId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_crop_cycles_cropCode ON crop_cycles(cropCode)")
                db.execSQL("CREATE TABLE IF NOT EXISTS farm_activities (id TEXT NOT NULL, greenhouseId TEXT, cropCycleId TEXT, cropCode TEXT, type TEXT NOT NULL, title TEXT NOT NULL, quantity REAL, unit TEXT, cost REAL, occurredAtEpochMillis INTEGER NOT NULL, notes TEXT NOT NULL, syncState TEXT NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_greenhouseId ON farm_activities(greenhouseId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_cropCycleId ON farm_activities(cropCycleId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_type ON farm_activities(type)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_farm_activities_occurredAtEpochMillis ON farm_activities(occurredAtEpochMillis)")
                db.execSQL("CREATE TABLE IF NOT EXISTS inventory_items (id TEXT NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL, quantity REAL NOT NULL, unit TEXT NOT NULL, minimumQuantity REAL NOT NULL, updatedAtEpochMillis INTEGER NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_inventory_items_name ON inventory_items(name)")
                db.execSQL("CREATE TABLE IF NOT EXISTS financial_entries (id TEXT NOT NULL, greenhouseId TEXT, type TEXT NOT NULL, category TEXT NOT NULL, amount REAL NOT NULL, currency TEXT NOT NULL, occurredAtEpochMillis INTEGER NOT NULL, description TEXT NOT NULL, PRIMARY KEY(id))")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_financial_entries_occurredAtEpochMillis ON financial_entries(occurredAtEpochMillis)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_financial_entries_greenhouseId ON financial_entries(greenhouseId)")
            }
        }
    }
}
