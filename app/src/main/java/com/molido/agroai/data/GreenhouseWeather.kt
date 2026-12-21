package com.molido.agroai.data

import android.content.Context
import com.molido.agroai.domain.GreenhouseCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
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
    COLD_WARNING,
    EXTREME_HEAT,
    HIGH_WIND,
    IRRIGATION_HIGH,
    IRRIGATION_REDUCE,
    IRRIGATION_REMINDER,
    CULTIVATION_TIP,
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
    const val COLD_WARNING_THRESHOLD_C = 6.0
    const val EXTREME_HEAT_THRESHOLD_C = 36.0
    const val HIGH_WIND_THRESHOLD_KMH = 35.0
    const val IRRIGATION_HEAT_THRESHOLD_C = 32.0
    const val IRRIGATION_DRY_HUMIDITY = 35
    const val IRRIGATION_WET_HUMIDITY = 80
    const val IRRIGATION_RAIN_PROB = 60
    const val IRRIGATION_REMINDER_HOURS = 24L

    val DEFAULT_LOCATION = WeatherLocation("هیدوچ", 27.0017, 62.1181, "سیستان و بلوچستان")

    /** Weather is fixed to Hidoch only (Elijah, 2026-12-21): no other cities, no picker. */
    val LOCATION: WeatherLocation = DEFAULT_LOCATION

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
        val maxPrecip = snapshot.daily.mapNotNull { it.precipitationProbabilityMax }.maxOrNull() ?: 0

        if (minTemp <= FROST_THRESHOLD_C) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.FROST,
                title = "اخطار سرمازدگی شدید",
                advice = "کمینه دما به ${formatNumber(minTemp)}°C می‌رسد؛ بخاری و پوشش شبانه گلخانه را آماده کنید.",
            )
        } else if (minTemp <= COLD_WARNING_THRESHOLD_C) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.COLD_WARNING,
                title = "اخطار سردی هوا",
                advice = "کمینه دما به ${formatNumber(minTemp)}°C می‌رسد؛ درزگیری و دمای شبانه سالن را کنترل کنید.",
            )
        }
        if (maxTemp >= EXTREME_HEAT_THRESHOLD_C) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.EXTREME_HEAT,
                title = "اخطار گرمای شدید — تهویه و سایه‌بان",
                advice = "بیشینه دما به ${formatNumber(maxTemp)}°C می‌رسد؛ تهویه، پد و فن و سایه‌بان را فعال کنید.",
            )
        }
        if (snapshot.temperatureC >= IRRIGATION_HEAT_THRESHOLD_C || snapshot.humidityPercent <= IRRIGATION_DRY_HUMIDITY) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.IRRIGATION_HIGH,
                title = "پیشنهاد و اخطار آبیاری",
                advice = "دما بالا یا هوا خشک است (رطوبت ${snapshot.humidityPercent}%)؛ نیاز آبی بالاست، نوبت آبیاری و مه‌پاش را بررسی کنید.",
            )
        } else if (snapshot.humidityPercent >= IRRIGATION_WET_HUMIDITY || maxPrecip >= IRRIGATION_RAIN_PROB) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.IRRIGATION_REDUCE,
                title = "اخطار رطوبت بالا و آبیاری",
                advice = "رطوبت هوا ${snapshot.humidityPercent}% است؛ آبیاری را کمتر و تهویه را بیشتر کنید تا از بیماری‌های قارچی پیشگیری شود.",
            )
        }
        if (snapshot.windSpeedKmh >= HIGH_WIND_THRESHOLD_KMH) {
            alerts += GreenhouseWeatherAlert(
                kind = WeatherAlertKind.HIGH_WIND,
                title = "اخطار باد شدید — بررسی پوشش گلخانه",
                advice = "سرعت باد ${formatNumber(snapshot.windSpeedKmh)} کم/س است؛ دریچه‌ها و پلاستیک گلخانه را بررسی و مهار کنید.",
            )
        }
        return alerts
    }

    fun computeSmartRecommendations(
        snapshot: WeatherSnapshot?,
        greenhouses: List<GreenhouseEntity>,
        activities: List<FarmActivityEntity>,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): List<GreenhouseWeatherAlert> {
        val tips = mutableListOf<GreenhouseWeatherAlert>()
        if (greenhouses.isNotEmpty()) {
            val cutoff = nowEpochMillis - IRRIGATION_REMINDER_HOURS * 3_600_000L
            val hasRecentIrrigation = activities.any {
                it.type.equals("IRRIGATION", ignoreCase = true) && it.occurredAtEpochMillis >= cutoff
            }
            if (!hasRecentIrrigation) {
                tips += GreenhouseWeatherAlert(
                    kind = WeatherAlertKind.IRRIGATION_REMINDER,
                    title = "یادآوری آبیاری گلخانه",
                    advice = "در ۲۴ ساعت گذشته عملیات آبیاری ثبت نشده است؛ وضعیت رطوبت بستر گلخانه‌ها را بررسی و در صورت انجام ثبت کنید.",
                )
            }
        }
        if (snapshot != null && greenhouses.isNotEmpty()) {
            val hasSoilless = greenhouses.any { GreenhouseCatalog.isSoilless(it.cultivationMethod) }
            val hasSoil = greenhouses.any { !GreenhouseCatalog.isSoilless(it.cultivationMethod) }
            if (hasSoilless && snapshot.temperatureC >= 28.0) {
                tips += GreenhouseWeatherAlert(
                    kind = WeatherAlertKind.CULTIVATION_TIP,
                    title = "پیشنهاد کشت هیدروپونیک / کوکوپیت",
                    advice = "به‌دلیل گرمای هوا (${formatNumber(snapshot.temperatureC)}°C)، مقدار EC، pH و دمای محلول غذایی را کنترل کنید.",
                )
            }
            if (hasSoil && (snapshot.temperatureC >= 30.0 || snapshot.humidityPercent <= IRRIGATION_DRY_HUMIDITY)) {
                tips += GreenhouseWeatherAlert(
                    kind = WeatherAlertKind.CULTIVATION_TIP,
                    title = "پیشنهاد کشت خاکی",
                    advice = "رطوبت عمق ریشه را بررسی کرده و نوبت آبیاری را ترجیحاً در ساعات خنک صبح یا عصر انجام دهید.",
                )
            }
            val crops = greenhouses.mapNotNull { it.primaryCrop.trim().takeIf(String::isNotBlank) }.distinct()
            val minTemp = minOf(snapshot.temperatureC, snapshot.daily.minOfOrNull { it.minTempC } ?: snapshot.temperatureC)
            val maxTemp = maxOf(snapshot.temperatureC, snapshot.daily.maxOfOrNull { it.maxTempC } ?: snapshot.temperatureC)
            if (crops.isNotEmpty() && (minTemp <= COLD_WARNING_THRESHOLD_C || maxTemp >= EXTREME_HEAT_THRESHOLD_C)) {
                tips += GreenhouseWeatherAlert(
                    kind = WeatherAlertKind.CULTIVATION_TIP,
                    title = "پیشنهاد مراقبت از محصول (${crops.take(2).joinToString("، ")})",
                    advice = "نوسان شدید دما می‌تواند به گل‌دهی و تشکیل میوه آسیب بزند؛ دمای شب و روز سالن را متعادل نگه دارید.",
                )
            }
        }
        return tips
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

    fun buildForecastUrl(location: WeatherLocation): String {
        val lat = String.format(Locale.US, "%.4f", location.latitude)
        val lon = String.format(Locale.US, "%.4f", location.longitude)
        return "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,relative_humidity_2m,wind_speed_10m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=auto&forecast_days=3"
    }

    fun formatNumber(value: Double): String {
        val rounded = (value * 10.0).roundToInt() / 10.0
        val latin = if (abs(rounded - rounded.roundToInt()) < 0.05) {
            rounded.roundToInt().toString()
        } else {
            String.format(Locale.US, "%.1f", rounded)
        }
        // Persian digits + decimal separator for the RTL UI.
        return latin.map { c ->
            when {
                c.isDigit() -> "۰۱۲۳۴۵۶۷۸۹"[c - '0']
                c == '.' -> '٫'
                c == '-' -> '−'
                else -> c
            }
        }.joinToString("")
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

    /**
     * Weather location is Hidoch only. Any previously saved non-Hidoch
     * location is migrated to Hidoch and its weather cache invalidated.
     */
    fun savedLocation(context: Context): WeatherLocation {
        val p = prefs(context)
        val name = p.getString(KEY_LOC_NAME, null)?.trim().orEmpty()
        val lat = p.getString(KEY_LOC_LAT, null)?.toDoubleOrNull()
        val lon = p.getString(KEY_LOC_LON, null)?.toDoubleOrNull()
        val d = GreenhouseWeatherEngine.DEFAULT_LOCATION
        val isHidoch = name == d.name && lat != null && lon != null &&
            abs(lat - d.latitude) <= 0.0005 && abs(lon - d.longitude) <= 0.0005
        if (!isHidoch) {
            p.edit()
                .putString(KEY_LOC_NAME, d.name)
                .putString(KEY_LOC_REGION, d.region)
                .putString(KEY_LOC_LAT, String.format(Locale.US, "%.5f", d.latitude))
                .putString(KEY_LOC_LON, String.format(Locale.US, "%.5f", d.longitude))
                .remove(KEY_CACHED_JSON)
                .remove(KEY_CACHED_AT)
                .apply()
        }
        return d
    }

    fun cachedSnapshot(context: Context): WeatherSnapshot? {
        val loc = savedLocation(context)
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

    fun fetchAndCacheWeather(context: Context, @Suppress("UNUSED_PARAMETER") requestedLocation: WeatherLocation = GreenhouseWeatherEngine.DEFAULT_LOCATION): Result<WeatherSnapshot> {
        // Hidoch only: ignore any other location a caller may pass.
        val location = GreenhouseWeatherEngine.DEFAULT_LOCATION
        savedLocation(context)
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
