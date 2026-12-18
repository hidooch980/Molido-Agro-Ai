package com.molido.agroai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalizedNumbersTest {
    @Test fun acceptsPersianAndArabicDigitsForAmounts() {
        assertEquals(1250.5, "۱۲۵۰٫۵".localizedDoubleOrNull()!!, 0.0)
        assertEquals(1500.5, "۱٬۵۰۰٫۵".localizedDoubleOrNull()!!, 0.0)
        assertEquals(42.0, "٤٢".localizedDoubleOrNull()!!, 0.0)
        assertEquals(23, "۲۳".localizedIntOrNull())
        assertEquals(9, "٩".localizedIntOrNull())
    }

    @Test fun rejectsInvalidAndFractionalIntegerInput() {
        assertNull("۱۲٫۵".localizedIntOrNull())
        assertNull("۱۲abc".localizedDoubleOrNull())
        assertNull("۱٬۵۰".localizedDoubleOrNull())
        assertNull("NaN".localizedDoubleOrNull())
        assertNull("Infinity".localizedDoubleOrNull())
        assertNull("1e999".localizedDoubleOrNull())
        assertNull("۲۱۴۷۴۸۳۶۴۸".localizedIntOrNull())
    }
}
