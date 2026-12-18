package com.molido.agroai

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.molido.agroai.data.ServerConfig
import com.molido.agroai.data.SessionStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class OrderHttpsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun confirmShipAndDeliverFromUi() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("httpsWorker") == "yes")
        val context = ApplicationProvider.getApplicationContext<Context>()
        val user = "order_" + UUID.randomUUID().toString().replace("-", "").take(12)
        val credentials = JSONObject().put("username", user).put("password", "Strong-test-password-123")
        val token = post("/v1/auth/register", credentials).getString("accessToken")
        val customer = post("/v1/crm/customers", JSONObject().put("name", "Buyer"), token).getString("id")
        val product = post("/v1/erp/products", JSONObject().put("name", "Cucumber").put("sku", "C1").put("unit", "kg"), token).getString("id")
        post("/v1/erp/inventory/movements", JSONObject().put("idempotencyKey", "initial-stock-001").put("productId", product)
            .put("warehouseId", "main").put("movementType", "RECEIPT").put("quantity", 10), token)
        post("/v1/erp/sales/orders", JSONObject().put("partyId", customer).put("lines", JSONArray().put(
            JSONObject().put("productId", product).put("quantity", 2).put("unitPrice", 7))), token)
        check(ServerConfig.save(context, "https://127.0.0.1:18889"))
        SessionStore(context).saveSession(token, user)
        compose.setContent { Column(Modifier.verticalScroll(rememberScrollState())) { OrderPanel(context) } }
        compose.onNodeWithText("دریافت سفارش‌ها").performScrollTo().performClick()
        waitFor("تأیید")
        act("تأیید")
        waitFor("ثبت ارسال")
        act("ثبت ارسال")
        waitFor("ثبت تحویل و کسر موجودی")
        act("ثبت تحویل و کسر موجودی")
        waitFor("تحویل‌شده")
        val balance = get("/v1/erp/inventory/balances", token).getJSONArray("items").getJSONObject(0)
        org.junit.Assert.assertEquals(8.0, balance.getDouble("quantity"), 0.001)
        val journal = get("/v1/erp/accounting/journals", token).getJSONArray("items").getJSONObject(0)
        org.junit.Assert.assertTrue(journal.getBoolean("balanced"))
    }

    private fun waitFor(text: String) = compose.waitUntil(30_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    private fun act(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.onNodeWithText("انجام عملیات").performClick()
    }
    private fun get(path: String, token: String): JSONObject {
        val connection = URL("https://127.0.0.1:18889$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000; connection.readTimeout = 15_000
            connection.setRequestProperty("Authorization", "Bearer $token")
            check(connection.responseCode == 200) { "API returned ${connection.responseCode}" }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally { connection.disconnect() }
    }
    private fun post(path: String, body: JSONObject, token: String? = null): JSONObject {
        val connection = URL("https://127.0.0.1:18889$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"; connection.doOutput = true
            connection.connectTimeout = 15_000; connection.readTimeout = 15_000
            connection.setRequestProperty("Content-Type", "application/json")
            if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val text = (if (code in 200..299) connection.inputStream else connection.errorStream).bufferedReader().use { it.readText() }
            check(code in 200..299) { "API returned $code: $text" }
            return JSONObject(text)
        } finally { connection.disconnect() }
    }
}
