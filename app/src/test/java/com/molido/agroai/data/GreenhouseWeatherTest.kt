package com.molido.agroai.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GreenhouseWeatherTest {

    private val hidooch = WeatherLocation("هیدوچ", 27.0014, 62.1211, "سیستان و بلوچستان")

    @Test
    fun mapsWmoWeatherCodesToPersianLabels() {
        assertEquals("آسمان صاف", GreenhouseWeatherEngine.wmoDescriptionFa(0))
        assertEquals("نیمه‌ابری", GreenhouseWeatherEngine.wmoDescriptionFa(2))
        assertEquals("مه‌آلود", GreenhouseWeatherEngine.wmoDescriptionFa(45))
        assertEquals("باران متوسط", GreenhouseWeatherEngine.wmoDescriptionFa(63))
        assertEquals("برف خفیف", GreenhouseWeatherEngine.wmoDescriptionFa(71))
        assertEquals("رعدوبرق", GreenhouseWeatherEngine.wmoDescriptionFa(95))
        assertEquals("وضعیت نامشخص", GreenhouseWeatherEngine.wmoDescriptionFa(999))
    }

    @Test
    fun computesGreenhouseAlertsForFrostHeatAndWindThresholds() {
        val mild = WeatherSnapshot(
            location = hidooch,
            temperatureC = 22.0,
            humidityPercent = 45,
            windSpeedKmh = 12.0,
            weatherCode = 0,
            daily = listOf(DailyForecast("2026-12-20", 0, 12.0, 27.0, 0)),
            fetchedAtEpochMillis = 1_700_000_000_000L,
        )
        assertTrue(GreenhouseWeatherEngine.computeAlerts(mild).isEmpty())

        val frostByDaily = mild.copy(
            daily = listOf(DailyForecast("2026-12-20", 1, 4.0, 16.0, 10)),
        )
        val frostAlerts = GreenhouseWeatherEngine.computeAlerts(frostByDaily)
        assertEquals(1, frostAlerts.size)
        assertEquals(WeatherAlertKind.FROST, frostAlerts[0].kind)
        assertTrue(frostAlerts[0].title.contains("سرمازدگی"))

        val heatAndWind = mild.copy(
            temperatureC = 39.5,
            windSpeedKmh = 42.0,
            daily = listOf(DailyForecast("2026-12-20", 0, 24.0, 41.0, 0)),
        )
        val combined = GreenhouseWeatherEngine.computeAlerts(heatAndWind)
        assertEquals(3, combined.size)
        assertTrue(combined.any { it.kind == WeatherAlertKind.EXTREME_HEAT && it.title.contains("گرمای شدید") })
        assertTrue(combined.any { it.kind == WeatherAlertKind.IRRIGATION_HIGH && it.title.contains("آبیاری") })
        assertTrue(combined.any { it.kind == WeatherAlertKind.HIGH_WIND && it.title.contains("باد شدید") })
    }

    @Test
    fun parsesOpenMeteoForecastJsonCleanly() {
        val json = """
            {
              "latitude": 27.0,
              "longitude": 62.125,
              "current": {
                "time": "2026-12-20T15:00",
                "temperature_2m": 25.4,
                "relative_humidity_2m": 38,
                "wind_speed_10m": 14.6,
                "weather_code": 2
              },
              "daily": {
                "time": ["2026-12-20", "2026-12-21", "2026-12-22"],
                "weather_code": [2, 0, 61],
                "temperature_2m_max": [27.1, 28.5, 24.0],
                "temperature_2m_min": [11.2, 12.0, 9.5],
                "precipitation_probability_max": [5, null, 65]
              }
            }
        """.trimIndent()

        val snap = GreenhouseWeatherEngine.parseForecastJson(json, hidooch, 1_766_230_000_000L)
        assertEquals(25.4, snap.temperatureC, 0.001)
        assertEquals(38, snap.humidityPercent)
        assertEquals(14.6, snap.windSpeedKmh, 0.001)
        assertEquals(2, snap.weatherCode)
        assertEquals(3, snap.daily.size)
        assertEquals("2026-12-20", snap.daily[0].dateIso)
        assertEquals(11.2, snap.daily[0].minTempC, 0.001)
        assertEquals(27.1, snap.daily[0].maxTempC, 0.001)
        assertEquals(5, snap.daily[0].precipitationProbabilityMax)
        assertNull(snap.daily[1].precipitationProbabilityMax)
        assertEquals(65, snap.daily[2].precipitationProbabilityMax)
    }

    @Test
    fun parsesOpenMeteoGeocodingJsonAndHandlesEmptyResults() {
        val json = """
            {
              "results": [
                {
                  "name": "جیرفت",
                  "latitude": 28.67806,
                  "longitude": 57.74056,
                  "admin1": "کرمان",
                  "country": "ایران"
                }
              ]
            }
        """.trimIndent()
        val parsed = GreenhouseWeatherEngine.parseGeocodingJson(json)
        assertEquals(1, parsed.size)
        assertEquals("جیرفت", parsed[0].name)
        assertEquals("کرمان، ایران", parsed[0].region)
        assertEquals("جیرفت، کرمان، ایران", parsed[0].displayName)
        assertEquals(28.67806, parsed[0].latitude, 0.0001)
        assertEquals(57.74056, parsed[0].longitude, 0.0001)

        assertTrue(GreenhouseWeatherEngine.parseGeocodingJson("{}").isEmpty())
    }

    @Test
    fun validatesCoordinatesAndBuildsLocaleSafeUrls() {
        assertTrue(GreenhouseWeatherEngine.isValidCoordinates(27.0014, 62.1211))
        assertFalse(GreenhouseWeatherEngine.isValidCoordinates(95.0, 50.0))
        assertFalse(GreenhouseWeatherEngine.isValidCoordinates(30.0, -181.0))
        assertFalse(GreenhouseWeatherEngine.isValidCoordinates(Double.NaN, 50.0))

        val url = GreenhouseWeatherEngine.buildForecastUrl(hidooch)
        assertTrue(url.contains("latitude=27.0014"))
        assertTrue(url.contains("longitude=62.1211"))
        assertTrue(url.contains("forecast_days=3"))
    }

    @Test
    fun defaultLocationIsHidoochAndSmartAdvisoriesWork() {
        assertEquals("هیدوچ", GreenhouseWeatherEngine.DEFAULT_LOCATION.name)
        assertEquals("سیستان و بلوچستان", GreenhouseWeatherEngine.DEFAULT_LOCATION.region)
        assertEquals(27.0017, GreenhouseWeatherEngine.DEFAULT_LOCATION.latitude, 0.001)
        assertEquals(62.1181, GreenhouseWeatherEngine.DEFAULT_LOCATION.longitude, 0.001)

        // Cold warning (5°C) + high humidity irrigation reduction
        val coldWet = WeatherSnapshot(
            location = GreenhouseWeatherEngine.DEFAULT_LOCATION,
            temperatureC = 12.0,
            humidityPercent = 85,
            windSpeedKmh = 10.0,
            weatherCode = 61,
            daily = listOf(DailyForecast("2026-12-21", 61, 5.0, 18.0, 70)),
            fetchedAtEpochMillis = 1000L,
        )
        val coldAlerts = GreenhouseWeatherEngine.computeAlerts(coldWet).map { it.kind }
        assertTrue(WeatherAlertKind.COLD_WARNING in coldAlerts)
        assertTrue(WeatherAlertKind.IRRIGATION_REDUCE in coldAlerts)

        // Hot & dry irrigation + cultivation-aware recommendations + 24h irrigation reminder
        val hotDry = WeatherSnapshot(
            location = GreenhouseWeatherEngine.DEFAULT_LOCATION,
            temperatureC = 34.0,
            humidityPercent = 25,
            windSpeedKmh = 38.0,
            weatherCode = 0,
            daily = listOf(DailyForecast("2026-07-01", 0, 22.0, 39.0, 0)),
            fetchedAtEpochMillis = 1000L,
        )
        val hotAlerts = GreenhouseWeatherEngine.computeAlerts(hotDry).map { it.kind }
        assertTrue(WeatherAlertKind.EXTREME_HEAT in hotAlerts)
        assertTrue(WeatherAlertKind.IRRIGATION_HIGH in hotAlerts)
        assertTrue(WeatherAlertKind.HIGH_WIND in hotAlerts)

        val greenhouses = listOf(
            GreenhouseEntity(
                id = "gh-1",
                name = "گلخانه هیدوچ",
                areaSquareMeters = 2000.0,
                location = "هیدوچ",
                cultivationMethod = "هیدروپونیک",
                primaryCrop = "گوجه‌فرنگی",
            )
        )
        val recs = GreenhouseWeatherEngine.computeSmartRecommendations(
            snapshot = hotDry,
            greenhouses = greenhouses,
            activities = emptyList(),
            nowEpochMillis = 100_000_000L,
        ).map { it.kind }
        assertTrue(WeatherAlertKind.IRRIGATION_REMINDER in recs)
        assertTrue(WeatherAlertKind.CULTIVATION_TIP in recs)
    }
}
