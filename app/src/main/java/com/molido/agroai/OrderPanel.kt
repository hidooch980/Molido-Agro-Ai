package com.molido.agroai

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.ServerHttp
import com.molido.agroai.data.ServerConfig
import com.molido.agroai.data.SessionStore
import com.molido.agroai.data.OrderRetryKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

private data class OrderRow(val id: String, val kind: String, val status: String, val total: Double)
private fun orderStatusLabel(status: String) = when (status) {
    "DRAFT" -> "پیش‌نویس"; "CONFIRMED" -> "تأییدشده"; "SHIPPED" -> "ارسال‌شده"
    "DELIVERED" -> "تحویل‌شده"; "RECEIVED" -> "دریافت‌شده"; "FULFILLED" -> "تکمیل‌شده"
    "CANCELLED" -> "لغوشده"; else -> status
}
private fun orderActionLabel(action: String) = when (action) {
    "CONFIRM" -> "تأیید"; "CANCEL" -> "لغو"; "SHIP" -> "ارسال"
    "DELIVER" -> "تحویل"; "RECEIVE" -> "دریافت"; "FULFILL" -> "تکمیل"; else -> action
}

@Composable
fun OrderPanel(context: Context) {
    val scope = rememberCoroutineScope()
    var orders by remember { mutableStateOf<List<OrderRow>>(emptyList()) }
    var message by remember { mutableStateOf("برای دریافت سفارش‌ها به سرور متصل شوید.") }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Pair<OrderRow, String>?>(null) }
    fun refresh() {
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) { runCatching {
                val rows = JSONObject(ServerHttp.request(context, "GET", "/v1/erp/orders")).getJSONArray("items")
                (0 until rows.length()).map { index -> rows.getJSONObject(index).let {
                    OrderRow(it.getString("id"), it.getString("type"), it.getString("status"), it.getDouble("total"))
                } }
            } }
            result.onSuccess { orders = it; message = "${it.size} سفارش دریافت شد." }
                .onFailure { message = it.message ?: "دریافت سفارش‌ها ناموفق بود." }
            busy = false
        }
    }
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("گردش سفارش‌های سرور", style = MaterialTheme.typography.titleMedium)
            Text(message, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { refresh() }, enabled = !busy) { Text("دریافت سفارش‌ها") }
            orders.forEach { order ->
                Text((if (order.kind == "SALES") "فروش" else "خرید") + " • " + order.id.take(12))
                Text("وضعیت: ${orderStatusLabel(order.status)} • مبلغ: ${order.total} ریال", style = MaterialTheme.typography.bodySmall)
                val actions = when (order.status) {
                    "DRAFT" -> listOf("CONFIRM" to "تأیید", "CANCEL" to "لغو")
                    "CONFIRMED" -> if (order.kind == "SALES") listOf("SHIP" to "ثبت ارسال", "FULFILL" to "تحویل و کسر موجودی", "CANCEL" to "لغو")
                        else listOf("RECEIVE" to "دریافت و افزایش موجودی", "CANCEL" to "لغو")
                    "SHIPPED" -> if (order.kind == "SALES") listOf("DELIVER" to "ثبت تحویل و کسر موجودی") else emptyList()
                    else -> emptyList()
                }
                actions.forEach { (action, label) ->
                    OutlinedButton(enabled = !busy, onClick = { selected = order to action }) { Text(label) }
                }
                HorizontalDivider()
            }
        }
    }
    selected?.let { (order, action) ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("تأیید عملیات سفارش") },
            text = { Text("عملیات ${orderActionLabel(action)} برای سفارش ${order.id.take(12)} انجام شود؟ تأیید یا تکمیل ممکن است موجودی و سند مالی را تغییر دهد.") },
            dismissButton = { TextButton(onClick = { selected = null }) { Text("انصراف") } },
            confirmButton = { TextButton(onClick = {
                selected = null
                scope.launch {
                    busy = true
                    val result = withContext(Dispatchers.IO) { runCatching {
                        val server = ServerConfig.baseUrl(context)
                        val account = SessionStore(context).userId() ?: error("حساب فعال نیست.")
                        val key = OrderRetryKeys.getOrCreate(context, server, account, order.id, action)
                        ServerHttp.request(context, "POST", "/v1/erp/orders/${order.id}/transition",
                            JSONObject().put("action", action).put("idempotencyKey", key).toString())
                        OrderRetryKeys.clear(context, server, account, order.id, action)
                    } }
                    result.onSuccess { message = "عملیات ثبت شد."; refresh() }
                        .onFailure { message = it.message ?: "عملیات ناموفق بود؛ برای تلاش دوباره از همین صفحه استفاده کنید." }
                    busy = false
                }
            }) { Text("انجام عملیات") } })
    }
}
