package com.molido.agroai.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Runs only with an isolated HTTPS server and a trusted test certificate. */
@RunWith(AndroidJUnit4::class)
class BusinessHttpsDependencyTest {
    @Test fun missingCustomerIsRetriedAfterCustomerArrives() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("httpsWorker") == "yes")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val base = "https://127.0.0.1:18889"
        val suffix = UUID.randomUUID().toString().replace("-", "").take(12)
        val auth = post(base, "/v1/auth/register", JSONObject().put("username", "dep_$suffix")
            .put("password", "Strong-test-password-123"))
        val token = auth.getString("accessToken")
        val account = auth.getString("userId")
        check(ServerConfig.save(context, base))
        SessionStore(context).saveSession(token, account)
        val dao = BusinessLocalStore.get(context).businessDao()
        val ticketId = "ticket-$suffix"
        val customerId = "customer-$suffix"
        val payload = JSONObject().put("customerId", customerId).put("subject", "Question")
            .put("description", "Need help")
        dao.put(BusinessLocalRecord(id = ticketId, accountId = account, entityType = "support_ticket",
            entityId = ticketId, encryptedPayload = SyncPayloadCipher.encrypt(context, payload.toString())))
        val manager = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<BusinessOutboxWorker>().build()
        try {
            manager.enqueue(request).result.get()
            var retried = false
            for (attempt in 0 until 90) {
                val info = requireNotNull(manager.getWorkInfoById(request.id).get())
                if (info.runAttemptCount > 0 && info.state == WorkInfo.State.ENQUEUED) { retried = true; break }
                if (info.state == WorkInfo.State.FAILED) break
                Thread.sleep(1000)
            }
            assertTrue("Missing dependency must schedule a retry", retried)
            val operation = JSONObject().put("idempotencyKey", "customer-$suffix")
                .put("entityType", "customer").put("entityId", customerId).put("operation", "CREATE")
                .put("baseVersion", 0).put("payload", JSONObject().put("name", "Buyer"))
            assertEquals("applied", post(base, "/v1/sync/push", JSONObject().put("operations", JSONArray().put(operation)), token)
                .getJSONArray("results").getJSONObject(0).getString("status"))
            var finalState: WorkInfo.State? = null
            for (attempt in 0 until 120) {
                finalState = requireNotNull(manager.getWorkInfoById(request.id).get()).state
                if (finalState == WorkInfo.State.SUCCEEDED || finalState == WorkInfo.State.FAILED) break
                Thread.sleep(1000)
            }
            assertEquals(WorkInfo.State.SUCCEEDED, finalState)
            assertEquals("SYNCED", dao.observe(account).first().first { it.id == ticketId }.syncState)
            val tickets = get(base, "/v1/crm/tickets", token).getJSONArray("items")
            assertTrue((0 until tickets.length()).any { tickets.getJSONObject(it).optString("id") == ticketId })
        } finally {
            manager.cancelWorkById(request.id).result.get()
            SessionStore(context).clear()
        }
    }

    private fun post(base: String, path: String, body: JSONObject, token: String? = null): JSONObject =
        request(base, path, token, body)

    private fun get(base: String, path: String, token: String): JSONObject = request(base, path, token, null)

    private fun request(base: String, path: String, token: String?, body: JSONObject?): JSONObject {
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = if (body == null) "GET" else "POST"
            connection.connectTimeout = 15_000; connection.readTimeout = 20_000
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream).bufferedReader().use { it.readText() }
            check(code in 200..299) { "HTTP $code: $text" }
            return JSONObject(text)
        } finally { connection.disconnect() }
    }
}
