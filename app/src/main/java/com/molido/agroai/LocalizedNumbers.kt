package com.molido.agroai

import com.molido.agroai.domain.ManualReadingValidation

internal fun String.localizedDoubleOrNull(): Double? {
    val input = trim()
    val grouped = Regex("^[+-]?[0-9۰-۹٠-٩]{1,3}(٬[0-9۰-۹٠-٩]{3})+([٫.][0-9۰-۹٠-٩]+)?$")
    if ('٬' in input && !grouped.matches(input)) return null
    return ManualReadingValidation.number(input.replace("٬", ""))?.takeIf { it.isFinite() }
}

internal fun String.localizedIntOrNull(): Int? = trim().map { character ->
    when (character) {
        in '۰'..'۹' -> '0' + (character - '۰')
        in '٠'..'٩' -> '0' + (character - '٠')
        else -> character
    }
}.joinToString("").toIntOrNull()
