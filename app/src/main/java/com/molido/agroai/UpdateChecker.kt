package com.molido.agroai

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private const val MAX_UPDATE_BYTES = 100L * 1024L * 1024L
private const val MAX_MANIFEST_BYTES = 16 * 1024
private const val MAX_RELEASES_BYTES = 256 * 1024
private const val REPOSITORY = "hidooch980/Molido-Agro-Ai"
private const val STABLE_MANIFEST_URL = "https://github.com/hidooch980/Molido-Agro-Ai/releases/latest/download/latest.json"
private const val RELEASES_API_URL = "https://api.github.com/repos/hidooch980/Molido-Agro-Ai/releases?per_page=10"
private val TRUSTED_DOWNLOAD_HOSTS = setOf("github.com", "api.github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")
private val TAG_PATTERN = Regex("v[0-9A-Za-z._-]{1,40}")

private fun requireTrustedHttps(connection: HttpURLConnection) {
    require(connection.url.protocol.equals("https", ignoreCase = true)) { "HTTPS is required" }
    require(connection.url.host.lowercase() in TRUSTED_DOWNLOAD_HOSTS) { "Untrusted update redirect host" }
}

private fun readLimited(input: java.io.InputStream, maxBytes: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        require(output.size() + count <= maxBytes) { "Manifest exceeds size limit" }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

@Suppress("DEPRECATION")
private fun signatureDigests(packageInfo: PackageInfo): Set<String> {
    val signatures = if (Build.VERSION.SDK_INT >= 28) {
        packageInfo.signingInfo?.apkContentsSigners?.toList().orEmpty()
    } else {
        packageInfo.signatures?.toList().orEmpty()
    }
    return signatures.map { signature ->
        MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
    }.toSet()
}

@Suppress("DEPRECATION")
private fun matchesInstalledSigner(context: android.content.Context, apk: File): Boolean {
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
    val installed = context.packageManager.getPackageInfo(context.packageName, flags)
    val candidate = context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
    if (candidate.packageName != context.packageName) return false
    val installedDigests = signatureDigests(installed)
    val candidateDigests = signatureDigests(candidate)
    return installedDigests.isNotEmpty() && installedDigests == candidateDigests
}

private data class AvailableUpdate(
    val versionName: String,
    val versionCode: Int,
    val apkFile: String,
    val sha256: String,
    /** Release tag the manifest came from; blank means the stable "latest" alias was used. */
    val tag: String
)

private fun fetchManifest(url: String): JSONObject {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 8000
    connection.instanceFollowRedirects = true
    connection.setRequestProperty("Accept", "application/vnd.github+json")
    connection.setRequestProperty("User-Agent", "MolidoAgroAI")
    try {
        check(connection.responseCode == 200) { "manifest unavailable" }
        requireTrustedHttps(connection)
        val bytes = connection.inputStream.use { readLimited(it, MAX_MANIFEST_BYTES) }
        return JSONObject(bytes.toString(Charsets.UTF_8))
    } finally { connection.disconnect() }
}

/**
 * GitHub only exposes pre-releases through the releases API, never through the "latest" alias,
 * so the newest published tag is read from the API when the stable manifest is missing.
 */
private fun latestPublishedTag(): String {
    val connection = URL(RELEASES_API_URL).openConnection() as HttpURLConnection
    connection.connectTimeout = 8000
    connection.readTimeout = 8000
    connection.instanceFollowRedirects = true
    connection.setRequestProperty("Accept", "application/vnd.github+json")
    connection.setRequestProperty("User-Agent", "MolidoAgroAI")
    try {
        check(connection.responseCode == 200) { "release list unavailable" }
        requireTrustedHttps(connection)
        val bytes = connection.inputStream.use { readLimited(it, MAX_RELEASES_BYTES) }
        val releases = JSONArray(bytes.toString(Charsets.UTF_8))
        for (index in 0 until releases.length()) {
            val release = releases.optJSONObject(index) ?: continue
            if (release.optBoolean("draft")) continue
            val tag = release.optString("tag_name")
            if (TAG_PATTERN.matches(tag)) return tag
        }
        error("no published release found")
    } finally { connection.disconnect() }
}

private fun parseManifest(json: JSONObject, tag: String): AvailableUpdate {
    val candidate = AvailableUpdate(
        versionName = json.getString("versionName"),
        versionCode = json.getInt("versionCode"),
        apkFile = json.getString("apkFile"),
        sha256 = json.getString("sha256").lowercase(),
        tag = tag
    )
    require(candidate.versionCode > 0)
    require(candidate.versionName.isNotBlank() && candidate.versionName.length <= 64)
    require(candidate.apkFile == "molido-agro-ai.apk")
    require(candidate.sha256.matches(Regex("[a-f0-9]{64}")))
    return candidate
}

@Composable
fun UpdateCheckerCard() {
    val context = LocalContext.current
    var update by remember { mutableStateOf<AvailableUpdate?>(null) }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var status by remember { mutableStateOf("بررسی نسخه جدید…") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                // 0.x builds are GitHub pre-releases, so the stable alias is expected to be
                // missing; fall back to the newest published tag instead of showing an error.
                val resolved = runCatching { "" to fetchManifest(STABLE_MANIFEST_URL) }.getOrElse {
                    val tag = latestPublishedTag()
                    tag to fetchManifest("https://github.com/$REPOSITORY/releases/download/$tag/latest.json")
                }
                parseManifest(resolved.second, resolved.first)
            }
        }
        result.onSuccess { candidate ->
            if (candidate.versionCode > BuildConfig.VERSION_CODE) {
                update = candidate
                status = "نسخه ${candidate.versionName} آماده دریافت است."
            } else status = "برنامه به‌روز است."
        }.onFailure { status = "بررسی به‌روزرسانی در حال حاضر ممکن نیست." }
    }

    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text("به‌روزرسانی برنامه", style = MaterialTheme.typography.titleSmall)
            Text(status, style = MaterialTheme.typography.bodySmall)
            if (update != null && downloaded == null) {
                Button(enabled = !busy, onClick = {
                    val candidate = update ?: return@Button
                    busy = true
                    status = "در حال دریافت و بررسی فایل…"
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                require(candidate.apkFile.matches(Regex("[A-Za-z0-9._-]+\\.apk")))
                                val downloadUrl = if (candidate.tag.isBlank()) {
                                    "https://github.com/$REPOSITORY/releases/latest/download/${candidate.apkFile}"
                                } else {
                                    "https://github.com/$REPOSITORY/releases/download/${candidate.tag}/${candidate.apkFile}"
                                }
                                val connection = URL(downloadUrl).openConnection() as HttpURLConnection
                                connection.connectTimeout = 15000
                                connection.readTimeout = 30000
                                connection.instanceFollowRedirects = true
                                try {
                                    check(connection.responseCode == 200)
                                    requireTrustedHttps(connection)
                                    val declaredLength = connection.contentLengthLong
                                    require(declaredLength in 1..MAX_UPDATE_BYTES) { "invalid APK size" }
                                    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
                                    val file = File(dir, "molido-agro-ai-${candidate.versionCode}.apk")
                                    try {
                                        val digest = MessageDigest.getInstance("SHA-256")
                                        var total = 0L
                                        connection.inputStream.use { input -> file.outputStream().use { output ->
                                            val buffer = ByteArray(16 * 1024)
                                            while (true) {
                                                val count = input.read(buffer)
                                                if (count < 0) break
                                                total += count
                                                require(total <= MAX_UPDATE_BYTES) { "APK exceeds size limit" }
                                                digest.update(buffer, 0, count)
                                                output.write(buffer, 0, count)
                                            }
                                        } }
                                        require(total == declaredLength) { "incomplete APK download" }
                                        require(matchesInstalledSigner(context, file)) { "APK signer does not match installed application" }
                                        val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                                        check(actualHash == candidate.sha256) { "checksum mismatch" }
                                        file
                                    } catch (error: Exception) {
                                        file.delete()
                                        throw error
                                    }
                                } finally { connection.disconnect() }
                            }
                        }
                        result.onSuccess {
                            downloaded = it
                            status = "دریافت کامل، امضا و SHA-256 تأیید شدند."
                        }.onFailure { status = "دریافت ناموفق یا فایل نامعتبر است؛ دوباره تلاش کنید." }
                        busy = false
                    }
                }) { Text(if (busy) "در حال دریافت…" else "دریافت به‌روزرسانی") }
            }
            if (downloaded != null) {
                Button(onClick = {
                    val file = downloaded ?: return@Button
                    if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                    } else {
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
                        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }) { Text("نصب نسخه تأییدشده") }
                Text("اندروید برای نصب APK خارج از فروشگاه، تأیید نهایی کاربر را الزامی می‌کند.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
