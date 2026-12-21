package com.molido.agroai

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Air
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.FarmActivityEntity
import com.molido.agroai.data.GreenhouseEntity
import com.molido.agroai.data.GreenhouseWeatherAlert
import com.molido.agroai.data.GreenhouseWeatherEngine
import com.molido.agroai.data.GreenhouseWeatherStore
import com.molido.agroai.data.WeatherAlertKind
import com.molido.agroai.data.WeatherSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun GreenhouseWeatherCard(
    context: Context,
    revision: Int = 0,
    greenhouses: List<GreenhouseEntity> = emptyList(),
    activities: List<FarmActivityEntity> = emptyList(),
    onWeatherChanged: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    // Weather is Hidoch only: no location picker, no other cities.
    val location = GreenhouseWeatherEngine.DEFAULT_LOCATION
    var snapshot by remember { mutableStateOf<WeatherSnapshot?>(null) }
    var loading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }

    fun refreshWeather() {
        scope.launch {
            loading = true
            statusMessage = ""
            val res = withContext(Dispatchers.IO) {
                GreenhouseWeatherStore.fetchAndCacheWeather(context, location)
            }
            loading = false
            res.onSuccess { fresh ->
                snapshot = fresh
                statusMessage = ""
                onWeatherChanged()
            }.onFailure { err ->
                statusMessage = err.message ?: "اتصال اینترنت برقرار نیست؛ آخرین وضعیت ذخیره شده نمایش داده می‌شود."
            }
        }
    }

    LaunchedEffect(revision) {
        // Migrates any previously saved non-Hidoch location and clears its cache.
        val cached = withContext(Dispatchers.IO) {
            GreenhouseWeatherStore.savedLocation(context)
            GreenhouseWeatherStore.cachedSnapshot(context)
        }
        snapshot = cached
        if (GreenhouseWeatherStore.isCacheStale(cached)) {
            refreshWeather()
        }
    }

    val activeLocation = location
    val activeSnapshot = snapshot
    val alerts = remember(activeSnapshot) {
        activeSnapshot?.let { GreenhouseWeatherEngine.computeAlerts(it) }.orEmpty()
    }
    val recommendations = remember(activeSnapshot, greenhouses, activities) {
        GreenhouseWeatherEngine.computeSmartRecommendations(activeSnapshot, greenhouses, activities)
    }
    val allAdvisories = remember(alerts, recommendations) { alerts + recommendations }

    AgroCard(
        modifier = modifier,
        borderColor = if (alerts.isNotEmpty()) AgroWarning else AgroOutline,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(AgroPrimaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = weatherIconForCode(activeSnapshot?.weatherCode ?: 0),
                        contentDescription = null,
                        tint = AgroPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "آب‌وهوای هیدوچ",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AgroOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.LocationOn,
                                contentDescription = null,
                                tint = AgroPrimary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = activeLocation.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = AgroMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { if (!loading) refreshWeather() },
                        enabled = !loading,
                    ) {
                        if (loading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = AgroPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "بروزرسانی آب‌وهوا",
                                tint = AgroPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
            }
        }

        if (activeSnapshot == null) {
            Text(
                text = if (loading) "در حال دریافت آب‌وهوای زنده هیدوچ..." else "هنوز اطلاعات آب‌وهوا ذخیره نشده است؛ روی دکمه بروزرسانی بزنید.",
                style = MaterialTheme.typography.bodySmall,
                color = AgroMuted,
            )
            if (recommendations.isNotEmpty()) {
                Text(
                    text = "پیشنهادهای هوشمند گلخانه",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AgroOnSurface,
                )
                recommendations.forEach { tip -> WeatherAlertBanner(tip) }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "${GreenhouseWeatherEngine.formatNumber(activeSnapshot.temperatureC)}°C",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = AgroPrimary,
                    )
                    Text(
                        text = GreenhouseWeatherEngine.wmoDescriptionFa(activeSnapshot.weatherCode),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = AgroOnSurface,
                    )
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WeatherMetricPill(
                        icon = Icons.Rounded.WaterDrop,
                        label = "رطوبت ${GreenhouseWeatherEngine.formatNumber(activeSnapshot.humidityPercent.toDouble())}٪",
                    )
                    WeatherMetricPill(
                        icon = Icons.Rounded.Air,
                        label = "باد ${GreenhouseWeatherEngine.formatNumber(activeSnapshot.windSpeedKmh)} کم/س",
                    )
                }
            }

            if (allAdvisories.isNotEmpty()) {
                Text(
                    text = "هشدارها و پیشنهادهای هوشمند گلخانه",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AgroOnSurface,
                )
                allAdvisories.forEach { alert ->
                    WeatherAlertBanner(alert)
                }
            }

            if (activeSnapshot.daily.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    activeSnapshot.daily.take(3).forEachIndexed { idx, day ->
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = AgroSurfaceVariant,
                            border = BorderStroke(1.dp, AgroOutline),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = GreenhouseWeatherEngine.dayLabelFa(idx, day.dateIso),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = AgroOnSurface,
                                    maxLines = 1,
                                )
                                Text(
                                    text = GreenhouseWeatherEngine.wmoDescriptionFa(day.weatherCode),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AgroMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${GreenhouseWeatherEngine.formatNumber(day.maxTempC)}° / ${GreenhouseWeatherEngine.formatNumber(day.minTempC)}°",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AgroPrimary,
                                    maxLines = 1,
                                )
                                if (day.precipitationProbabilityMax != null && day.precipitationProbabilityMax > 0) {
                                    Text(
                                        text = "بارش ${GreenhouseWeatherEngine.formatNumber((day.precipitationProbabilityMax ?: 0).toDouble())}٪",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AgroMuted,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val updatedText = GreenhouseWeatherEngine.formatUpdatedAt(activeSnapshot.fetchedAtEpochMillis)
            if (updatedText.isNotBlank()) {
                Text(
                    text = "آخرین بروزرسانی: $updatedText",
                    style = MaterialTheme.typography.labelSmall,
                    color = AgroMuted,
                )
            }
        }

        if (statusMessage.isNotBlank()) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.labelSmall,
                color = AgroWarning,
            )
        }
    }

}

