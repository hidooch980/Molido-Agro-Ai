package com.molido.agroai.domain

/**
 * Parses numbers typed on Persian / Arabic keyboards.
 *
 * Accepts ASCII digits, Persian digits (۰-۹), Arabic-Indic digits (٠-٩), the Persian decimal
 * separator (٫), Arabic/Persian commas (، ,) and the Arabic thousands separator (٬), plus spaces.
 * A single comma followed by exactly three digits (e.g. "۱,۲۰۰") is treated as a thousands
 * separator; otherwise a comma is treated as a decimal separator (e.g. "۲۴,۵").
 */
object LocalizedNumbers {
    fun normalize(raw: String): String {
        val mapped = StringBuilder()
        for (ch in raw.trim()) {
            when {
                ch in '0'..'9' -> mapped.append(ch)
                ch in '\u06F0'..'\u06F9' -> mapped.append('0' + (ch - '\u06F0'))
                ch in '\u0660'..'\u0669' -> mapped.append('0' + (ch - '\u0660'))
                ch == '\u066B' -> mapped.append('.') // Persian decimal separator ٫
                ch == '.' -> mapped.append('.')
                ch == '\u066C' -> Unit // Arabic thousands separator ٬
                ch == ',' || ch == '\u060C' -> mapped.append(',')
                ch == '-' || ch == '\u2212' -> mapped.append('-')
                ch == '+' -> Unit
                ch.isWhitespace() || ch == '\u200C' || ch == '\u200F' || ch == '\u200E' || ch == '\u00A0' -> Unit
                else -> mapped.append(ch)
            }
        }
        var s = mapped.toString()
        if (s.contains(',')) {
            val body = s.removePrefix("-").removePrefix("+")
            val sign = if (s.startsWith("-")) "-" else ""
            val thousands = Regex("""\d{1,3}(,\d{3})+(\.\d+)?""")
            s = if (thousands.matches(body)) sign + body.replace(",", "") else s.replace(',', '.')
        }
        return s
    }

    fun parseDouble(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val n = normalize(raw)
        if (n.isEmpty() || n.count { it == '.' } > 1) return null
        return n.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    fun parseInt(raw: String?): Int? {
        val d = parseDouble(raw) ?: return null
        if (d != Math.floor(d) || d > Int.MAX_VALUE || d < Int.MIN_VALUE) return null
        return d.toInt()
    }
}

fun parseLocalizedDouble(raw: String?): Double? = LocalizedNumbers.parseDouble(raw)
fun parseLocalizedInt(raw: String?): Int? = LocalizedNumbers.parseInt(raw)
