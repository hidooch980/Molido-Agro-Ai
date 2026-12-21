package com.molido.agroai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.AccountSwitch
import com.molido.agroai.data.AgroDatabase
import com.molido.agroai.data.AuthRepository
import com.molido.agroai.data.BusinessLocalStore
import com.molido.agroai.data.SessionStore
import com.molido.agroai.data.TeamInviteApi
import com.molido.agroai.data.TeamInviteHelper
import com.molido.agroai.data.bindToAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val AUTH_LOCAL_PREFIX = "local-"

@Composable
fun AuthGateScreen(
    context: Context,
    db: AgroDatabase,
    boundAccount: String?,
    onAuthenticated: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val session = remember(context) { SessionStore(context) }

    var modeIndex by remember { mutableIntStateOf(0) } // 0 = ورود, 1 = ساخت حساب, 2 = کد دعوت
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var inviteFullName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }

    var switchPreview by remember { mutableStateOf<AccountSwitch.Preview?>(null) }
    var switching by remember { mutableStateOf(false) }

    fun enterOfflineLocalProfile() {
        busy = true
        status = ""
        isError = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val existingBound = db.appMetadataDao().value("bound_account_id")
                    val targetId = when {
                        existingBound == null -> "$AUTH_LOCAL_PREFIX${UUID.randomUUID()}"
                        existingBound.startsWith(AUTH_LOCAL_PREFIX) -> existingBound
                        else -> throw IllegalStateException("این دستگاه به حساب ابری متصل است؛ لطفاً با حساب خود وارد شوید یا گزینه تغییر حساب را بزنید.")
                    }
                    db.bindToAccount(targetId)
                    session.saveLocalProfile(targetId)
                }
                onAuthenticated()
            } catch (e: Exception) {
                isError = true
                status = e.message ?: "ورود آفلاین ناموفق بود."
            } finally {
                busy = false
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = AgroBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            // Brand header
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(AgroPrimaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Eco,
                    contentDescription = null,
                    tint = AgroPrimary,
                    modifier = Modifier.size(36.dp),
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "مولیدو آگرو",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = AgroPrimary,
                )
                Text(
                    text = "مدیریت هوشمند کشاورزی و گلخانه",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AgroMuted,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AgroBadge(text = "سرور رایگان ابری فعال")
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = AgroSurfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(13.dp))
                        Text("ورود امن", style = MaterialTheme.typography.labelSmall, color = AgroOnSurface)
                    }
                }
            }

            Text(
                text = "برای دسترسی به اطلاعات گلخانه‌ها، آب‌وهوا، کشت و امور مالی ابتدا وارد حساب کاربری خود شوید.",
                style = MaterialTheme.typography.bodySmall,
                color = AgroMuted,
                textAlign = TextAlign.Center,
            )

            if (boundAccount != null) {
                AgroCard(borderColor = AgroWarning) {
                    val label = if (boundAccount.startsWith(AUTH_LOCAL_PREFIX)) "پروفایل محلی" else boundAccount
                    Text(
                        text = "داده‌های این دستگاه به «$label» متصل است. برای حفظ امنیت، ورود حساب دیگر تا پیش از پاک‌سازی مسدود است.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgroWarning,
                    )
                    val preview = switchPreview
                    if (preview == null) {
                        OutlinedButton(
                            enabled = !switching,
                            onClick = {
                                switching = true
                                scope.launch {
                                    switchPreview = withContext(Dispatchers.IO) {
                                        runCatching { AccountSwitch.preview(context, db, BusinessLocalStore.get(context)) }.getOrNull()
                                    }
                                    switching = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(if (switching) "در حال بررسی..." else "تغییر حساب این دستگاه") }
                    } else {
                        val pending = if (!preview.hasUnsyncedWork) "" else " شامل ${preview.outstandingSyncOperations} عملیات همگام‌نشده."
                        Text(
                            text = "همه داده‌های محلی دستگاه پاک می‌شود$pending آیا ادامه می‌دهید؟",
                            style = MaterialTheme.typography.bodySmall,
                            color = AgroError,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                enabled = !switching,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    switching = true
                                    scope.launch {
                                        val res = withContext(Dispatchers.IO) {
                                            runCatching { AccountSwitch.switchAccount(context, db, BusinessLocalStore.get(context)) }
                                        }
                                        status = res.fold(
                                            { isError = false; "داده‌های محلی پاک شد؛ اکنون می‌توانید با حساب جدید وارد شوید." },
                                            { isError = true; it.message ?: "پاک‌سازی ناموفق بود." }
                                        )
                                        switchPreview = null
                                        switching = false
                                        onAuthenticated()
                                    }
                                },
                            ) { Text("پاک کردن و تغییر") }
                            OutlinedButton(
                                enabled = !switching,
                                modifier = Modifier.weight(1f),
                                onClick = { switchPreview = null },
                            ) { Text("انصراف") }
                        }
                    }
                }
            }

            AgroCard {
                AgroSegmentedTabs(
                    tabs = listOf("ورود", "ساخت حساب", "کد دعوت"),
                    selectedIndex = modeIndex,
                    onSelect = {
                        modeIndex = it
                        status = ""
                        isError = false
                    },
                )

                if (modeIndex == 2) {
                    Text(
                        text = "اگر مدیر گلخانه برای شما کد دعوت فرستاده، کد و مشخصات حساب جدید خود را وارد کنید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AgroMuted,
                    )
                    AgroField("کد دعوت (مثال: AGRO-7K3M9P)", inviteCode) { inviteCode = it.uppercase() }
                    AgroField("نام و نام خانوادگی (اختیاری)", inviteFullName) { inviteFullName = it }
                }

                AgroField("نام کاربری (انگلیسی یا ایمیل)", username) { username = it }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("گذرواژه (حداقل ۱۲ نویسه)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (status.isNotBlank()) {
                    Text(
                        text = status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) AgroError else AgroPrimary,
                    )
                }

                when (modeIndex) {
                    0 -> {
                        Button(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            onClick = {
                                when {
                                    username.trim().length < 3 -> {
                                        isError = true; status = "نام کاربری حداقل ۳ نویسه باشد."
                                    }
                                    password.length !in 12..256 -> {
                                        isError = true; status = "گذرواژه باید حداقل ۱۲ نویسه داشته باشد."
                                    }
                                    else -> {
                                        busy = true; status = ""; isError = false
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    AuthRepository(context).login(username.trim(), password)
                                                }
                                                onAuthenticated()
                                            } catch (e: Exception) {
                                                isError = true
                                                status = e.message ?: "ورود ناموفق بود."
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(if (busy) "در حال ورود..." else "ورود به حساب")
                        }
                    }
                    1 -> {
                        Button(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            onClick = {
                                when {
                                    !username.trim().matches(Regex("[A-Za-z0-9_.-]{3,64}")) -> {
                                        isError = true
                                        status = "نام کاربری باید ۳ تا ۶۴ نویسه انگلیسی، عدد، نقطه، خط تیره یا زیرخط باشد."
                                    }
                                    password.length !in 12..256 -> {
                                        isError = true
                                        status = "گذرواژه باید حداقل ۱۲ نویسه داشته باشد."
                                    }
                                    else -> {
                                        busy = true; status = ""; isError = false
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    AuthRepository(context).register(username.trim(), password)
                                                }
                                                onAuthenticated()
                                            } catch (e: Exception) {
                                                isError = true
                                                status = e.message ?: "ساخت حساب ناموفق بود."
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(if (busy) "در حال ساخت حساب..." else "ساخت حساب رایگان")
                        }
                    }
                    else -> {
                        Button(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            onClick = {
                                when {
                                    !TeamInviteHelper.isValidCode(inviteCode) -> {
                                        isError = true
                                        status = "فرمت کد دعوت نادرست است (مثال: AGRO-7K3M9P)."
                                    }
                                    !username.trim().matches(Regex("[A-Za-z0-9_.-]{3,64}")) -> {
                                        isError = true
                                        status = "نام کاربری باید ۳ تا ۶۴ نویسه انگلیسی یا عدد باشد."
                                    }
                                    password.length !in 12..256 -> {
                                        isError = true
                                        status = "گذرواژه باید حداقل ۱۲ نویسه داشته باشد."
                                    }
                                    else -> {
                                        busy = true; status = ""; isError = false
                                        scope.launch {
                                            val result = TeamInviteApi.acceptInvite(
                                                context = context,
                                                inviteCode = inviteCode,
                                                username = username.trim(),
                                                password = password,
                                                fullName = inviteFullName.trim(),
                                            )
                                            busy = false
                                            result.onSuccess {
                                                onAuthenticated()
                                            }.onFailure { err ->
                                                isError = true
                                                status = err.message ?: "عضویت با کد دعوت ناموفق بود."
                                            }
                                        }
                                    }
                                }
                            },
                        ) {
                            Text(if (busy) "در حال بررسی کد دعوت..." else "عضویت با کد دعوت")
                        }
                    }
                }

                if (modeIndex != 2) {
                    HorizontalDivider(color = AgroOutline)
                    OutlinedButton(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                        shape = RoundedCornerShape(12.dp),
                        onClick = { enterOfflineLocalProfile() },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("ورود با حساب محلی (حالت آفلاین)")
                        }
                    }
                }
            }

            Text(
                text = "نسخه ${BuildConfig.VERSION_NAME} • سامانه مدیریت گلخانه و محصولات خوراکی",
                style = MaterialTheme.typography.labelSmall,
                color = AgroMuted,
            )
        }
    }
}
