package com.molido.agroai.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class WeatherLocation(
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val region: String = "",
) {
    val displayName: String
        get() = if (region.isNotBlank()) "$name، $region" else name
}

data class DailyForecast(
    val dateIso: String,
    val weatherCode: Int,
    val minTempC: Double,
    val maxTempC: Double,
    val precipitationProbabilityMax: Int? = null,
)

enum class WeatherAlertKind {
    FROST,
    EXTREME_HEAT,
    HIGH_WIND,
}

data class GreenhouseWeatherAlert(
    val kind: WeatherAlertKind,
    val title: String,
    val advice: String,
)

data class WeatherSnapshot(
    val location: WeatherLocation,
    val temperatureC: Double,
    val humidityPercent: Int,
    val windSpeedKmh: Double,
    val weatherCode: Int,
    val daily: List<DailyForecast>,
    val fetchedAtEpochMillis: Long,
)

object GreenhouseWeatherEngine {
    const val FROST_THRESHOLD_C = 4.0
    const val EXTREME_HEAT_THRESHOLD_C = 38.0
    const val HIGH_WIND_THRESHOLD_KMH = 40.0

    val PRESET_LOCATIONS: List<WeatherLocation> = listOf(
        WeatherLocation("هیدوچ", 27.0014, 62.1211, "سیستان و بلوچستان"),
        WeatherLocation("جیرفت", 28.6781, 57.7406, "کرمان"),
        WeatherLocation("کرج", 35.8400, 50.9391, "البرز"),
        WeatherLocation("اصفهان", 32.6546, 51.6680, "اصفهان"),
        WeatherLocation("شیراز", 29.5918, 52.5837, "فارس"),
        WeatherLocation("مشهد", 36.2605, 59.6168, "خراسان رضوی"),
        WeatherLocation("تهران", 35.6892, 51.3890, "تهران"),
    )

    fun isValidCoordinates(latitude: Double, longitude: Double): Boolean {
        if (latitude.isNaN() || longitude.isNaN() || latitude.isInfinite() || longitude.isInfinite()) {
            return false
        }
        return latitude in -90.0..90.0 && longitude in -180.0..180.0
    }

    fun wmoDescriptionFa(code: Int): String = when (code) {
        0 -> "آسمان صاف"
        1 -> "عمدتاً صاف"
        2 -> "نیمه‌ابری"
        3 -> "ابری"
        45, 48 -> "مه‌آلود"
        51, 53, 55 -> "نم‌نم باران"
        56, 57 -> "نم‌نم باران یخ‌زده"
        61 -> "باران خفیف"
        63 -> "باران متوسط"
        65 -> "باران شدید"
        66, 67 -> "باران یخ‌زده"
        71 -> "برف خفیف"
        73 -> "برف متوسط"
        75 -> "برف سنگین"
        77 -> "دانه‌های برف"
        80, 81, 82 -> "رگبار باران"
        85, 86 -> "رگبار برف"
        95 -> "رعدوبرق"
        96, 99 -> "رعدوبرق و تگرگ"
        else -> "وضعیت نامشخص"
    }

