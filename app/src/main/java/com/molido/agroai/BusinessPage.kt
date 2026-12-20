package com.molido.agroai

import com.molido.agroai.domain.parseLocalizedDouble
import com.molido.agroai.domain.parseLocalizedInt
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.BusinessRecordEntity

private val recordTypes = listOf(
    "CRM_CUSTOMER" to "مشتری",
    "CRM_LEAD" to "سرنخ فروش",
    "ERP_ORDER" to "سفارش",
    "ERP_INVOICE" to "فاکتور",
    "ERP_SUPPLIER" to "تأمین‌کننده",
    "ERP_TASK" to "کار عملیاتی"
)

@Composable
fun BusinessPage(records: List<BusinessRecordEntity>, onSave: (String, String, String, Double) -> Unit) {
    var selectedType by remember { mutableStateOf(recordTypes.first().first) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("0") }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text("سوابق عمومی فروش و کسب‌وکار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AgroOnSurface)
        Text("ثبت آفلاین مشتری، سفارش، فاکتور و تأمین‌کننده با صف همگام‌سازی امن", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
        Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            recordTypes.forEach { (code, label) ->
                FilterChip(
                    selected = selectedType == code,
                    onClick = { selectedType = code },
                    label = { Text(label, maxLines = 1, softWrap = false) }
                )
            }
        }
        AgroCard {
            AgroField("عنوان / نام مشتری یا سفارش", title) { title = it }
            AgroField("توضیحات و جزئیات", description, { description = it }, singleLine = false)
            AgroField("مبلغ (تومان/ریال)", amountText) { amountText = it }
            Button(
                onClick = {
                    val amount = parseLocalizedDouble(amountText) ?: 0.0
                    if (title.trim().length >= 2) {
                        onSave(selectedType, title.trim(), description.trim(), amount)
                        title = ""
                        description = ""
                        amountText = "0"
                    }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
            ) { Text("ذخیره محلی و افزودن به صف همگام‌سازی") }
        }
        AgroSectionHeader("سوابق ثبت‌شده", count = records.size)
        records.take(30).forEach { record ->
            AgroCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(record.title, fontWeight = FontWeight.SemiBold, color = AgroOnSurface)
                    AgroBadge(text = recordTypes.firstOrNull { it.first == record.recordType }?.second ?: record.recordType)
                }
                Text("وضعیت: " + record.status, style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            }
        }
    }
}