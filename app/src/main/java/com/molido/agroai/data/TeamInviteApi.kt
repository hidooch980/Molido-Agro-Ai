package com.molido.agroai.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class TeamInviteRecord(
    val id: String,
    val inviteCode: String,
    val inviteeName: String,
    val inviteePhone: String,
    val role: String,
    val greenhouseName: String,
    val status: String,
    val createdAt: String,
    val expiresAt: String,
    val acceptedUsername: String?,
)

object TeamInviteHelper {
    val ROLES: List<String> = listOf("کارگر", "کارشناس", "حسابدار", "مدیر سالن")
    private val CODE_REGEX = Regex("^AGRO-[A-Z0-9]{6}$")

    fun normalizeCode(raw: String): String = raw.trim().uppercase()

    fun isValidCode(raw: String): Boolean = CODE_REGEX.matches(normalizeCode(raw))

    fun statusLabelFa(status: String): String = when (status.lowercase()) {
        "pending" -> "در انتظار"
        "accepted" -> "عضو شده"
        "revoked" -> "لغو شده"
        "expired" -> "منقضی"
        else -> status
    }

    fun buildShareMessage(invite: TeamInviteRecord): String {
        val ghPart = if (invite.greenhouseName.isNotBlank()) " (گلخانه: ${invite.greenhouseName})" else ""
        return buildString {
            append("سلام ${invite.inviteeName} عزیز،\n")
            append("شما با نقش «${invite.role}»$ghPart به سامانه مدیریت گلخانه مولیدو آگرو دعوت شده‌اید.\n")
            append("کد دعوت شما: ${invite.inviteCode}\n")
            append("در صفحه ورود اپلیکیشن مولیدو آگرو، بخش «کد دعوت» را باز کرده و این کد را وارد کنید.")
        }
    }
}

object TeamInviteApi {
    suspend fun listInvites(context: Context): Result<List<TeamInviteRecord>> = withContext(Dispatchers.IO) {
        runCatching {
            val session = SessionStore(context)
            val token = session.accessToken() ?: throw IllegalStateException("برای مدیریت دعوت‌نامه‌ها باید با حساب ابری وارد شوید.")
            val base = ServerConfig.baseUrl(context)
            val response = request("GET", ServerConfig.endpoint(base, "/v1/invites"), token, null)
            val arr = JSONObject(response).optJSONArray("invites") ?: JSONArray()
            buildList {
                for (i in 0 until arr.length()) {
                    add(parseInvite(arr.getJSONObject(i)))
                }
            }
        }
    }

    suspend fun createInvite(
        context: Context,
        inviteeName: String,
        inviteePhone: String,
        role: String,
        greenhouseName: String,
    ): Result<TeamInviteRecord> = withContext(Dispatchers.IO) {
        runCatching {
            require(inviteeName.trim().length >= 2) { "نام فرد دعوت‌شده حداقل ۲ نویسه باشد." }
            val session = SessionStore(context)
            val token = session.accessToken() ?: throw IllegalStateException("برای ارسال دعوت‌نامه، ابتدا با حساب ابری وارد شوید.")
            val base = ServerConfig.baseUrl(context)
            val body = JSONObject()
                .put("inviteeName", inviteeName.trim())
                .put("inviteePhone", inviteePhone.trim())
                .put("role", role.trim())
                .put("greenhouseName", greenhouseName.trim())
                .toString()
            val response = request("POST", ServerConfig.endpoint(base, "/v1/invites"), token, body)
            parseInvite(JSONObject(response))
        }
    }

    suspend fun revokeInvite(context: Context, inviteCode: String): Result<TeamInviteRecord> = withContext(Dispatchers.IO) {
        runCatching {
            val code = TeamInviteHelper.normalizeCode(inviteCode)
            val session = SessionStore(context)
            val token = session.accessToken() ?: throw IllegalStateException("ابتدا با حساب ابری وارد شوید.")
            val base = ServerConfig.baseUrl(context)
            val response = request("POST", ServerConfig.endpoint(base, "/v1/invites/$code/revoke"), token, "{}")
            parseInvite(JSONObject(response))
        }
    }

    suspend fun acceptInvite(
        context: Context,
        inviteCode: String,
        username: String,
        password: String,
        fullName: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val code = TeamInviteHelper.normalizeCode(inviteCode)
            require(TeamInviteHelper.isValidCode(code)) { "فرمت کد دعوت نادرست است (مثال: AGRO-7K3M9P)." }
            require(username.trim().matches(Regex("[A-Za-z0-9_.-]{3,64}"))) {
                "نام کاربری باید ۳ تا ۶۴ نویسه انگلیسی یا عدد باشد."
            }
            require(password.length in 12..256) { "گذرواژه باید حداقل ۱۲ نویسه باشد." }
            val base = ServerConfig.baseUrl(context)
            val body = JSONObject()
                .put("inviteCode", code)
                .put("username", username.trim())
                .put("password", password)
                .put("fullName", fullName.trim())
                .toString()
            val response = request("POST", ServerConfig.endpoint(base, "/v1/invites/accept"), null, body)
            val json = JSONObject(response)
            val userId = json.getString("userId")
            val accessToken = json.getString("accessToken")
            val role = AccountRole.parse(json.optString("role"))
            AgroDatabaseProvider.get(context).bindToAccount(userId)
            val session = SessionStore(context)
            session.saveSession(accessToken, userId)
            session.saveRole(role?.wire)
            SyncScheduler.runNow(context)
        }
    }

    private fun parseInvite(obj: JSONObject): TeamInviteRecord = TeamInviteRecord(
        id = obj.optString("id"),
        inviteCode = obj.optString("inviteCode"),
        inviteeName = obj.optString("inviteeName"),
        inviteePhone = obj.optString("inviteePhone"),
        role = obj.optString("role", "کارگر"),
        greenhouseName = obj.optString("greenhouseName"),
        status = obj.optString("status", "pending"),
        createdAt = obj.optString("createdAt"),
        expiresAt = obj.optString("expiresAt"),
        acceptedUsername = obj.optString("acceptedUsername").takeIf { it.isNotBlank() && it != "null" },
    )

    private fun request(method: String, url: String, token: String?, body: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching {
                    val j = JSONObject(text)
                    j.optString("detail").ifBlank { j.optString("error") }
                }.getOrDefault("").ifBlank { "خطای سرور ($code)" }
                throw IllegalStateException(msg)
            }
            return text
        } finally {
            connection.disconnect()
        }
    }
}
