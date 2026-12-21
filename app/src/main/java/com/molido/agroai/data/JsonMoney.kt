package com.molido.agroai.data

import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Reads a money field from an API JSON object as integer rials (Wave 1, 1.2.0).
 * The server speaks Decimal JSON numbers/strings; converting through BigDecimal avoids
 * Double rounding, and a fractional legacy value rounds half-up to the nearest rial.
 */
fun JSONObject.optRials(key: String, fallback: Long = 0L): Long {
    if (!has(key) || isNull(key)) return fallback
    val raw = optString(key).trim()
    if (raw.isEmpty()) return fallback
    return try {
        BigDecimal(raw).setScale(0, RoundingMode.HALF_UP).longValueExact()
    } catch (_: RuntimeException) {
        fallback
    }
}
