package com.molido.agroai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.FinancialEntryEntity
import com.molido.agroai.data.GreenhouseEntity
import com.molido.agroai.domain.GreenhouseSales
import com.molido.agroai.domain.formatRials
import com.molido.agroai.domain.parseLocalizedDouble
import com.molido.agroai.domain.parseLocalizedRials

/**
 * فروش هر گلخانه جداست؛ فقط خرید سم و لوازم مشترک است و هزینه‌اش با
 * «تقسیم خودکار هزینه» بر اساس مصرف ثبت‌شده (وگرنه مساحت) تقسیم می‌شود.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SharedPurchasePanel(
    greenhouses: List<GreenhouseEntity>,
    finance: List<FinancialEntryEntity>,
    onSaveSharedPurchase: (amount: Long, description: String) -> Unit,
    onApplyAllocation: (purchase: FinancialEntryEntity, allocations: List<GreenhouseSales.Allocation>) -> Unit,
    onReverseAllocation: (purchase: FinancialEntryEntity) -> Unit,
) {
    var amount by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("سم") }
    val usageInputs = remember { mutableStateMapOf<String, String>() }
    var previewFor by remember { mutableStateOf<String?>(null) }

    val sharedPurchases = finance.filter { it.type == GreenhouseSales.SHARED_POOL_TYPE }
    val allocations = finance.filter { it.category == GreenhouseSales.ALLOCATION_CATEGORY }

    AgroCard {
        Text(
            "خرید مشترک سم و لوازم",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = AgroOnSurface,
        )
        Text(
            "فقط خرید سم و لوازم مورد نیاز مشترک است؛ فروش محصول هر گلخانه جداست و هرگز مشترک نمی‌شود. هزینه خرید مشترک بعداً خودکار بین گلخانه‌ها تقسیم می‌شود.",
            style = MaterialTheme.typography.bodySmall,
            color = AgroMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("سم", "کود", "لوازم مورد نیاز").forEach { option ->
                FilterChip(
                    selected = kind == option,
                    onClick = { kind = option },
                    label = { Text(option) },
                )
            }
        }
        AgroField("مبلغ خرید مشترک (ریال)", amount) { amount = it }
        AgroField("شرح خرید مشترک", description, { description = it }, singleLine = false)
        Button(
            onClick = {
                val value = parseLocalizedRials(amount) ?: return@Button
                onSaveSharedPurchase(value, listOf(kind, description.trim()).filter { it.isNotBlank() }.joinToString(" — "))
                amount = ""; description = ""
            },
            enabled = parseLocalizedRials(amount)?.let { it > 0L } == true,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text("ثبت خرید مشترک") }
    }

    if (sharedPurchases.isEmpty()) {
        AgroEmptyState(
            icon = Icons.Rounded.Inventory2,
            title = "خرید مشترکی ثبت نشده است",
            subtitle = "خرید سم و لوازم مشترک را ثبت کنید تا هزینه‌اش خودکار بین گلخانه‌ها تقسیم شود.",
        )
    }

    sharedPurchases.forEach { purchase ->
        val applied = allocations.filter { it.description.contains(purchase.id) }
        AgroCard {
            Text(
                purchase.description.ifBlank { "خرید مشترک" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AgroOnSurface,
            )
            Text(
                "${formatRials(purchase.amount)} ریال",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = AgroWarning,
            )
            if (applied.isNotEmpty()) {
                Text(
                    "تقسیم شده است:",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AgroPrimary,
                )
                applied.forEach { entry ->
                    val name = greenhouses.firstOrNull { it.id == entry.greenhouseId }?.name ?: "بدون گلخانه"
                    Text(
                        "$name: ${formatRials(entry.amount)} ریال",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgroOnSurface,
                    )
                }
                OutlinedButton(
                    onClick = { onReverseAllocation(purchase) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                ) { Text("برگرداندن تقسیم", color = AgroError) }
            } else {
                Text(
                    "مصرف هر گلخانه را وارد کنید؛ اگر مصرف ثبت نشود، تقسیم بر اساس مساحت انجام می‌شود.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AgroMuted,
                )
                greenhouses.forEach { greenhouse ->
                    AgroField(
                        "مصرف ${greenhouse.name}",
                        usageInputs["${purchase.id}:${greenhouse.id}"] ?: "",
                    ) { usageInputs["${purchase.id}:${greenhouse.id}"] = it }
                }
                val preview = if (previewFor == purchase.id && greenhouses.isNotEmpty()) {
                    GreenhouseSales.allocateSharedCost(
                        purchase.amount,
                        greenhouses.map { greenhouse ->
                            GreenhouseSales.ShareInput(
                                greenhouseId = greenhouse.id,
                                usage = parseLocalizedDouble(usageInputs["${purchase.id}:${greenhouse.id}"]),
                                areaSquareMeters = greenhouse.areaSquareMeters,
                            )
                        },
                    )
                } else {
                    null
                }
                if (preview != null) {
                    Text(
                        "پیش‌نمایش تقسیم خودکار هزینه:",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = AgroPrimary,
                    )
                    preview.forEach { allocation ->
                        val name = greenhouses.firstOrNull { it.id == allocation.greenhouseId }?.name ?: allocation.greenhouseId
                        val basisFa = if (allocation.basis == GreenhouseSales.AllocationBasis.USAGE) "مصرف" else "مساحت"
                        Text(
                            "$name: ${formatRials(allocation.amountRials)} ریال (مبنا: $basisFa)",
                            style = MaterialTheme.typography.bodySmall,
                            color = AgroOnSurface,
                        )
                    }
                    Button(
                        onClick = {
                            onApplyAllocation(purchase, preview)
                            previewFor = null
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("اعمال تقسیم خودکار هزینه") }
                } else {
                    OutlinedButton(
                        onClick = { previewFor = purchase.id },
                        enabled = greenhouses.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("تقسیم خودکار هزینه", color = AgroPrimary) }
                    if (greenhouses.isEmpty()) {
                        Text(
                            "برای تقسیم هزینه اول حداقل یک گلخانه بسازید.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AgroWarning,
                        )
                    }
                }
            }
        }
    }

    if (allocations.isNotEmpty()) {
        AgroCard {
            Text(
                "هزینه مشترک تقسیم‌شده هر گلخانه",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AgroOnSurface,
            )
            greenhouses.forEach { greenhouse ->
                val total = allocations.filter { it.greenhouseId == greenhouse.id }.sumOf { it.amount }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(greenhouse.name, style = MaterialTheme.typography.bodySmall, color = AgroOnSurface)
                    Text("${formatRials(total)} ریال", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AgroWarning)
                }
            }
        }
    }
}
