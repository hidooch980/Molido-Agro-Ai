package com.molido.agroai

import android.content.Context
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.molido.agroai.data.AgroSyncWorker
import com.molido.agroai.data.ServerConfig
import com.molido.agroai.data.SessionStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

@RunWith(AndroidJUnit4::class)
class TwoDeviceHttpsUiTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun greenhouseRoundTrip() {
        val phase = InstrumentationRegistry.getArguments().getString("pairPhase")
        assumeTrue(phase in listOf("create", "update", "verify"))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val base = "https://127.0.0.1:18889"
        val connection = URL(base + if (phase == "create") "/v1/auth/register" else "/v1/auth/login").openConnection() as HttpURLConnection
        val auth = try {
            connection.requestMethod = "POST"; connection.doOutput = true
            connection.connectTimeout = 15_000; connection.readTimeout = 30_000
            connection.setRequestProperty("Content-Type", "application/json")
            val credentials = JSONObject().put("username", "pair_ui_test").put("password", "Strong-test-password-123")
            connection.outputStream.use { it.write(credentials.toString().toByteArray(Charsets.UTF_8)) }
            check(connection.responseCode == 200) { "Authentication returned ${connection.responseCode}" }
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally { connection.disconnect() }
        check(ServerConfig.save(context, base))
        SessionStore(context).saveSession(auth.getString("accessToken"), auth.getString("userId"))
        fun sync() {
            val manager = WorkManager.getInstance(context)
            val request = OneTimeWorkRequestBuilder<AgroSyncWorker>().build()
            manager.enqueue(request).result.get()
            var state: WorkInfo.State? = null
            for (attempt in 0 until 90) {
                state = manager.getWorkInfoById(request.id).get()?.state
                if (state == WorkInfo.State.SUCCEEDED || state == WorkInfo.State.FAILED) break
                Thread.sleep(1000)
            }
            assertEquals(WorkInfo.State.SUCCEEDED, state)
        }
        if (phase != "create") sync()
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(60_000) { compose.onAllNodesWithText("گلخانه").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("گلخانه").performScrollTo().performClick()
            if (phase == "create") {
                compose.waitUntil(60_000) { compose.onAllNodesWithText("نام گلخانه").fetchSemanticsNodes().isNotEmpty() }
                compose.onNodeWithText("نام گلخانه").performScrollTo().performTextInput("Pair greenhouse")
                compose.onNodeWithText("مساحت (مترمربع)").performScrollTo().performTextInput("1500")
                compose.onNodeWithText("ذخیره گلخانه").performScrollTo().performClick()
                compose.waitUntil(60_000) { compose.onAllNodesWithText("Pair greenhouse", substring = true).fetchSemanticsNodes().isNotEmpty() }
                sync()
            } else {
                compose.waitUntil(60_000) { compose.onAllNodesWithText(if (phase == "update") "Pair greenhouse" else "Pair updated", substring = true).fetchSemanticsNodes().isNotEmpty() }
                if (phase == "update") {
                    compose.onNodeWithText("ویرایش").performScrollTo().performClick()
                    compose.onAllNodesWithText("نام گلخانه")[1].performScrollTo().performTextClearance()
                    compose.onAllNodesWithText("نام گلخانه")[1].performTextInput("Pair updated")
                    compose.onNodeWithText("ذخیره ویرایش").performScrollTo().performClick()
                    compose.waitUntil(60_000) { compose.onAllNodesWithText("Pair updated", substring = true).fetchSemanticsNodes().isNotEmpty() }
                    sync()
                }
            }
        }
    }
}
