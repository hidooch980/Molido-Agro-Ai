package com.molido.agroai.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OrderRetryKeysTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    @After fun clean() { context.getSharedPreferences("molido_order_retry", Context.MODE_PRIVATE).edit().clear().commit() }

    @Test fun retryKeySurvivesReadsAndIsScopedToAccountServerAndAction() {
        val a = OrderRetryKeys.getOrCreate(context, "https://one.example", "a", "order", "CONFIRM")
        assertEquals(a, OrderRetryKeys.getOrCreate(context, "https://one.example", "a", "order", "CONFIRM"))
        assertNotEquals(a, OrderRetryKeys.getOrCreate(context, "https://two.example", "a", "order", "CONFIRM"))
        assertNotEquals(a, OrderRetryKeys.getOrCreate(context, "https://one.example", "b", "order", "CONFIRM"))
        assertNotEquals(a, OrderRetryKeys.getOrCreate(context, "https://one.example", "a", "order", "CANCEL"))
        OrderRetryKeys.clear(context, "https://one.example", "a", "order", "CONFIRM")
        assertNotEquals(a, OrderRetryKeys.getOrCreate(context, "https://one.example", "a", "order", "CONFIRM"))
    }
}
