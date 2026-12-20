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
        assertEquals("هشدار سرمازدگی", frostAlerts[0].title)

        val heatAndWind = mild.copy(
            temperatureC = 39.5,
            windSpeedKmh = 42.0,
            daily = listOf(DailyForecast("2026-12-20", 0, 24.0, 41.0, 0)),
        )
        val combined = GreenhouseWeatherEngine.computeAlerts(heatAndWind)
        assertEquals(2, combined.size)
        assertTrue(combined.any { it.kind == WeatherAlertKind.EXTREME_HEAT && it.title.contains("هشدار گرمای شدید") })
        assertTrue(combined.any { it.kind == WeatherAlertKind.HIGH_WIND && it.title.contains("هشدار باد شدید") })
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
}