    fun computeAlerts(snapshot: WeatherSnapshot): List<GreenhouseWeatherAlert> {
        val alerts = mutableListOf<GreenhouseWeatherAlert>()
        val minTemp = minOf(
            snapshot.temperatureC,
            snapshot.daily.minOfOrNull { it.minTempC } ?: snapshot.temperatureC,
        )
        val maxTemp = maxOf(
            snapshot.temperatureC,
            snapshot.daily.maxOfOrNull { it.maxTempC } ?: snapshot.temperatureC,
        )

        if (minTemp <= FROST_THRESHOLD_C) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.FROST,
                title = "هشدار سرمازدگی",
                advice = "کمینه دما به ${formatNumber(minTemp)}°C می‌رسد؛ گرمایش و درزگیری گلخانه را بررسی کنید.",
            )
        }
        if (maxTemp >= EXTREME_HEAT_THRESHOLD_C) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.EXTREME_HEAT,
                title = "هشدار گرمای شدید — تهویه و سایه‌بان",
                advice = "بیشینه دما به ${formatNumber(maxTemp)}°C می‌رسد؛ تهویه، پد و فن و سایه‌بان را فعال کنید.",
            )
        }
        if (snapshot.windSpeedKmh >= HIGH_WIND_THRESHOLD_KMH) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.HIGH_WIND,
                title = "هشدار باد شدید — بررسی پوشش گلخانه",
                advice = "سرعت باد ${formatNumber(snapshot.windSpeedKmh)} کم/س است؛ پوشش و دریچه‌های گلخانه را مهار کنید.",
            )
        }
        return alerts
    }

    fun parseForecastJson(
        jsonText: String,
        location: WeatherLocation,
        fetchedAtEpochMillis: Long,
    ): WeatherSnapshot {
        val root = JSONObject(jsonText)
        val current = root.getJSONObject("current")
        val temp = current.getDouble("temperature_2m")
        val humidity = current.optDouble("relative_humidity_2m", 0.0).roundToInt().coerceIn(0, 100)
        val wind = current.optDouble("wind_speed_10m", 0.0).coerceAtLeast(0.0)
        val weatherCode = current.optInt("weather_code", -1)

        val dailyList = mutableListOf<DailyForecast>()
        val daily = root.optJSONObject("daily")
        if (daily != null) {
            val times = daily.optJSONArray("time") ?: JSONArray()
            val codes = daily.optJSONArray("weather_code") ?: JSONArray()
            val maxTemps = daily.optJSONArray("temperature_2m_max") ?: JSONArray()
            val minTemps = daily.optJSONArray("temperature_2m_min") ?: JSONArray()
            val precip = daily.optJSONArray("precipitation_probability_max")
            val count = minOf(times.length(), maxTemps.length(), minTemps.length())
            for (i in 0 until count) {
                val dateIso = times.optString(i, "")
                val dCode = if (i < codes.length() && !codes.isNull(i)) codes.optInt(i, -1) else -1
                val dMax = maxTemps.getDouble(i)
                val dMin = minTemps.getDouble(i)
                val dPrecip = if (precip != null && i < precip.length() && !precip.isNull(i)) {
                    precip.optInt(i).coerceIn(0, 100)
                } else {
                    null
                }
                dailyList += DailyForecast(
                    dateIso = dateIso,
                    weatherCode = dCode,
                    minTempC = dMin,
                    maxTempC = dMax,
                    precipitationProbabilityMax = dPrecip,
                )
            }
        }

        return WeatherSnapshot(
            location = location,
            temperatureC = temp,
            humidityPercent = humidity,
            windSpeedKmh = wind,
            weatherCode = weatherCode,
            daily = dailyList,
            fetchedAtEpochMillis = fetchedAtEpochMillis,
        )
    }

    fun parseGeocodingJson(jsonText: String): List<WeatherLocation> {
        val root = JSONObject(jsonText)
        val results = root.optJSONArray("results") ?: return emptyList()
        val list = mutableListOf<WeatherLocation>()
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val name = item.optString("name", "").trim()
            if (name.isEmpty()) continue
            val lat = item.optDouble("latitude", Double.NaN)
            val lon = item.optDouble("longitude", Double.NaN)
            if (!isValidCoordinates(lat, lon)) continue
            val admin1 = item.optString("admin1", "").trim()
            val country = item.optString("country", "").trim()
            val region = listOf(admin1, country)
                .filter { it.isNotBlank() && !it.equals(name, ignoreCase = true) }
                .joinToString("، ")
            list += WeatherLocation(
                name = name,
                latitude = lat,
                longitude = lon,
                region = region,
            )
        }
        return list
    }

    fun buildForecastUrl(location: WeatherLocation): String {
        val lat = String.format(Locale.US, "%.4f", location.latitude)
        val lon = String.format(Locale.US, "%.4f", location.longitude)
        return "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=3"
    }

    fun buildGeocodingUrl(query: String): String {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=6&language=fa&format=json"
    }

    fun formatNumber(value: Double): String {
        val rounded = (value * 10.0).roundToInt() / 10.0
        return if (abs(rounded - rounded.roundToInt()) < 0.05) {
            rounded.roundToInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
    }

    fun dayLabelFa(index: Int, dateIso: String): String = when (index) {
        0 -> "امروز"
        1 -> "فردا"
        2 -> "پس‌فردا"
        else -> dateIso.takeLast(5).replace('-', '/')
    }

    fun formatUpdatedAt(epochMillis: Long): String {
        if (epochMillis <= 0L) return ""
        return SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(Date(epochMillis))
    }
}

