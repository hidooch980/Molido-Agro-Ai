package com.molido.agroai.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalizedNumbersAndGreenhouseValidationTest {
    @Test
    fun parsesPersianArabicAndAsciiDigits() {
        assertEquals(1200.0, parseLocalizedDouble("۱۲۰۰")!!, 0.0)
        assertEquals(1200.0, parseLocalizedDouble("١٢٠٠")!!, 0.0)
        assertEquals(1200.0, parseLocalizedDouble("1200")!!, 0.0)
        assertEquals(1200.0, parseLocalizedDouble(" ۱۲۰۰ ")!!, 0.0)
        assertEquals(24.5, parseLocalizedDouble("۲۴٫۵")!!, 0.0)
        assertEquals(24.5, parseLocalizedDouble("٢٤.٥")!!, 0.0)
        assertEquals(24.5, parseLocalizedDouble("۲۴,۵")!!, 0.0)
        assertEquals(24.5, parseLocalizedDouble("۲۴،۵")!!, 0.0)
    }

    @Test
    fun treatsThousandsSeparatorsCorrectly() {
        assertEquals(1200.0, parseLocalizedDouble("۱,۲۰۰")!!, 0.0)
        assertEquals(1200.0, parseLocalizedDouble("۱٬۲۰۰")!!, 0.0)
        assertEquals(12500.5, parseLocalizedDouble("12,500.5")!!, 0.0)
        assertEquals(1200000.0, parseLocalizedDouble("۱،۲۰۰،۰۰۰")!!, 0.0)
    }

    @Test
    fun rejectsInvalidNumbers() {
        assertNull(parseLocalizedDouble(""))
        assertNull(parseLocalizedDouble("abc"))
        assertNull(parseLocalizedDouble("۱۲a"))
        assertNull(parseLocalizedDouble(null))
        assertEquals(12, parseLocalizedInt("۱۲"))
        assertNull(parseLocalizedInt("۱۲٫۵"))
    }

    @Test
    fun greenhouseValidationAcceptsPersianAreaAndExplainsErrors() {
        val ok = GreenhouseFormValidation.validate("گلخانه هیدوچ", "۱۲۰۰")
        assertTrue(ok.errors.joinToString(), ok.isValid)
        assertEquals(1200.0, ok.areaSquareMeters!!, 0.0)

        // Areas outside the old silent 1000..5000 limit are now allowed
        assertTrue(GreenhouseFormValidation.validate("کوچک", "۵۰۰").isValid)
        assertTrue(GreenhouseFormValidation.validate("بزرگ", "8000").isValid)

        val empty = GreenhouseFormValidation.validate("", "")
        assertFalse(empty.isValid)
        assertEquals(2, empty.errors.size)

        val bad = GreenhouseFormValidation.validate("الف", "دوازده")
        assertFalse(bad.isValid)
        assertTrue(bad.errors.any { it.contains("عدد معتبر") })

        val dup = GreenhouseFormValidation.validate("الف", "۱۲۰۰", listOf("الف"))
        assertFalse(dup.isValid)
        assertTrue(dup.errors.any { it.contains("قبلاً ثبت شده") })
        assertTrue(GreenhouseFormValidation.validate("الف", "۱۲۰۰", listOf("الف"), ignoreName = "الف").isValid)
    }
}
