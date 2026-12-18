package com.molido.agroai.data

import android.content.Context
import java.security.MessageDigest
import java.util.UUID

/** Keeps the same idempotency key until the server confirms the transition. */
object OrderRetryKeys {
    private fun storageKey(server: String, account: String, order: String, action: String): String {
        val bytes = listOf(server, account, order, action).joinToString("\u0000").toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }

    @Synchronized fun getOrCreate(context: Context, server: String, account: String, order: String, action: String): String {
        val prefs = context.getSharedPreferences("molido_order_retry", Context.MODE_PRIVATE)
        val key = storageKey(server, account, order, action)
        prefs.getString(key, null)?.let { return it }
        val value = UUID.randomUUID().toString()
        check(prefs.edit().putString(key, value).commit()) { "Could not store order retry key" }
        return value
    }

    @Synchronized fun clear(context: Context, server: String, account: String, order: String, action: String) {
        check(context.getSharedPreferences("molido_order_retry", Context.MODE_PRIVATE).edit()
            .remove(storageKey(server, account, order, action)).commit())
    }
}
