package com.molido.agroai.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AgroDatabaseMigrationTest {
    @Test
    fun migrationsOneToNinePreserveLegacyDataAndCreateCrmErpStore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "agro-migration-${UUID.randomUUID()}.db"
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE crop_observations (id TEXT NOT NULL PRIMARY KEY, cropCode TEXT NOT NULL, greenhouseId TEXT, observedAtEpochMillis INTEGER NOT NULL, growthStage TEXT NOT NULL, temperatureCelsius REAL, humidityPercent REAL, soilPh REAL, soilEc REAL, irrigationLiters REAL, notes TEXT NOT NULL, photoUri TEXT, source TEXT NOT NULL, syncState TEXT NOT NULL)")
                    db.execSQL("INSERT INTO crop_observations VALUES ('observation-1','cucumber',NULL,10,'seedling',NULL,NULL,NULL,NULL,NULL,'legacy observation',NULL,'MANUAL','LOCAL_ONLY')")
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        try {
            val db = helper.writableDatabase
            AgroDatabase.MIGRATION_1_2.migrate(db)
            AgroDatabase.MIGRATION_2_3.migrate(db)
            db.execSQL("INSERT INTO sync_operations VALUES ('legacy-1','CREATE:greenhouse:1','greenhouse','1','CREATE','{}','PENDING',0,1,1,NULL)")
            AgroDatabase.MIGRATION_3_4.migrate(db)
            AgroDatabase.MIGRATION_4_5.migrate(db)
            db.execSQL("INSERT INTO greenhouses VALUES ('gh-legacy-1','گلخانه قدیم',1500.0,'هیدوچ','SOIL',100,1)")
            AgroDatabase.MIGRATION_5_6.migrate(db)
            AgroDatabase.MIGRATION_6_7.migrate(db)
            AgroDatabase.MIGRATION_7_8.migrate(db)
            // Wave 1 (1.2.0): fractional legacy money rounds to integer rials in MIGRATION_8_9.
            db.execSQL("INSERT INTO financial_entries VALUES ('fin-1',NULL,'EXPENSE','نهاده',4500000.6,'IRR',100,'legacy')")
            db.execSQL("INSERT INTO farm_activities VALUES ('act-1',NULL,NULL,NULL,'IRRIGATION','آبیاری',10.5,'لیتر',250000.4,100,'','LOCAL_ONLY')")
            AgroDatabase.MIGRATION_8_9.migrate(db)
            val money = db.query("SELECT amount, typeof(amount) FROM financial_entries WHERE id='fin-1'")
            assertTrue(money.moveToFirst())
            assertEquals(4500001L, money.getLong(0))
            assertEquals("integer", money.getString(1))
            money.close()
            val cost = db.query("SELECT cost, quantity FROM farm_activities WHERE id='act-1'")
            assertTrue(cost.moveToFirst())
            assertEquals(250000L, cost.getLong(0))
            assertEquals(10.5, cost.getDouble(1), 0.0)
            cost.close()
            val metadata = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='app_metadata'")
            val inbox = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='sync_inbox'")
            val business = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='business_records'")
            val legacy = db.query("SELECT id, baseVersion FROM sync_operations WHERE id='legacy-1'")
            val observation = db.query("SELECT id, notes FROM crop_observations WHERE id='observation-1'")
            val gh = db.query("SELECT id, cultivationMethod, primaryCrop FROM greenhouses WHERE id='gh-legacy-1'")
            assertTrue(metadata.moveToFirst())
            assertTrue(inbox.moveToFirst())
            assertTrue(business.moveToFirst())
            assertTrue(legacy.moveToFirst())
            assertEquals("legacy-1", legacy.getString(0))
            assertEquals(0, legacy.getInt(1))
            assertTrue(observation.moveToFirst())
            assertEquals("legacy observation", observation.getString(1))
            assertTrue(gh.moveToFirst())
            assertEquals("SOIL", gh.getString(1))
            assertEquals("", gh.getString(2))
            metadata.close(); inbox.close(); business.close(); legacy.close(); observation.close(); gh.close()
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }
}
