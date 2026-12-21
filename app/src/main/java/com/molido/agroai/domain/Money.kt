package com.molido.agroai.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Money in Molido Agro AI is integer rials (Wave 1, 1.2.0) — never Double.
 *
 * Parsing accepts Persian/Arabic digits and separators via [LocalizedNumbers.normalize];
 * a fractional input is rounded half-up to the nearest rial so legacy typed values keep
 * working, and out-of-range values are rejected instead of silently overflowing.
 */
fun parseLocalizedRials(raw: String?): Long? {
    if (raw.isNullOrBlank()) return null
    val normalized = LocalizedNumbers.normalize(raw)
    if (normalized.isEmpty() || normalized.count { it == '.' } > 1) return null
    val decimal = try {
        BigDecimal(normalized)
    } catch (_: NumberFormatException) {
        return null
    }
    return try {
        decimal.setScale(0, RoundingMode.HALF_UP).longValueExact()
    } catch (_: ArithmeticException) {
        null
    }
}

/** Persian-grouped display of an integer-rial amount, e.g. ۴٬۵۰۰٬۰۰۰. */
fun formatRials(value: Long): String = String.format(Locale("fa", "IR"), "%,d", value)
