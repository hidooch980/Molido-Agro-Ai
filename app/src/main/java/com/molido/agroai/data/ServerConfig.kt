package com.molido.agroai.data

import android.content.Context
import com.molido.agroai.BuildConfig
import java.net.HttpURLConnection
import java.net.URI

/**
 * Base URL of the sync API (either the free managed Supabase cloud endpoint or a self-hosted
 * Docker server). CI can bake one in through BuildConfig.SYNC_BASE_URL, and the user can also
 * select the free cloud preset or enter their own server from the "اتصال به سرور" panel.
 */
object ServerConfig {
    private const val PREFS = "molido_server_config"
    private const val KEY_BASE_URL = "base_url"

    const val DEFAULT_FREE_CLOUD_URL = "https://irjfjvautzutnhqvella.supabase.co/functions/v1/agro-api"
    const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_NQZeOcMp5CYHc5YvKIyL4Q_2I8g_lBT"

    private val SAFE_PATH_SEGMENT = Regex("[A-Za-z0-9._~-]+")

    fun saved(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BASE_URL, "").orEmpty()

    fun baseUrl(context: Context): String = resolveBaseUrl(saved(context), BuildConfig.SYNC_BASE_URL)

    /** Saved override, else the CI-baked URL, else the free managed Supabase cloud endpoint. */
    fun resolveBaseUrl(saved: String, buildConfigUrl: String): String =
        saved.trim().ifBlank { buildConfigUrl.trim().ifBlank { DEFAULT_FREE_CLOUD_URL } }.trimEnd('/')

    /**
     * Accepts "example.com" or an HTTPS URL with an optional clean base path (such as a Supabase
     * Edge Function URL). Plain http is allowed only for the loopback host. Credentials, queries,
     * fragments, and dot-segment path traversal are always rejected.
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return null
        val candidate = when {
            trimmed.startsWith("https://") || trimmed.startsWith("http://") -> trimmed
            else -> "https://$trimmed"
        }
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.rawQuery != null || uri.rawFragment != null || uri.rawUserInfo != null) return null
        if (uri.port != -1 && uri.port !in 1..65535) return null

        val rawPath = uri.rawPath.orEmpty()
        if (rawPath.isNotEmpty()) {
            if (!rawPath.startsWith("/") || rawPath.contains("//") || rawPath.contains('\\')) return null
            val segments = rawPath.substring(1).split("/")
            if (segments.any { it.isEmpty() || it == "." || it == ".." || !SAFE_PATH_SEGMENT.matches(it) }) {
                return null
            }
        }

        val loopback = host == "127.0.0.1" || host == "localhost"
        return when {
            candidate.startsWith("https://") && host.contains('.') -> candidate
            loopback && candidate.startsWith("http://") -> candidate
            else -> null
        }
    }

    /** Returns true when [raw] is a permitted sync base URL (HTTPS or loopback HTTP). */
    fun isAllowedBaseUrl(raw: String): Boolean = normalize(raw) != null

    fun isSupabaseUrl(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() }.getOrNull() ?: return false
        return host.endsWith(".supabase.co")
    }

    fun extraHeadersFor(url: String): Map<String, String> =
        if (isSupabaseUrl(url)) mapOf("apikey" to SUPABASE_PUBLISHABLE_KEY) else emptyMap()

    fun applyExtraHeaders(connection: HttpURLConnection, url: String) {
        extraHeadersFor(url).forEach { (name, value) -> connection.setRequestProperty(name, value) }
    }

    fun endpoint(baseUrl: String, path: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        return cleanBase + cleanPath
    }

    fun save(context: Context, raw: String): Boolean {
        val normalized = normalize(raw) ?: return false
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_BASE_URL, normalized).apply()
        return true
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_BASE_URL).apply()
    }
}
