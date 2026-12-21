package com.molido.agroai

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

val AgroBackground = Color(0xFFF4F7F4)
val AgroSurface = Color(0xFFFFFFFF)
val AgroSurfaceVariant = Color(0xFFEDF2EE)
val AgroPrimary = Color(0xFF1B6B4A)
val AgroPrimaryContainer = Color(0xFFD3EDDF)
val AgroOnPrimaryContainer = Color(0xFF0B3D28)
val AgroOnSurface = Color(0xFF14221B)
val AgroMuted = Color(0xFF5A6B61)
val AgroOutline = Color(0xFFDCE5DF)
val AgroError = Color(0xFFC62828)
val AgroErrorContainer = Color(0xFFFDECEC)
val AgroWarning = Color(0xFF9A5800)
val AgroWarningContainer = Color(0xFFFFF4E0)

val AgroLightColorScheme = lightColorScheme(
    primary = AgroPrimary,
    onPrimary = Color.White,
    primaryContainer = AgroPrimaryContainer,
    onPrimaryContainer = AgroOnPrimaryContainer,
    secondaryContainer = Color(0xFFE3EFE7),
    onSecondaryContainer = Color(0xFF17382A),
    background = AgroBackground,
    onBackground = AgroOnSurface,
    surface = AgroSurface,
    onSurface = AgroOnSurface,
    surfaceVariant = AgroSurfaceVariant,
    onSurfaceVariant = AgroMuted,
    outline = AgroOutline,
    error = AgroError,
    errorContainer = AgroErrorContainer,
)

@Composable
fun AgroCard(
    modifier: Modifier = Modifier,
    containerColor: Color = AgroSurface,
    borderColor: Color = AgroOutline,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun AgroSegmentedTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = AgroSurfaceVariant,
        border = BorderStroke(1.dp, AgroOutline),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEachIndexed { index, label ->
                val active = index == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) AgroPrimary else Color.Transparent)
                        .selectable(selected = active, role = Role.Tab) { onSelect(index) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (active) Color.White else AgroMuted,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun AgroSectionHeader(
    title: String,
    count: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = AgroOnSurface,
            )
            if (count != null) {
                AgroBadge(
                    text = count.toString().map { c -> if (c.isDigit()) "۰۱۲۳۴۵۶۷۸۹"[c - '0'] else c }.joinToString(""),
                    containerColor = AgroPrimaryContainer,
                    contentColor = AgroOnPrimaryContainer,
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun AgroBadge(
    text: String,
    containerColor: Color = AgroPrimaryContainer,
    contentColor: Color = AgroOnPrimaryContainer,
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = text,
            color = contentColor,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun AgroEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    AgroCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(AgroPrimaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(26.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = AgroOnSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = AgroMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun AgroCollapsibleForm(
    addButtonLabel: String,
    formTitle: String,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) {
        Button(
            onClick = { onExpandedChange(true) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AgroPrimary),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text(addButtonLabel, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
    AnimatedVisibility(visible = expanded) {
        AgroCard(borderColor = AgroPrimary.copy(alpha = 0.35f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = formTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AgroPrimary,
                )
                IconButton(onClick = { onExpandedChange(false) }) {
                    Icon(Icons.Rounded.Close, contentDescription = "بستن", tint = AgroMuted)
                }
            }
            content()
        }
    }
}

@Composable
fun AgroField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
) {
    AgroField(label = label, value = value, onChange = onChange, modifier = Modifier, singleLine = true)
}

@Composable
fun AgroField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    val numeric = listOf("مبلغ", "قیمت", "مقدار", "مساحت", "ارزش", "تعداد", "وزن", "دما", "رطوبت").any { label.contains(it) }
    val phone = label.contains("تماس") || label.contains("موبایل")
    val ascii = listOf("نام کاربری", "کد دعوت", "شناسه", "ریپو", "ایمیل").any { label.contains(it) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier.fillMaxWidth(),
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 2,
        shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(
            keyboardType = when {
                numeric -> KeyboardType.Decimal
                phone -> KeyboardType.Phone
                ascii -> KeyboardType.Ascii
                else -> KeyboardType.Text
            },
            capitalization = if (ascii || numeric || phone) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
            autoCorrectEnabled = !(ascii || numeric || phone),
            imeAction = if (singleLine) ImeAction.Next else ImeAction.Default,
        ),
    )
}

@Composable
fun AgroDropdownSelector(
    label: String,
    selectedText: String,
    items: List<Pair<String, String>>,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, AgroOutline),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "$label: $selectedText",
                    color = AgroOnSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null, tint = AgroMuted)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (items.isEmpty()) {
                DropdownMenuItem(
                    text = { Text("موردی وجود ندارد؛ اول یک گلخانه بسازید", color = AgroWarning) },
                    onClick = { expanded = false },
                )
            }
            items.forEach { (key, title) ->
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = {
                        onSelect(key)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** Destructive action that always asks for confirmation first (no accidental deletes). */
@Composable
fun AgroConfirmDeleteButton(
    label: String = "حذف",
    itemName: String = "",
    onConfirm: () -> Unit,
) {
    var showConfirm by remember { mutableStateOf(false) }
    TextButton(onClick = { showConfirm = true }, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(label, color = AgroError)
    }
    if (showConfirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showConfirm = false },
            containerColor = AgroSurface,
            title = { Text("حذف قطعی؟", fontWeight = FontWeight.Bold, color = AgroOnSurface) },
            text = {
                Text(
                    if (itemName.isNotBlank()) "«$itemName» حذف شود؟ این کار برگشت‌پذیر نیست."
                    else "این مورد حذف شود؟ این کار برگشت‌پذیر نیست.",
                    color = AgroMuted,
                )
            },
            confirmButton = {
                TextButton(onClick = { showConfirm = false; onConfirm() }) {
                    Text("حذف", color = AgroError, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("انصراف", color = AgroMuted) }
            },
        )
    }
}
