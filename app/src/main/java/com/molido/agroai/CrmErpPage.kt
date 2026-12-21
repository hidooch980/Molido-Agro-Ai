package com.molido.agroai

import com.molido.agroai.domain.parseLocalizedDouble
import com.molido.agroai.domain.parseLocalizedRials
import com.molido.agroai.domain.parseLocalizedInt
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BusinessCenter
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.BusinessLocalRecord
import com.molido.agroai.data.BusinessLocalStore
import com.molido.agroai.data.BusinessSyncScheduler
import com.molido.agroai.data.SyncPayloadCipher
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private const val LOCAL_BUSINESS_ACCOUNT_ID = "local-device"

private val businessKinds = listOf(
    "CUSTOMER" to "مشتری",
    "SUPPLIER" to "تأمین‌کننده",
    "PRODUCT" to "محصول",
    "OPPORTUNITY" to "فرصت فروش",
    "TICKET" to "درخواست پشتیبانی",
    "SALES_ORDER" to "سفارش فروش",
    "PURCHASE_ORDER" to "سفارش خرید",
    "HARVEST" to "برداشت"
)

@Composable
fun CrmErpPage(
    accountId: String?,
    legacyRecords: List<com.molido.agroai.data.BusinessRecordEntity>,
    onLegacySave: (String, String, String, Long) -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf("CUSTOMER") }
    var records by remember { mutableStateOf(emptyList<BusinessLocalRecord>()) }
    var name by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("kg") }
    var customerId by remember { mutableStateOf("") }
    var productId by remember { mutableStateOf("") }
    var greenhouseId by remember { mutableStateOf("") }
    var cropCycleId by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("1") }
    var price by remember { mutableStateOf("0") }
    var showLegacyRecords by remember { mutableStateOf(false) }

    LaunchedEffect(accountId) {
        records = emptyList()
        val dao = BusinessLocalStore.get(context).businessDao()
        val localRecords = dao.observe(LOCAL_BUSINESS_ACCOUNT_ID)
        if (accountId.isNullOrBlank()) {
            localRecords.collect { records = it }
        } else {
            combine(dao.observe(accountId), localRecords) { accountRecords, deviceRecords ->
                (accountRecords + deviceRecords).sortedByDescending { it.createdAtEpochMillis }
            }.collect { records = it }
        }
    }

    fun persist(type: String, payload: JSONObject) {
        val signedInAccount = accountId?.takeIf { it.isNotBlank() }
        val storageAccount = signedInAccount ?: LOCAL_BUSINESS_ACCOUNT_ID
        scope.launch {
            runCatching {
                val entityId = UUID.randomUUID().toString()
                val dao = BusinessLocalStore.get(context).businessDao()
                dao.put(
                    BusinessLocalRecord(
                        id = UUID.randomUUID().toString(),
                        accountId = storageAccount,
                        entityType = type,
                        entityId = entityId,
                        encryptedPayload = SyncPayloadCipher.encrypt(context, payload.put("id", entityId).toString()),
                        syncState = if (signedInAccount == null) "LOCAL_ONLY" else "PENDING"
                    )
                )
                if (signedInAccount != null) BusinessSyncScheduler.enqueue(context)
            }.onSuccess {
                onNotice(
                    if (signedInAccount == null)
                        "اطلاعات رمزگذاری‌شده فقط روی این دستگاه ذخیره شد؛ حساب کاربری لازم نیست."
                    else
                        "اطلاعات محلی ذخیره شد؛ همگام‌سازی حساب در صف قرار گرفت."
                )
                name = ""; phone = ""; subject = ""; description = ""
            }.onFailure {
                onNotice("ذخیره اطلاعات ناموفق بود: " + (it.message ?: "خطای نامشخص"))
            }
        }
    }

    if (showLegacyRecords) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { showLegacyRecords = false },
                shape = RoundedCornerShape(12.dp),
            ) { Text("بازگشت به مشتریان و فروش") }
            BusinessPage(legacyRecords, onLegacySave)
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "مدیریت مشتری و کسب‌وکار",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = AgroOnSurface,
                    )
                    Text(
                        if (accountId.isNullOrBlank()) "ثبت محلی رمزگذاری‌شده؛ بدون نیاز به حساب"
                        else "ثبت آفلاین با رمزگذاری محلی و همگام‌سازی امن",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgroMuted,
                    )
                }
                TextButton(onClick = { showLegacyRecords = true }) {
                    Text("سوابق عمومی قدیمی", maxLines = 1, softWrap = false)
                }
            }

            if (accountId.isNullOrBlank()) {
                AgroCard(containerColor = AgroSurfaceVariant) {
                    Text(
                        "حالت محلی بدون حساب فعال است؛ اطلاعات رمزگذاری‌شده فقط روی همین دستگاه ذخیره می‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgroOnPrimaryContainer,
                    )
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgroBadge(
                        text = "در انتظار ارسال: " + records.count { it.accountId == accountId && it.syncState == "PENDING" },
                        containerColor = AgroPrimaryContainer,
                        contentColor = AgroOnPrimaryContainer,
                    )
                    val conflicts = records.count { it.accountId == accountId && it.syncState == "CONFLICT" }
                    AgroBadge(
                        text = "تعارض: $conflicts",
                        containerColor = if (conflicts > 0) AgroWarningContainer else AgroSurfaceVariant,
                        contentColor = if (conflicts > 0) AgroWarning else AgroMuted,
                    )
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                businessKinds.forEach { (key, title) ->
                    FilterChip(
                        selected = selected == key,
                        onClick = { selected = key },
                        label = { Text(title, maxLines = 1, softWrap = false) },
                    )
                }
            }

            AgroCard {
                when (selected) {
                    "CUSTOMER" -> {
                        AgroField("نام مشتری", name) { name = it }
                        AgroField("شماره تماس", phone) { phone = it }
                        Button(
                            onClick = {
                                if (name.trim().length < 2) onNotice("نام مشتری را وارد کنید.")
                                else persist("customer", JSONObject().put("name", name.trim()).put("phone", phone.trim()))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت مشتری") }
                    }
                    "SUPPLIER" -> {
                        AgroField("نام تأمین‌کننده", name) { name = it }
                        AgroField("شماره تماس", phone) { phone = it }
                        Button(
                            onClick = {
                                if (name.trim().length < 2) onNotice("نام تأمین‌کننده را وارد کنید.")
                                else persist("supplier", JSONObject().put("name", name.trim()).put("phone", phone.trim()))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت تأمین‌کننده") }
                    }
                    "PRODUCT" -> {
                        AgroField("نام محصول / کالا", name) { name = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgroField("واحد (مثلاً kg)", unit, { unit = it }, Modifier.weight(1f))
                            AgroField("قیمت فروش", price, { price = it }, Modifier.weight(1f))
                        }
                        Button(
                            onClick = {
                                val value = parseLocalizedRials(price)
                                if (name.trim().length < 2 || value == null || value < 0) onNotice("نام و قیمت معتبر محصول را وارد کنید.")
                                else persist("product", JSONObject().put("sku", "LOCAL-" + UUID.randomUUID().toString().take(8)).put("name", name.trim()).put("unit", unit).put("salePrice", value).put("purchasePrice", 0))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت محصول") }
                    }
                    "OPPORTUNITY" -> {
                        AgroField("شناسه مشتری", customerId) { customerId = it }
                        AgroField("عنوان فرصت فروش", subject) { subject = it }
                        AgroField("ارزش پیش‌بینی‌شده", price) { price = it }
                        Button(
                            onClick = {
                                val value = parseLocalizedRials(price)
                                if (customerId.isBlank() || subject.trim().length < 2 || value == null || value < 0) onNotice("شناسه مشتری، عنوان و ارزش معتبر لازم است.")
                                else persist("opportunity", JSONObject().put("customerId", customerId.trim()).put("title", subject.trim()).put("stage", "LEAD").put("expectedValue", value))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت فرصت فروش") }
                    }
                    "TICKET" -> {
                        AgroField("شناسه مشتری", customerId) { customerId = it }
                        AgroField("موضوع درخواست", subject) { subject = it }
                        AgroField("شرح درخواست", description, { description = it }, singleLine = false)
                        Button(
                            onClick = {
                                if (customerId.isBlank() || subject.trim().length < 2 || description.trim().length < 2) onNotice("اطلاعات درخواست پشتیبانی کامل نیست.")
                                else persist("support_ticket", JSONObject().put("customerId", customerId.trim()).put("subject", subject.trim()).put("description", description.trim()).put("priority", "NORMAL").put("status", "OPEN"))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت درخواست پشتیبانی") }
                    }
                    "PURCHASE_ORDER" -> {
                        AgroField("شناسه تأمین‌کننده", customerId) { customerId = it }
                        AgroField("شناسه محصول", productId) { productId = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgroField("مقدار", quantity, { quantity = it }, Modifier.weight(1f))
                            AgroField("قیمت واحد خرید", price, { price = it }, Modifier.weight(1f))
                        }
                        Button(
                            onClick = {
                                val q = parseLocalizedDouble(quantity); val p = parseLocalizedRials(price)
                                if (customerId.isBlank() || productId.isBlank() || q == null || q <= 0 || p == null || p < 0) onNotice("شناسه تأمین‌کننده، محصول، مقدار و قیمت را بررسی کنید.")
                                else persist("purchase_order", JSONObject().put("partyId", customerId.trim()).put("status", "DRAFT").put("lines", JSONArray().put(JSONObject().put("productId", productId.trim()).put("quantity", q).put("unitPrice", p))))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت پیش‌نویس سفارش خرید") }
                    }
                    "HARVEST" -> {
                        AgroField("شناسه گلخانه", greenhouseId) { greenhouseId = it }
                        AgroField("شناسه دوره کشت", cropCycleId) { cropCycleId = it }
                        AgroField("شناسه محصول انبار", productId) { productId = it }
                        AgroField("مقدار برداشت", quantity) { quantity = it }
                        Button(
                            onClick = {
                                val q = parseLocalizedDouble(quantity)
                                if (greenhouseId.isBlank() || cropCycleId.isBlank() || productId.isBlank() || q == null || q <= 0) onNotice("شناسه گلخانه، دوره کشت، محصول و مقدار برداشت را بررسی کنید.")
                                else persist("harvest_batch", JSONObject().put("greenhouseId", greenhouseId.trim()).put("cropCycleId", cropCycleId.trim()).put("productId", productId.trim()).put("warehouseId", "main").put("quantity", q).put("unit", unit))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت برداشت محلی") }
                    }
                    "SALES_ORDER" -> {
                        AgroField("شناسه مشتری", customerId) { customerId = it }
                        AgroField("شناسه محصول", productId) { productId = it }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgroField("مقدار", quantity, { quantity = it }, Modifier.weight(1f))
                            AgroField("قیمت واحد", price, { price = it }, Modifier.weight(1f))
                        }
                        Button(
                            onClick = {
                                val q = parseLocalizedDouble(quantity); val p = parseLocalizedRials(price)
                                if (customerId.isBlank() || productId.isBlank() || q == null || q <= 0 || p == null || p < 0) onNotice("شناسه مشتری، محصول، مقدار و قیمت را بررسی کنید.")
                                else persist("sales_order", JSONObject().put("partyId", customerId.trim()).put("status", "DRAFT").put("lines", JSONArray().put(JSONObject().put("productId", productId.trim()).put("quantity", q).put("unitPrice", p))))
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("ثبت پیش‌نویس سفارش فروش") }
                    }
                }
            }

            AgroSectionHeader("سوابق ثبت‌شده روی این دستگاه", count = records.size)
            if (records.isEmpty()) {
                AgroEmptyState(
                    icon = Icons.Rounded.BusinessCenter,
                    title = "سابقه‌ای ثبت نشده است",
                    subtitle = "مشتری، تأمین‌کننده یا سفارش جدید را از فرم بالا ثبت کنید.",
                )
            }
            records.take(30).forEach { record ->
                val data = runCatching { JSONObject(SyncPayloadCipher.decrypt(record.encryptedPayload)) }.getOrNull()
                val kindLabel = businessKinds.firstOrNull { it.first == record.entityType.uppercase() }?.second
                    ?: when (record.entityType) {
                        "harvest_batch" -> "برداشت"
                        "support_ticket" -> "درخواست پشتیبانی"
                        else -> record.entityType
                    }
                val itemName = data?.optString("name").takeUnless { it.isNullOrBlank() }
                    ?: data?.optString("title").takeUnless { it.isNullOrBlank() }
                    ?: data?.optString("subject").takeUnless { it.isNullOrBlank() }
                    ?: record.entityId
                val syncLabel = when (record.syncState) {
                    "SYNCED" -> "ارسال‌شده"
                    "CONFLICT" -> "نیازمند بررسی تعارض"
                    "LOCAL_ONLY" -> "فقط روی این دستگاه"
                    else -> "در صف ارسال"
                }
                AgroCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = itemName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = AgroOnSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        AgroBadge(text = kindLabel)
                    }
                    Text(
                        text = "وضعیت همگام‌سازی: $syncLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgroMuted,
                    )
                    Text(
                        text = "شناسه: " + record.entityId.take(12),
                        style = MaterialTheme.typography.labelSmall,
                        color = AgroMuted,
                    )
                }
            }
        }
    }
}