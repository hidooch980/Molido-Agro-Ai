package com.molido.agroai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.GreenhouseEntity
import com.molido.agroai.data.SessionStore
import com.molido.agroai.data.TeamInviteApi
import com.molido.agroai.data.TeamInviteHelper
import com.molido.agroai.data.TeamInviteRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamInvitesCard(
    context: Context,
    greenhouses: List<GreenhouseEntity>,
    authRevision: Int,
) {
    val scope = rememberCoroutineScope()
    var isCloudAccount by remember { mutableStateOf(false) }
    var invites by remember { mutableStateOf<List<TeamInviteRecord>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }

    fun reloadInvites() {
        scope.launch {
            loading = true
            val res = TeamInviteApi.listInvites(context)
            loading = false
            res.onSuccess {
                invites = it
                statusMessage = ""
            }.onFailure { err ->
                statusMessage = err.message ?: "دریافت دعوت‌نامه‌ها ناموفق بود."
            }
        }
    }

    LaunchedEffect(authRevision) {
        isCloudAccount = withContext(Dispatchers.IO) {
            val s = SessionStore(context)
            !s.isLocalProfile() && s.accessToken() != null
        }
        if (isCloudAccount) {
            reloadInvites()
        } else {
            invites = emptyList()
        }
    }

    AgroCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.GroupAdd, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(20.dp))
                Text(
                    text = "تیم و دعوت زیرمجموعه",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = AgroOnSurface,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCloudAccount) {
                    IconButton(onClick = { if (!loading) reloadInvites() }, enabled = !loading) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "بروزرسانی دعوت‌ها", tint = AgroPrimary, modifier = Modifier.size(18.dp))
                    }
                }
                TextButton(onClick = { showCreateDialog = true }) {
                    Text("+ ارسال دعوت‌نامه", color = AgroPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (!isCloudAccount) {
            Text(
                text = "شما در حالت محلی (آفلاین) هستید. برای ساخت و ارسال کد دعوت برای زیرمجموعه‌ها (کارگر، کارشناس، حسابدار، مدیر سالن)، با حساب ابری وارد شوید.",
                style = MaterialTheme.typography.bodySmall,
                color = AgroMuted,
            )
        } else {
            if (statusMessage.isNotBlank()) {
                Text(text = statusMessage, style = MaterialTheme.typography.bodySmall, color = AgroWarning)
            }
            if (invites.isEmpty() && !loading) {
                Text(
                    text = "هنوز دعوت‌نامه‌ای ارسال نشده است. با دکمه «+ ارسال دعوت‌نامه» کد دعوت بسازید و از طریق واتساپ یا پیامک برای زیرمجموعه بفرستید.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AgroMuted,
                )
            }
            invites.forEach { inv ->
                val statusColor = when (inv.status) {
                    "accepted" -> AgroPrimary
                    "pending" -> AgroWarning
                    else -> AgroMuted
                }
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = AgroSurfaceVariant,
                    border = BorderStroke(1.dp, AgroOutline),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${inv.inviteeName} (${inv.role})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = AgroOnSurface,
                                )
                                if (inv.greenhouseName.isNotBlank()) {
                                    Text(
                                        text = "گلخانه: ${inv.greenhouseName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AgroMuted,
                                    )
                                }
                            }
                            AgroBadge(
                                text = TeamInviteHelper.statusLabelFa(inv.status),
                                contentColor = statusColor,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "کد دعوت: ${inv.inviteCode}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = AgroPrimary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Molido Invite Code", inv.inviteCode))
                                    statusMessage = "کد دعوت ${inv.inviteCode} کپی شد."
                                }) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text(" کپی", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "دعوت‌نامه مولیدو آگرو")
                                        putExtra(Intent.EXTRA_TEXT, TeamInviteHelper.buildShareMessage(inv))
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "ارسال دعوت‌نامه"))
                                }) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Text(" اشتراک", style = MaterialTheme.typography.labelSmall)
                                }
                                if (inv.status == "pending") {
                                    AgroConfirmDeleteButton(label = "لغو", itemName = inv.inviteCode, onConfirm = {
                                        scope.launch {
                                            val res = TeamInviteApi.revokeInvite(context, inv.inviteCode)
                                            res.onSuccess {
                                                statusMessage = "دعوت‌نامه ${inv.inviteCode} لغو شد."
                                                reloadInvites()
                                            }.onFailure { err ->
                                                statusMessage = err.message ?: "لغو دعوت ناموفق بود."
                                            }
                                        }
                                    })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var inviteeName by remember { mutableStateOf("") }
        var inviteePhone by remember { mutableStateOf("") }
        var selectedRole by remember { mutableStateOf(TeamInviteHelper.ROLES.first()) }
        var selectedGreenhouse by remember { mutableStateOf("") }
        var creating by remember { mutableStateOf(false) }
        var dialogError by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { if (!creating) showCreateDialog = false },
            containerColor = AgroSurface,
            title = {
                Text(
                    text = "ارسال دعوت‌نامه زیرمجموعه",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = AgroOnSurface,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    if (!isCloudAccount) {
                        Text(
                            text = "برای ساخت کد دعوت ابری، ابتدا از حساب محلی خارج شده و با حساب ابری وارد شوید.",
                            style = MaterialTheme.typography.bodySmall,
                            color = AgroWarning,
                        )
                    }
                    AgroField("نام فرد دعوت‌شده", inviteeName) { inviteeName = it }
                    AgroField("شماره تماس (اختیاری)", inviteePhone) { inviteePhone = it }
                    Text("نقش در تیم:", style = MaterialTheme.typography.labelMedium, color = AgroOnSurface, fontWeight = FontWeight.SemiBold)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TeamInviteHelper.ROLES.forEach { role ->
                            val selected = role == selectedRole
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) AgroPrimaryContainer else AgroSurfaceVariant,
                                border = BorderStroke(1.dp, if (selected) AgroPrimary else AgroOutline),
                                modifier = Modifier.clickable { selectedRole = role },
                            ) {
                                Text(
                                    text = role,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) AgroPrimary else AgroOnSurface,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    if (greenhouses.isNotEmpty()) {
                        Text("گلخانه مرتبط (اختیاری):", style = MaterialTheme.typography.labelMedium, color = AgroOnSurface, fontWeight = FontWeight.SemiBold)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            (listOf("") + greenhouses.map { it.name }).forEach { ghName ->
                                val selected = ghName == selectedGreenhouse
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) AgroPrimaryContainer else AgroSurfaceVariant,
                                    border = BorderStroke(1.dp, if (selected) AgroPrimary else AgroOutline),
                                    modifier = Modifier.clickable { selectedGreenhouse = ghName },
                                ) {
                                    Text(
                                        text = ghName.ifBlank { "همه گلخانه‌ها" },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) AgroPrimary else AgroOnSurface,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                    if (dialogError.isNotBlank()) {
                        Text(dialogError, style = MaterialTheme.typography.bodySmall, color = AgroError)
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = isCloudAccount && !creating && inviteeName.trim().length >= 2,
                    onClick = {
                        creating = true
                        dialogError = ""
                        scope.launch {
                            val res = TeamInviteApi.createInvite(
                                context = context,
                                inviteeName = inviteeName,
                                inviteePhone = inviteePhone,
                                role = selectedRole,
                                greenhouseName = selectedGreenhouse,
                            )
                            creating = false
                            res.onSuccess { created ->
                                showCreateDialog = false
                                statusMessage = "کد دعوت ${created.inviteCode} برای ${created.inviteeName} ساخته شد."
                                reloadInvites()
                            }.onFailure { err ->
                                dialogError = err.message ?: "ساخت دعوت‌نامه ناموفق بود."
                            }
                        }
                    },
                ) { Text(if (creating) "در حال ساخت..." else "ساخت کد دعوت") }
            },
            dismissButton = {
                OutlinedButton(enabled = !creating, onClick = { showCreateDialog = false }) {
                    Text("بستن")
                }
            },
        )
    }
}
