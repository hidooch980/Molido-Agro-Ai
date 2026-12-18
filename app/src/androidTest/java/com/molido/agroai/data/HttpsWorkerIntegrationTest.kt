package com.molido.agroai.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HttpsWorkerIntegrationTest {
    @Test fun authenticatedWorkerPushesOverVerifiedHttps() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("httpsWorker") == "yes")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val base = "https://127.0.0.1:18889"
        val user = "worker_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val connection = URL("$base/v1/auth/register").openConnection() as HttpURLConnection
        val token = try {
            connection.requestMethod = "POST"; connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(JSONObject().put("username", user).put("password", "Strong-test-password-123").toString().toByteArray()) }
            assertEquals(200, connection.responseCode)
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getString("accessToken")
        } finally { connection.disconnect() }
        check(ServerConfig.save(context, base))
        SessionStore(context).saveSession(token, user)
        val db = AgroDatabaseProvider.get(context)
        val id = UUID.randomUUID().toString()
        db.syncOperationDao().enqueue(SyncOperationEntity(id = id, idempotencyKey = "https-worker:$id", entityType = "customer", entityId = id,
            operation = "CREATE", payloadJson = SyncPayloadCipher.encrypt(context, JSONObject().put("name", "HTTPS Worker").toString())))
        val manager = WorkManager.getInstance(context)
        fun runWorker() {
            val request = OneTimeWorkRequestBuilder<AgroSyncWorker>().build()
            manager.enqueue(request).result.get()
            var state: WorkInfo.State? = null
            for (attempt in 0 until 60) {
                state = manager.getWorkInfoById(request.id).get()?.state
                if (state == WorkInfo.State.SUCCEEDED || state == WorkInfo.State.FAILED) break
                Thread.sleep(1000)
            }
            assertEquals(WorkInfo.State.SUCCEEDED, state)
        }
        runWorker()
        assertEquals("SYNCED", db.syncOperationDao().findByIdempotencyKey("https-worker:$id")?.state)
        val remote = URL("$base/v1/sync/push").openConnection() as HttpURLConnection
        try {
            remote.requestMethod = "POST"; remote.doOutput = true
            remote.setRequestProperty("Content-Type", "application/json")
            remote.setRequestProperty("Authorization", "Bearer $token")
            val op = JSONObject().put("idempotencyKey", "remote-update:$id").put("entityType", "customer")
                .put("entityId", id).put("operation", "UPDATE").put("baseVersion", 1)
                .put("payload", JSONObject().put("name", "Remote HTTPS update"))
            remote.outputStream.use { it.write(JSONObject().put("operations", JSONArray().put(op)).toString().toByteArray()) }
            assertEquals(200, remote.responseCode)
            assertEquals("applied", JSONObject(remote.inputStream.bufferedReader().use { it.readText() })
                .getJSONArray("results").getJSONObject(0).getString("status"))
        } finally { remote.disconnect() }
        runWorker()
        assertEquals(2, db.syncInboxDao().latest("customer", id)?.serverVersion)
        assertEquals("Remote HTTPS update", db.businessRecordDao().observeAll().first().first { it.id == id }.title)
    }
}
