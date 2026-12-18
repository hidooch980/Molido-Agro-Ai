package com.molido.agroai

import com.molido.agroai.domain.ManualReadingValidation

internal fun String.localizedDoubleOrNull(): Double? = ManualReadingValidation.number(this)?.takeIf { it.isFinite() }

internal fun String.localizedIntOrNull(): Int? = trim().map { character ->
    when (character) {
        in '۰'..'۹' -> '0' + (character - '۰')
        in '٠'..'٩' -> '0' + (character - '٠')
        else -> character
    }
}.joinToString("").toIntOrNull()
