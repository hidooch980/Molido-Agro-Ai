package com.molido.agroai.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SyncQueueOrderingTest {
    @Test
    fun laterEditsWaitForEarlierPendingOrConflictedEdit() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AgroDatabase::class.java).build()
        try {
            val dao = db.syncOperationDao()
            fun op(id: String, entity: String, base: Int, next: Long) = SyncOperationEntity(
                id = id, idempotencyKey = id, entityType = "customer", entityId = entity,
                operation = "UPDATE", payloadJson = "{}", baseVersion = base,
                createdAtEpochMillis = 100, nextAttemptAtEpochMillis = next
            )
            dao.enqueue(op("first", "one", 0, 500))
            dao.enqueue(op("second", "one", 1, 0))
            dao.enqueue(op("unrelated", "two", 0, 0))
            assertEquals(listOf("unrelated"), dao.due(now = 100).map { it.id })
            dao.markConflict("first", "remote edit")
            assertEquals(listOf("unrelated"), dao.due(now = 100).map { it.id })
            dao.markSuperseded("first", "resolved")
            assertEquals(listOf("second", "unrelated"), dao.due(now = 100).map { it.id })
        } finally { db.close() }
    }
}
