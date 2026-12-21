package com.molido.agroai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.molido.agroai.data.SensorReadingsApi
import com.molido.agroai.domain.ManualReadingValidation
import androidx.compose.ui.platform.LocalContext
import com.molido.agroai.data.GreenhouseEntity
import com.molido.agroai.data.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private data class GreenhouseSensorStatus(
    val greenhouseId: String, val state: String, val temperature: Double? = null,
    val humidity: Double? = null, val measuredAt: Long? = null,
    val alerts: List<String> = emptyList(), val error: String? = null,
    val probeTemperature: Double? = null, val batteryV: Double? = null,
    val gatewayEui: String? = null, val rssi: Double? = null
)
private data class SensorHistoryPoint(val measuredAt: Long, val temperature: Double, val humidity: Double)

@Composable
fun SensorMonitoringPage(greenhouses: List<GreenhouseEntity>, token: String?) {
    var statuses by remember { mutableStateOf<Map<String, GreenhouseSensorStatus>>(emptyMap()) }
    var histories by remember { mutableStateOf<Map<String, List<SensorHistoryPoint>>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("برای مشاهده داده‌های سنسورها، حساب کاربری و سرور را متصل کنید.") }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val base = ServerConfig.baseUrl(context)

    fun refresh() {
        if (token.isNullOrBlank()) { message = "برای مشاهده پایش سنسورها ابتدا وارد حساب شوید."; return }
        if (!base.startsWith("https://") && !base.startsWith("http://")) { message = "آدرس سرور تنظیم نشده است؛ آن را در بخش «اتصال به سرور» وارد کنید."; return }
        loading = true
        message = "در حال دریافت وضعیت و تاریخچه سنسورها..."
        scope.launch {
            val results = coroutineScope {
                greenhouses.map { greenhouse ->
                    async(Dispatchers.IO) {
                        val status = runCatching { fetchGreenhouseSensorStatus(base, token, greenhouse.id) }
                            .getOrElse { GreenhouseSensorStatus(greenhouse.id, "ERROR", error = it.message ?: "خطای ارتباط") }
                        val history = if (status.state == "ERROR") emptyList() else
                            runCatching { fetchGreenhouseSensorHistory(base, token, greenhouse.id) }.getOrDefault(emptyList())
                        Triple(greenhouse.id, status, history)
                    }
                }.awaitAll()
            }
            statuses = results.associate { it.first to it.second }
            histories = results.associate { it.first to it.third }
            val errors = results.count { it.second.state == "ERROR" }
            message = if (errors == 0) "وضعیت و تاریخچه ${results.size} گلخانه به‌روزرسانی شد."
                else "دریافت اطلاعات $errors گلخانه ناموفق بود؛ اتصال سرور را بررسی کنید."
            loading = false
        }
    }

    LaunchedEffect(greenhouses.map { it.id }.toSet(), token, base) {
        if (token != null && base.startsWith("https://")) refresh()
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(16.dp)) {
        Text("پایش دما و رطوبت گلخانه‌ها", style = MaterialTheme.typography.titleLarge)
        Text("اطلاعات فقط از اندازه‌گیری‌های ثبت‌شده نمایش داده می‌شوند؛ نبود داده با عدد ساختگی جایگزین نمی‌شود.", color = AgroMuted)
        Button(onClick = { refresh() }, enabled = !loading && greenhouses.isNotEmpty()) {
            Text(if (loading) "در حال دریافت..." else "به‌روزرسانی وضعیت و تاریخچه")
        }
        Text(message, color = AgroPrimary)
        if (greenhouses.isEmpty()) Text("ابتدا گلخانه‌ها را در بخش گلخانه ثبت کنید.")
        greenhouses.forEach { greenhouse ->
            val status = statuses[greenhouse.id]
            val history = histories[greenhouse.id].orEmpty()
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = AgroSurface)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(greenhouse.name, style = MaterialTheme.typography.titleMedium)
                    val stateLabel = when (status?.state) {
                        "ONLINE" -> "متصل و دارای داده تازه"
                        "STALE" -> "داده قدیمی؛ ارتباط نیازمند بررسی"
                        "SIMULATED" -> "داده آزمایشی"
                        "NO_DATA" -> "هنوز داده‌ای دریافت نشده"
                        "ERROR" -> "خطا در دریافت وضعیت"
                        else -> "وضعیت هنوز دریافت نشده"
                    }
                    Text(stateLabel, color = if (status?.state == "ONLINE") AgroPrimary else AgroWarning)
                    if (status?.temperature != null && status.humidity != null) {
                        Text("دما: ${status.temperature} °C")
                        Text("رطوبت نسبی: ${status.humidity} %")
                        status.measuredAt?.let { Text("زمان اندازه‌گیری: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))}") }
                        status.probeTemperature?.let { Text("دمای پروب (محلول/بستر): $it °C") }
                        status.batteryV?.let { Text("باتری نود: $it ولت") }
                        status.gatewayEui?.let { Text("گیت‌وی: $it" + (status.rssi?.let { r -> " • قدرت سیگنال: $r dBm" } ?: ""), color = AgroMuted, style = MaterialTheme.typography.bodySmall) }
                    }
                    status?.alerts?.forEach { alert ->
                        Text("هشدار: " + when (alert) {
                            "TEMPERATURE_TOO_LOW" -> "دمای کمتر از حد تنظیم‌شده"
                            "TEMPERATURE_TOO_HIGH" -> "دمای بیشتر از حد تنظیم‌شده"
                            "HUMIDITY_TOO_LOW" -> "رطوبت کمتر از حد تنظیم‌شده"
                            "HUMIDITY_TOO_HIGH" -> "رطوبت بیشتر از حد تنظیم‌شده"
                            "SENSOR_STALE" -> "داده سنسور قدیمی است؛ گیت‌وی و نود را بررسی کنید"
                            "NO_SENSOR_DATA" -> "هنوز هیچ فریمی از سنسور دریافت نشده است"
                            "BATTERY_LOW" -> "باتری سنسور ضعیف است"
                            else -> alert
                        }, color = AgroError)
                    }
                    status?.error?.let { Text(it, color = AgroError) }
                    if (history.isNotEmpty()) {
                        Text("تاریخچه ${history.size} اندازه‌گیری اخیر", style = MaterialTheme.typography.titleSmall)
                        SensorHistoryChart("دما (°C)", history, { it.temperature }, AgroWarning)
                        SensorHistoryChart("رطوبت نسبی (%)", history, { it.humidity }, AgroPrimary)
                        val first = history.first().measuredAt
                        val last = history.last().measuredAt
                        Text("بازه: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(first))} تا ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last))}",
                            color = AgroMuted, style = MaterialTheme.typography.bodySmall)
                    } else if (status?.state == "NO_DATA") {
                        Text("برای رسم نمودار هنوز اندازه‌گیری ثبت نشده است.", color = AgroMuted)
                    }
                    DeviceRegistrationForm(greenhouse, token, onRegistered = { refresh() })
                    ManualReadingForm(greenhouse, token, onUploaded = { refresh() })
                }
            }
        }
    }
}



