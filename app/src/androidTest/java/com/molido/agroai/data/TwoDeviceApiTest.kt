package com.molido.agroai.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/** Opt-in test: the host supplies an isolated server through adb reverse on each device. */
@RunWith(AndroidJUnit4::class)
class TwoDeviceApiTest {
    @Test
    fun exchangeChangesThroughServer() {
        val phase = InstrumentationRegistry.getArguments().getString("syncPhase")
        assumeTrue("Requires an isolated server and explicit phase", phase in listOf("create", "update", "verify"))
        val credentials = JSONObject().put("username", "emulator_pair_test").put("password", "Strong-test-password-123")
        val auth = post(if (phase == "create") "/v1/auth/register" else "/v1/auth/login", credentials)
        val token = auth.getString("accessToken")
        fun pull() = post("/v1/sync/pull", JSONObject().put("cursor", 0), token).getJSONArray("changes")
        fun operation(key: String, version: Int, name: String) = JSONObject()
            .put("idempotencyKey", key).put("entityType", "customer").put("entityId", "shared-customer")
            .put("operation", if (version == 0) "CREATE" else "UPDATE")
            .put("baseVersion", version).put("payload", JSONObject().put("name", name))
        fun push(op: JSONObject) = post("/v1/sync/push", JSONObject().put("operations", JSONArray().put(op)), token)
            .getJSONArray("results").getJSONObject(0)
        when (phase) {
            "create" -> assertEquals("applied", push(operation("device-one-create", 0, "First device")).getString("status"))
            "update" -> {
                assertEquals("First device", pull().getJSONObject(0).getJSONObject("payload").getString("name"))
                assertEquals("applied", push(operation("device-two-update", 1, "Second device")).getString("status"))
            }
            "verify" -> {
                val changes = pull()
                assertEquals("Second device", changes.getJSONObject(changes.length() - 1).getJSONObject("payload").getString("name"))
                assertEquals("conflict", push(operation("device-one-stale", 1, "Stale edit")).getString("status"))
            }
        }
    }

    private fun post(path: String, body: JSONObject, token: String? = null): JSONObject {
        val connection = URL("http://127.0.0.1:18888$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream)
                .bufferedReader().use { it.readText() }
            check(code in 200..299) { "API returned HTTP $code: $text" }
            return JSONObject(text)
        } finally { connection.disconnect() }
    }
}
