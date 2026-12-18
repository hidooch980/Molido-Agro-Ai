package com.molido.agroai.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class SyncTombstoneTest {
    @Test
    fun receivedTicketDisplaysItsSubjectAndLatestStatus() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AgroDatabase::class.java).build()
        try {
            val projector = SyncProjector(db)
            projector.applyPayload("support_ticket", "ticket-1", JSONObject().put("subject", "بررسی کیفیت").put("status", "OPEN"))
            projector.applyPayload("support_ticket", "ticket-1", JSONObject().put("subject", "بررسی کیفیت").put("status", "RESOLVED"))
            val item = db.businessRecordDao().observeAll().first().single()
            assertEquals("بررسی کیفیت", item.title)
            assertEquals("RESOLVED", item.status)
        } finally { db.close() }
    }

    @Test
    fun onlyLatestAppliedDeletionSuppressesSyncedRecord() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AgroDatabase::class.java).build()
        try {
            val dao = db.syncInboxDao()
            fun change(version: Int, deleted: Boolean, state: String) = SyncInboxEntity(
                id = "customer:one:$version", entityType = "customer", entityId = "one",
                encryptedPayload = "{}", serverVersion = version, updatedAtEpochMillis = version.toLong(),
                deleted = deleted, state = state
            )
            dao.receive(change(1, false, "APPLIED"))
            dao.receive(change(2, true, "CONFLICT"))
            assertEquals(0, dao.observeAppliedTombstones().first().size)
            dao.setState("customer:one:2", "RESOLVED_SERVER")
            assertEquals(1, dao.observeAppliedTombstones().first().size)
            dao.receive(change(3, false, "APPLIED"))
            assertEquals(0, dao.observeAppliedTombstones().first().size)
        } finally { db.close() }
    }
}