object GreenhouseWeatherStore {
    private const val PREFS_NAME = "molido_greenhouse_weather"
    private const val KEY_LOC_NAME = "loc_name"
    private const val KEY_LOC_REGION = "loc_region"
    private const val KEY_LOC_LAT = "loc_lat"
    private const val KEY_LOC_LON = "loc_lon"
    private const val KEY_CACHED_JSON = "cached_json"
    private const val KEY_CACHED_AT = "cached_at"
    private const val CONNECT_TIMEOUT_MS = 8_000
    private const val READ_TIMEOUT_MS = 8_000
    const val CACHE_TTL_MS = 30L * 60L * 1000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun savedLocation(context: Context): WeatherLocation? {
        val p = prefs(context)
        val name = p.getString(KEY_LOC_NAME, null)?.trim().orEmpty()
        if (name.isEmpty()) return null
        val lat = p.getString(KEY_LOC_LAT, null)?.toDoubleOrNull() ?: return null
        val lon = p.getString(KEY_LOC_LON, null)?.toDoubleOrNull() ?: return null
        if (!GreenhouseWeatherEngine.isValidCoordinates(lat, lon)) return null
        val region = p.getString(KEY_LOC_REGION, "").orEmpty()
        return WeatherLocation(name = name, latitude = lat, longitude = lon, region = region)
    }

    fun saveLocation(context: Context, location: WeatherLocation) {
        val existing = savedLocation(context)
        val changed = existing == null ||
            abs(existing.latitude - location.latitude) > 0.0005 ||
            abs(existing.longitude - location.longitude) > 0.0005 ||
            existing.name != location.name
        val editor = prefs(context).edit()
            .putString(KEY_LOC_NAME, location.name.trim())
            .putString(KEY_LOC_REGION, location.region.trim())
            .putString(KEY_LOC_LAT, String.format(Locale.US, "%.5f", location.latitude))
            .putString(KEY_LOC_LON, String.format(Locale.US, "%.5f", location.longitude))
        if (changed) {
            editor.remove(KEY_CACHED_JSON).remove(KEY_CACHED_AT)
        }
        editor.apply()
    }

    fun cachedSnapshot(context: Context): WeatherSnapshot? {
        val loc = savedLocation(context) ?: return null
        val p = prefs(context)
        val json = p.getString(KEY_CACHED_JSON, null) ?: return null
        val fetchedAt = p.getLong(KEY_CACHED_AT, 0L)
        return try {
            GreenhouseWeatherEngine.parseForecastJson(json, loc, fetchedAt)
        } catch (_: Exception) {
            null
        }
    }

    fun isCacheStale(snapshot: WeatherSnapshot?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (snapshot == null) return true
        return (nowMillis - snapshot.fetchedAtEpochMillis) >= CACHE_TTL_MS
    }

    fun searchLocations(query: String): Result<List<WeatherLocation>> {
        val clean = query.trim()
        if (clean.length < 2) {
            return Result.failure(IllegalArgumentException("حداقل ۲ حرف از نام شهر را وارد کنید."))
        }
        return try {
            val body = httpGet(GreenhouseWeatherEngine.buildGeocodingUrl(clean))
            Result.success(GreenhouseWeatherEngine.parseGeocodingJson(body))
        } catch (e: Exception) {
            Result.failure(RuntimeException(e.message ?: "جستجوی لوکیشن ناموفق بود."))
        }
    }

    fun fetchAndCacheWeather(context: Context, location: WeatherLocation): Result<WeatherSnapshot> {
        return try {
            val body = httpGet(GreenhouseWeatherEngine.buildForecastUrl(location))
            val now = System.currentTimeMillis()
            val snapshot = GreenhouseWeatherEngine.parseForecastJson(body, location, now)
            prefs(context).edit()
                .putString(KEY_CACHED_JSON, body)
                .putLong(KEY_CACHED_AT, now)
                .apply()
            Result.success(snapshot)
        } catch (e: Exception) {
            Result.failure(RuntimeException(e.message ?: "دریافت آب‌وهوا ناموفق بود."))
        }
    }

    private fun httpGet(urlString: String): String {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "MolidoAgroAI-Android")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.let {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).use { br -> br.readText() }
            }.orEmpty()
            if (code !in 200..299) {
                throw RuntimeException(
                    if (code == 429) "محدودیت موقت سرویس آب‌وهوا؛ کمی بعد دوباره تلاش کنید."
                    else "خطای سرویس آب‌وهوا (کد $code)"
                )
            }
            text
        } finally {
            conn.disconnect()
        }
    }
}
