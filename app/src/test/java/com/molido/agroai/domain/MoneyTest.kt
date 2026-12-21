package com.molido.agroai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {
    @Test
    fun parsesPersianDigitsAndThousandsSeparators() {
        assertEquals(4_500_000L, parseLocalizedRials("۴٬۵۰۰٬۰۰۰"))
        assertEquals(1_200_000L, parseLocalizedRials("۱,۲۰۰,۰۰۰"))
        assertEquals(250_000L, parseLocalizedRials("250000"))
    }

    @Test
    fun roundsFractionalRialsHalfUp() {
        assertEquals(101L, parseLocalizedRials("۱۰۰٫۵"))
        assertEquals(100L, parseLocalizedRials("100.4"))
    }

    @Test
    fun rejectsBlankGarbageAndOverflow() {
        assertNull(parseLocalizedRials(""))
        assertNull(parseLocalizedRials(null))
        assertNull(parseLocalizedRials("abc"))
        assertNull(parseLocalizedRials("99999999999999999999999999"))
    }

    @Test
    fun negativeAmountsParseForBalances() {
        assertEquals(-50_000L, parseLocalizedRials("-۵۰۰۰۰"))
    }
}
