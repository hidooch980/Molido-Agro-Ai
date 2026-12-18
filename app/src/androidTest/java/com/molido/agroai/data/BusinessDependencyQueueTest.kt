package com.molido.agroai.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BusinessDependencyQueueTest {
    @Test fun waitingRecordsDoNotBlockPendingAndRemainAccountScoped() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), BusinessLocalDatabase::class.java).build()
        try {
            val dao = db.businessDao()
            fun row(id: String, account: String, state: String, time: Long) = BusinessLocalRecord(
                id = id, accountId = account, entityType = "support_ticket", entityId = id,
                encryptedPayload = "test", syncState = state, createdAtEpochMillis = time
            )
            dao.put(row("waiting", "one", "WAITING_DEPENDENCY", 1))
            dao.put(row("later", "one", "PENDING", 2))
            dao.put(row("other", "two", "WAITING_DEPENDENCY", 3))
            assertEquals(listOf("later"), dao.pending("one", 50).map { it.id })
            assertEquals(2, dao.countPending("one"))
            assertEquals(1, dao.retryWaitingDependencies("one"))
            assertEquals(listOf("waiting", "later"), dao.pending("one", 50).map { it.id })
            assertEquals(emptyList<String>(), dao.pending("two", 50).map { it.id })
            assertEquals(1, dao.countPending("two"))
        } finally { db.close() }
    }
}
