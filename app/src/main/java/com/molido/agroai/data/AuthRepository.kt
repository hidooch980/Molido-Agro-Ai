package com.molido.agroai.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class AuthRepository(context: Context) {
    private val appContext = context.applicationContext
    private val session = SessionStore(appContext)

    suspend fun register(username: String, password: String) = authenticate("register", username, password)
    suspend fun login(username: String, password: String) = authenticate("login", username, password)

    /**
     * Revokes the token on the server before dropping it locally. Local sign-out alone would leave
     * a copied token usable for the rest of its two-week lifetime.
     */
    suspend fun signOut() {
        val token = session.accessToken()
        if (token != null) {
            withContext(Dispatchers.IO) {
                runCatching { send("POST", ServerConfig.endpoint(ServerConfig.baseUrl(appContext), "/v1/auth/logout"), token, null) }
            }
        }
        session.clear()
    }

    /** Reads the signed-in account (including its role) and caches the role for the UI. */
    suspend fun refreshProfile(): AccountRole? = withContext(Dispatchers.IO) {
        val token = session.accessToken() ?: return@withContext null
        val base = ServerConfig.baseUrl(appContext)
        if (!base.startsWith("http")) return@withContext null
        val response = runCatching { send("GET", ServerConfig.endpoint(base, "/v1/auth/me"), token, null) }.getOrNull()
            ?: return@withContext null
        val role = AccountRole.parse(JSONObject(response).optString("role"))
        session.saveRole(role?.wire)
        role
    }

    /**
     * Replace the password of the signed-in account. The server verifies the current one and
     * clears any lockout, so a forgotten password no longer means a lost account.
     */
    suspend fun changePassword(currentPassword: String, newPassword: String) = withContext(Dispatchers.IO) {
        require(newPassword.length in 12..256) { "گذرواژه جدید باید بین ۱۲ و ۲۵۶ نویسه باشد." }
        val token = session.accessToken()
            ?: throw IllegalStateException("برای تغییر گذرواژه باید وارد حساب شده باشید.")
        val base = ServerConfig.baseUrl(appContext)
        require(base.startsWith("http")) { "سرور همگام‌سازی تنظیم نشده است." }
        val body = JSONObject()
            .put("currentPassword", currentPassword)
            .put("newPassword", newPassword)
            .toString()
        send("POST", ServerConfig.endpoint(base, "/v1/auth/password"), token, body)
    }

    private suspend fun authenticate(action: String, username: String, password: String) {
        require(username.matches(Regex("[A-Za-z0-9_.-]{3,64}")))
        require(password.length in 12..256)
        val base = ServerConfig.baseUrl(appContext)
        require(base.startsWith("https://") || base.startsWith("http://")) { "سروری تنظیم نشده است؛ آدرس سرور همگام‌سازی را در بخش «اتصال به سرور» وارد کنید." }
        val body = JSONObject().put("username", username).put("password", password).toString()
        val response = withContext(Dispatchers.IO) { send("POST", ServerConfig.endpoint(base, "/v1/auth/$action"), null, body) }
        val json = JSONObject(response)
        val userId = json.getString("userId")
        AgroDatabaseProvider.get(appContext).bindToAccount(userId)
        session.saveSession(json.getString("accessToken"), userId)
        SyncScheduler.runNow(appContext)
        runCatching { refreshProfile() }
    }

    private fun send(method: String, url: String, token: String?, body: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            useCaches = false
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            ServerConfig.applyExtraHeaders(this, url)
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(response).optString("detail", "درخواست به سرور ناموفق بود.") }
                    .getOrDefault("درخواست به سرور ناموفق بود.")
                throw IllegalStateException(detail.ifBlank { "درخواست به سرور ناموفق بود." })
            }
            return response
        } catch (e: java.net.SocketTimeoutException) {
            throw IllegalStateException("زمان پاسخ سرور به پایان رسید؛ اتصال اینترنت و وضعیت سرور را بررسی کنید.", e)
        } catch (e: java.net.UnknownHostException) {
            throw IllegalStateException("آدرس سرور پیدا نشد؛ آدرس و اتصال اینترنت را بررسی کنید.", e)
        } catch (e: javax.net.ssl.SSLException) {
            throw IllegalStateException("اتصال امن به سرور برقرار نشد؛ گواهی HTTPS را بررسی کنید.", e)
        } catch (e: java.io.IOException) {
            throw IllegalStateException("ارتباط با سرور برقرار نشد؛ اتصال اینترنت و وضعیت سرور را بررسی کنید.", e)
        } finally { connection.disconnect() }
    }
}