@Composable
private fun WeatherMetricPill(icon: ImageVector, label: String) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgroSurfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = AgroOnSurface,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun WeatherAlertBanner(alert: GreenhouseWeatherAlert) {
    val bg = when (alert.kind) {
        WeatherAlertKind.FROST, WeatherAlertKind.EXTREME_HEAT -> AgroErrorContainer
        WeatherAlertKind.COLD_WARNING, WeatherAlertKind.HIGH_WIND, WeatherAlertKind.IRRIGATION_REDUCE -> AgroWarningContainer
        WeatherAlertKind.IRRIGATION_HIGH, WeatherAlertKind.IRRIGATION_REMINDER, WeatherAlertKind.CULTIVATION_TIP -> AgroPrimaryContainer
    }
    val fg = when (alert.kind) {
        WeatherAlertKind.FROST, WeatherAlertKind.EXTREME_HEAT -> AgroError
        WeatherAlertKind.COLD_WARNING, WeatherAlertKind.HIGH_WIND, WeatherAlertKind.IRRIGATION_REDUCE -> AgroWarning
        WeatherAlertKind.IRRIGATION_HIGH, WeatherAlertKind.IRRIGATION_REMINDER, WeatherAlertKind.CULTIVATION_TIP -> AgroPrimary
    }
    val icon = when (alert.kind) {
        WeatherAlertKind.FROST, WeatherAlertKind.COLD_WARNING -> Icons.Rounded.AcUnit
        WeatherAlertKind.HIGH_WIND -> Icons.Rounded.Air
        WeatherAlertKind.IRRIGATION_HIGH, WeatherAlertKind.IRRIGATION_REDUCE, WeatherAlertKind.IRRIGATION_REMINDER -> Icons.Rounded.WaterDrop
        WeatherAlertKind.CULTIVATION_TIP -> Icons.Rounded.WbSunny
        WeatherAlertKind.EXTREME_HEAT -> Icons.Rounded.WarningAmber
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, fg.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(18.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = alert.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = fg,
                )
                Text(
                    text = alert.advice,
                    style = MaterialTheme.typography.labelSmall,
                    color = AgroOnSurface,
                )
            }
        }
    }
}

private fun weatherIconForCode(code: Int): ImageVector = when (code) {
    0, 1 -> Icons.Rounded.WbSunny
    2, 3, 45, 48 -> Icons.Rounded.Cloud
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Icons.Rounded.WaterDrop
    71, 73, 75, 77, 85, 86 -> Icons.Rounded.AcUnit
    95, 96, 99 -> Icons.Rounded.Thunderstorm
    else -> Icons.Rounded.WbSunny
}