@Composable
private fun DeviceRegistrationForm(greenhouse: GreenhouseEntity, token: String?, onRegistered: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var devEui by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var decoder by remember { mutableStateOf("AUTO") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (!expanded) {
        OutlinedButton(onClick = { expanded = true }) { Text("اتصال سنسور LoRaWAN (Panther X2)") }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("ثبت نود سنسور EU868 برای این گلخانه", style = MaterialTheme.typography.titleSmall)
        Text("DevEUI روی برچسب نود است (۱۶ رقم هگز). کلیدهای OTAA فقط داخل ChirpStack وارد می‌شوند، نه در اپ.",
            color = AgroMuted, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(value = devEui, onValueChange = { devEui = it.trim().uppercase(); status = "" },
            label = { Text("DevEUI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = name, onValueChange = { name = it; status = "" },
            label = { Text("نام سنسور (اختیاری)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("AUTO" to "خودکار", "DRAGINO_LHT65" to "LHT65", "CAYENNE_LPP" to "Cayenne").forEach { (value, label) ->
                FilterChip(selected = decoder == value, onClick = { decoder = value }, label = { Text(label) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(enabled = !busy, modifier = Modifier.weight(1f), onClick = {
                if (!devEui.matches(Regex("[0-9A-F]{16}"))) { status = "DevEUI باید دقیقاً ۱۶ رقم هگز باشد."; return@Button }
                if (token.isNullOrBlank()) { status = "ابتدا وارد حساب شوید."; return@Button }
                busy = true; status = "در حال ثبت…"
                scope.launch {
                    status = withContext(Dispatchers.IO) {
                        registerSensorDevice(ServerConfig.baseUrl(context), token, greenhouse.id, devEui, name, decoder)
                    }
                    busy = false
                    if (status.startsWith("ثبت شد")) { devEui = ""; name = ""; onRegistered() }
                }
            }) { Text(if (busy) "در حال ثبت…" else "ثبت نود") }
            OutlinedButton(onClick = { expanded = false; status = "" }, modifier = Modifier.weight(1f)) { Text("بستن") }
        }
        if (status.isNotEmpty()) Text(status, color = AgroWarning, style = MaterialTheme.typography.bodySmall)
    }
}

private fun registerSensorDevice(base: String, token: String, greenhouseId: String, devEui: String, name: String, decoder: String): String {
    val url = ServerConfig.endpoint(base, "/v1/sensors/devices")
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"; instanceFollowRedirects = false; connectTimeout = 10_000; readTimeout = 15_000
        doOutput = true
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Content-Type", "application/json"); ServerConfig.applyExtraHeaders(this, url)
    }
    return try {
        val body = JSONObject()
            .put("devEui", devEui).put("greenhouseId", greenhouseId)
            .put("sensorId", "lora-" + devEui.takeLast(6).lowercase())
            .put("decoder", decoder).put("name", name).toString()
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        if (code in 200..299) "ثبت شد؛ حالا نود را روشن کنید تا اولین فریم از Panther X2 برسد."
        else "ثبت ناموفق بود (HTTP $code)؛ اتصال سرور و حساب را بررسی کنید."
    } catch (e: Exception) {
        "ثبت ناموفق بود؛ اتصال سرور را بررسی کنید."
    } finally { connection.disconnect() }
}

@Composable
private fun ManualReadingForm(
    greenhouse: GreenhouseEntity,
    token: String?,
    onUploaded: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    var temperature by remember { mutableStateOf("") }
    var humidity by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    if (!expanded) {
        OutlinedButton(onClick = { expanded = true }) { Text("ثبت قرائت دستی (بدون گیت‌وی)") }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("قرائت دستی دما و رطوبت", style = MaterialTheme.typography.titleSmall)
        Text(
            "این مقدار به‌عنوان اندازه‌گیری دستی (MANUAL) روی سرور ثبت می‌شود و پس از ثبت، نمودار همین گلخانه به‌روز می‌شود.",
            color = AgroMuted,
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedTextField(
            value = temperature,
            onValueChange = { temperature = it; status = "" },
            label = { Text("دما (°C)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = humidity,
            onValueChange = { humidity = it; status = "" },
            label = { Text("رطوبت نسبی (٪)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy,
                onClick = {
                    val validation = ManualReadingValidation.parse(temperature, humidity)
                    if (!validation.isValid) {
                        status = validation.errors.joinToString("\n")
                        return@Button
                    }
                    busy = true
                    status = "در حال ارسال…"
                    scope.launch {
                        val outcome = SensorReadingsApi.submit(
                            context = context,
                            token = token,
                            greenhouseId = greenhouse.id,
                            temperatureC = validation.temperatureC!!,
                            humidityPct = validation.humidityPct!!
                        )
                        status = outcome.message
                        if (outcome.ok) {
                            temperature = ""
                            humidity = ""
                            onUploaded()
                        }
                        busy = false
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text(if (busy) "در حال ارسال…" else "ثبت قرائت") }
            OutlinedButton(
                onClick = { expanded = false; status = "" },
                modifier = Modifier.weight(1f)
            ) { Text("بستن") }
        }
        if (status.isNotEmpty()) Text(status, color = AgroWarning, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SensorHistoryChart(title: String, points: List<SensorHistoryPoint>, value: (SensorHistoryPoint) -> Double, lineColor: Color) {
    val values = points.map(value).filter { it.isFinite() }
    Text(title, style = MaterialTheme.typography.bodyMedium)
    if (values.isEmpty()) { Text("داده معتبر برای نمودار وجود ندارد.", color = AgroMuted); return }
    val minValue = values.minOrNull() ?: 0.0
    val maxValue = values.maxOrNull() ?: 1.0
    val range = (maxValue - minValue).takeIf { it > 0.000001 } ?: 1.0
    Text("کمینه: ${"%.1f".format(minValue)} • بیشینه: ${"%.1f".format(maxValue)}", color = AgroMuted, style = MaterialTheme.typography.bodySmall)
    Canvas(Modifier.fillMaxWidth().height(112.dp)) {
        val left = 8.dp.toPx(); val right = size.width - 8.dp.toPx()
        val top = 8.dp.toPx(); val bottom = size.height - 8.dp.toPx()
        for (i in 0..2) {
            val y = top + (bottom - top) * i / 2f
            drawLine(AgroOutline, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
        }
        val valid = points.filter { value(it).isFinite() }
        if (valid.size == 1) {
            val y = bottom - ((value(valid.first()) - minValue) / range).toFloat() * (bottom - top)
            drawCircle(lineColor, radius = 4.dp.toPx(), center = Offset((left + right) / 2f, y))
        } else if (valid.size > 1) {
            val path = Path()
            valid.forEachIndexed { index, point ->
                val x = left + (right - left) * index / (valid.size - 1).toFloat()
                val y = bottom - ((value(point) - minValue) / range).toFloat() * (bottom - top)
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, lineColor, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round))
            val lastY = bottom - ((value(valid.last()) - minValue) / range).toFloat() * (bottom - top)
            drawCircle(lineColor, radius = 4.dp.toPx(), center = Offset(right, lastY))
        }
    }
}

private fun fetchGreenhouseSensorStatus(base: String, token: String, greenhouseId: String): GreenhouseSensorStatus {
    val encodedId = java.net.URLEncoder.encode(greenhouseId, "UTF-8")
    val url = ServerConfig.endpoint(base, "/v1/sensors/greenhouses/$encodedId/status")
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"; instanceFollowRedirects = false; connectTimeout = 10_000; readTimeout = 15_000
        setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Accept", "application/json"); ServerConfig.applyExtraHeaders(this, url)
    }
    try {
        val code = connection.responseCode
        val body = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code == 401) throw SecurityException("نشست کاربری منقضی شده است؛ دوباره وارد شوید.")
        if (code !in 200..299) throw java.io.IOException("سرور وضعیت HTTP $code برگرداند.")
        val json = JSONObject(body); val alertsJson = json.optJSONArray("alerts")
        val alerts = (0 until (alertsJson?.length() ?: 0)).map { alertsJson!!.optString(it) }
        fun optNum(key: String): Double? =
            if (json.has(key) && !json.isNull(key)) json.optDouble(key).takeIf { it.isFinite() } else null
        return GreenhouseSensorStatus(greenhouseId, json.optString("status", "NO_DATA"),
            optNum("temperatureC"), optNum("relativeHumidityPct"),
            if (json.has("measuredAtEpochMillis") && !json.isNull("measuredAtEpochMillis")) json.optLong("measuredAtEpochMillis") else null, alerts,
            probeTemperature = optNum("probeTemperatureC"), batteryV = optNum("batteryV"),
            gatewayEui = json.optString("gatewayEui").takeIf { it.isNotBlank() && it != "null" },
            rssi = optNum("rssi"))
    } finally { connection.disconnect() }
}

private fun fetchGreenhouseSensorHistory(base: String, token: String, greenhouseId: String): List<SensorHistoryPoint> {
    val encodedId = java.net.URLEncoder.encode(greenhouseId, "UTF-8")
    val url = ServerConfig.endpoint(base, "/v1/sensors/greenhouses/$encodedId/readings?limit=48")
    val connection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"; instanceFollowRedirects = false; connectTimeout = 10_000; readTimeout = 15_000
        setRequestProperty("Authorization", "Bearer $token"); setRequestProperty("Accept", "application/json"); ServerConfig.applyExtraHeaders(this, url)
    }
    try {
        val code = connection.responseCode
        val body = (if (code in 200..299) connection.inputStream else connection.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code == 401) throw SecurityException("نشست کاربری منقضی شده است؛ دوباره وارد شوید.")
        if (code !in 200..299) throw java.io.IOException("سرور تاریخچه HTTP $code برگرداند.")
        val rows = JSONObject(body).optJSONArray("readings") ?: return emptyList()
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            if (row.isNull("temperatureC") || row.isNull("relativeHumidityPct")) return@mapNotNull null
            val temp = row.optDouble("temperatureC", Double.NaN); val humidity = row.optDouble("relativeHumidityPct", Double.NaN)
            if (!temp.isFinite() || !humidity.isFinite()) return@mapNotNull null
            SensorHistoryPoint(row.optLong("measuredAtEpochMillis"), temp, humidity)
        }.sortedBy { it.measuredAt }
    } finally { connection.disconnect() }
}
