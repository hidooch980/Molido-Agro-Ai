package com.molido.agroai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.*
import com.molido.agroai.domain.CropCatalog
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

private val Forest = Color(0xFF0D1D18)
private val Leaf = Color(0xFF65C98B)
private val Panel = Color(0xFF192F26)
private val Muted = Color(0xFFB8CEC0)

private enum class Tab(val title: String) { HOME("خانه"), GREENHOUSE("گلخانه"), SENSORS("پایش"), CROP("کشت"), LOG("عملیات"), STOCK("انبار"), MONEY("مالی"), SETTINGS("تنظیمات"), BUSINESS("CRM/ERP") }

/**
 * Bumped every time the activity resumes so the session chip re-reads the stored account: a
 * rejected token is cleared in the background, and the panel must stop claiming a live session.
 */
private object SessionRefresh {
    var tick by mutableIntStateOf(0)
}

class MainActivity : ComponentActivity() {
    override fun onResume() {
        super.onResume()
        SessionRefresh.tick += 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Leaf, background = Forest, surface = Panel, onPrimary = Color.White, onBackground = Color.White, onSurface = Color.White)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { AgroApp() }
            }
        }
    }
}

@Composable
private fun AgroApp() {
    val context = LocalContext.current
    val db = remember(context) { AgroDatabaseProvider.get(context) }
    val scope = rememberCoroutineScope()
    var authRevision by remember { mutableIntStateOf(0) }
    var currentUser by remember { mutableStateOf<String?>(null) }
    var boundAccount by remember { mutableStateOf<String?>(null) }
    var accountStateLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        SyncScheduler.schedule(context)
        BusinessSyncScheduler.enqueue(context)
        // Keystore decryption and the first Room query must never run on the UI thread: on a
        // cold device that combination is slow enough to be flagged as an ANR.
        // The fast local check gates the UI, so the workspace is never hidden behind the
        // comparatively slow Keystore round trip.
        boundAccount = withContext(Dispatchers.IO) { db.appMetadataDao().value("bound_account_id") }
        accountStateLoaded = true
        currentUser = withContext(Dispatchers.IO) { SessionStore(context).userId() }
    }
    val sessionTick = SessionRefresh.tick
    LaunchedEffect(sessionTick, accountStateLoaded) {
        if (!accountStateLoaded) return@LaunchedEffect
        val sessionUser = withContext(Dispatchers.IO) { SessionStore(context).userId() }
        if (sessionUser != currentUser) currentUser = sessionUser
    }
    val greenhouses by db.greenhouseDao().observeAll().collectAsState(initial = emptyList())
    val cycles by db.cropCycleDao().observeAll().collectAsState(initial = emptyList())
    val activities by db.farmActivityDao().observeRecent().collectAsState(initial = emptyList())
    val stock by db.inventoryDao().observeAll().collectAsState(initial = emptyList())
    val finance by db.financeDao().observeAll().collectAsState(initial = emptyList())
    val balance by db.financeDao().observeBalance().collectAsState(initial = 0.0)
    val businessRecords by db.businessRecordDao().observeAll().collectAsState(initial = emptyList())
    val businessTombstones by db.syncInboxDao().observeAppliedTombstones().collectAsState(initial = emptyList())
    var tab by remember { mutableStateOf(Tab.HOME) }
    // Reading the access token touches the Keystore, which must never happen during composition.
    var accessToken by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tab, authRevision, sessionTick) {
        if (tab != Tab.SENSORS) return@LaunchedEffect
        accessToken = withContext(Dispatchers.IO) { SessionStore(context).accessToken() }
    }
    var notice by remember { mutableStateOf("ذخیره‌سازی محلی فعال است؛ برای ثبت اطلاعات نیازی به اینترنت نیست.") }
    // Hoisted from the account panel: the ledger screen must know whether this account may approve.
    var accountRole by remember { mutableStateOf<AccountRole?>(null) }

    Scaffold(containerColor = Forest, bottomBar = {
        Surface(color = Panel, tonalElevation = 4.dp) {
          Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Tab.values().filter { it != Tab.BUSINESS }.forEach { t ->
                FilterChip(selected = tab == t || (tab == Tab.BUSINESS && t == Tab.SETTINGS), onClick = { tab = t },
                    label = { Text(t.title) }, leadingIcon = { Text(tabIcon(t)) })
            }
          }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 10.dp)) {
                Text("مولیدو آگرو", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text("مدیریت هوشمند کشاورزی و گلخانه", color = Muted)
                if (tab != Tab.HOME) {
                    Text("بخش ${tab.title}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        color = Leaf, modifier = Modifier.padding(top = 8.dp))
                }
                Text(notice, color = Color(0xFF9BE0B1), style = MaterialTheme.typography.bodySmall)
            }
            if (tab == Tab.SETTINGS) {
                UpdateCheckerCard()
                ServerPanel(context)
                AuthPanel(context, db, boundAccount, onRoleChanged = { accountRole = it }) {
                    authRevision += 1
                    scope.launch {
                        currentUser = withContext(Dispatchers.IO) { SessionStore(context).userId() }
                        boundAccount = db.appMetadataDao().value("bound_account_id")
                    }
                }
            }
            if (!accountStateLoaded) {
                PanelCard("در حال بررسی وضعیت امنیت حساب...")
            } else if (boundAccount != null && currentUser == null) {
                PanelCard("اطلاعات این دستگاه به حساب دیگری متصل است. برای مشاهده اطلاعات خصوصی، با همان حساب وارد شوید.")
            } else {
                SyncInboxPanel(context, db)
                if (tab == Tab.SETTINGS) {
                    BackupPanel(context, db)
                    GitHubBackupPanel(db)
                }
                when (tab) {
                Tab.SETTINGS -> Page {
                    Heading("تنظیمات برنامه")
                    Text("مدیریت کسب‌وکار", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { tab = Tab.BUSINESS }, modifier = Modifier.fillMaxWidth()) { Text("ورود به CRM/ERP") }
                }
                Tab.HOME -> {
                    HomePage(greenhouses.size, cycles.count { it.status == "ACTIVE" }, activities.size, stock.size, balance, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE)
                    DiagnosisPanel(context, greenhouses)
                }
                Tab.GREENHOUSE -> GreenhousePage(greenhouses, onSave = { n, a, l ->
                    scope.launch { try { val id = UUID.randomUUID().toString(); val item = GreenhouseEntity(id, n.trim(), a, l.trim()); val payload = JSONObject().put("id", id).put("name", item.name).put("areaSquareMeters", a).put("location", item.location).put("cultivationMethod", item.cultivationMethod).toString(); db.insertAndEnqueue(context, "greenhouse", id, payload) { db.greenhouseDao().insert(item) }; notice = "گلخانه ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت." } catch (_: Exception) { notice = "ثبت ناموفق؛ نام گلخانه باید یکتا باشد." } }
                }, onUpdate = { item -> scope.launch { try { val payload = JSONObject().put("id", item.id).put("name", item.name).put("areaSquareMeters", item.areaSquareMeters).put("location", item.location).put("cultivationMethod", item.cultivationMethod).put("createdAtEpochMillis", item.createdAtEpochMillis).put("isActive", item.isActive).toString(); db.updateAndEnqueue(context, "greenhouse", item.id, payload) { db.greenhouseDao().upsert(item) }; notice = "گلخانه ویرایش شد." } catch (_: Exception) { notice = "ویرایش گلخانه ناموفق بود." } } }, onDelete = { id -> scope.launch { db.deleteAndEnqueue(context, "greenhouse", id) { db.greenhouseDao().deleteById(id) }; notice = "گلخانه حذف شد." } })
                Tab.SENSORS -> SensorMonitoringPage(greenhouses, accessToken)
                Tab.CROP -> CropPage(greenhouses, cycles, onSave = { g, c, a, p, n ->
                    scope.launch { try { val id = UUID.randomUUID().toString(); val item = CropCycleEntity(id, g, c, System.currentTimeMillis(), null, a, p, notes = n); val payload = JSONObject().put("id", id).put("greenhouseId", g).put("cropCode", c).put("plantedAreaSquareMeters", a).put("plantCount", p).put("status", item.status).put("notes", n).put("startDateEpochMillis", item.startDateEpochMillis).toString(); db.insertAndEnqueue(context, "crop_cycle", id, payload) { db.cropCycleDao().insert(item) }; notice = "دوره کشت ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت." } catch (_: Exception) { notice = "ثبت دوره کشت ناموفق بود." } }
                }, onUpdate = { item -> scope.launch { try { val payload = JSONObject().put("id", item.id).put("greenhouseId", item.greenhouseId).put("cropCode", item.cropCode).put("plantedAreaSquareMeters", item.plantedAreaSquareMeters).put("plantCount", item.plantCount).put("status", item.status).put("notes", item.notes).put("startDateEpochMillis", item.startDateEpochMillis).put("expectedHarvestDateEpochMillis", item.expectedHarvestDateEpochMillis).toString(); db.updateAndEnqueue(context, "crop_cycle", item.id, payload) { db.cropCycleDao().upsert(item) }; notice = "دوره کشت ویرایش شد." } catch (_: Exception) { notice = "ویرایش دوره کشت ناموفق بود." } } }, onDelete = { id -> scope.launch { db.deleteAndEnqueue(context, "crop_cycle", id) { db.cropCycleDao().deleteById(id) }; notice = "دوره کشت حذف شد." } })
                Tab.LOG -> ActivityPage(greenhouses, activities, onSave = { g, c, type, title, qty, unit, cost, notes ->
                    scope.launch { try { val id = UUID.randomUUID().toString(); val item = FarmActivityEntity(id, g, null, c, type, title.trim(), qty, unit, cost, notes = notes); val payload = JSONObject().put("id", id).put("greenhouseId", g).put("cropCode", c).put("type", type).put("title", item.title).put("quantity", qty).put("unit", unit).put("cost", cost).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("notes", notes).toString(); db.insertAndEnqueue(context, "farm_activity", id, payload) { db.farmActivityDao().insert(item) }; notice = "عملیات ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت." } catch (_: Exception) { notice = "ثبت عملیات ناموفق بود." } }
                }, onUpdate = { item -> scope.launch { try { val payload = JSONObject().put("id", item.id).put("greenhouseId", item.greenhouseId).put("cropCycleId", item.cropCycleId).put("cropCode", item.cropCode).put("type", item.type).put("title", item.title).put("quantity", item.quantity).put("unit", item.unit).put("cost", item.cost).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("notes", item.notes).toString(); db.updateAndEnqueue(context, "farm_activity", item.id, payload) { db.farmActivityDao().upsert(item) }; notice = "عملیات ویرایش شد." } catch (_: Exception) { notice = "ویرایش عملیات ناموفق بود." } } }, onDelete = { id -> scope.launch { db.deleteAndEnqueue(context, "farm_activity", id) { db.farmActivityDao().deleteById(id) }; notice = "عملیات حذف شد." } })
                Tab.STOCK -> StockPage(stock, onSave = { n, cat, q, u, min ->
                    scope.launch { try { val id = UUID.randomUUID().toString(); val item = InventoryItemEntity(id, n.trim(), cat, q, u, min); val payload = JSONObject().put("id", id).put("name", item.name).put("category", cat).put("quantity", q).put("unit", u).put("minimumQuantity", min).put("updatedAtEpochMillis", item.updatedAtEpochMillis).toString(); db.insertAndEnqueue(context, "inventory_item", id, payload) { db.inventoryDao().insert(item) }; notice = "قلم انبار ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت." } catch (_: Exception) { notice = "نام قلم انبار باید یکتا باشد." } }
                }, onUpdate = { item -> scope.launch { try { val payload = JSONObject().put("id", item.id).put("name", item.name).put("category", item.category).put("quantity", item.quantity).put("unit", item.unit).put("minimumQuantity", item.minimumQuantity).put("updatedAtEpochMillis", item.updatedAtEpochMillis).toString(); db.updateAndEnqueue(context, "inventory_item", item.id, payload) { db.inventoryDao().upsert(item) }; notice = "قلم انبار ویرایش شد." } catch (_: Exception) { notice = "ویرایش قلم انبار ناموفق بود." } } }, onDelete = { id -> scope.launch { db.deleteAndEnqueue(context, "inventory_item", id) { db.inventoryDao().deleteById(id) }; notice = "قلم انبار حذف شد." } })
                Tab.BUSINESS -> {
                TextButton(onClick = { tab = Tab.SETTINGS }) { Text("بازگشت به تنظیمات") }
                CrmErpPage(if (SessionStore(context).isLocalProfile()) null else currentUser, businessRecords, businessTombstones, localProfileId = if (SessionStore(context).isLocalProfile()) currentUser else null, onLegacySave = { type, title, description, amount ->
                    scope.launch { try {
                        val id = UUID.randomUUID().toString()
                        val now = System.currentTimeMillis()
                        val payload = JSONObject().put("id", id).put("recordType", type).put("title", title)
                            .put("description", description).put("amount", amount).put("status", "LOCAL_DRAFT")
                            .put("createdAtEpochMillis", now).toString()
                        val item = BusinessRecordEntity(id, type, title, "LOCAL_DRAFT", payload, now)
                        db.insertAndEnqueue(context, type, id, payload) { db.businessRecordDao().insert(item) }
                        notice = "رکورد ذخیره شد و در صف همگام‌سازی قرار گرفت."
                    } catch (_: Exception) { notice = "ذخیره رکورد ناموفق بود؛ اطلاعات را بررسی کنید." } }
                }, onNotice = { notice = it })
                CrmPanel(context, greenhouses, cycles)
                OrderPanel(context)
                }
                Tab.MONEY -> {
                FinancePage(finance, balance, onSave = { type, cat, amount, desc ->
                    scope.launch { try { val id = UUID.randomUUID().toString(); val item = FinancialEntryEntity(id, null, type, cat, amount, description = desc); val payload = JSONObject().put("id", id).put("type", type).put("category", cat).put("amount", amount).put("currency", item.currency).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("description", desc).toString(); db.insertAndEnqueue(context, "financial_entry", id, payload) { db.financeDao().insert(item) }; notice = "سند مالی ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت." } catch (_: Exception) { notice = "ثبت سند مالی ناموفق بود." } }
                }, onUpdate = { item -> scope.launch { try { val payload = JSONObject().put("id", item.id).put("greenhouseId", item.greenhouseId).put("type", item.type).put("category", item.category).put("amount", item.amount).put("currency", item.currency).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("description", item.description).toString(); db.updateAndEnqueue(context, "financial_entry", item.id, payload) { db.financeDao().upsert(item) }; notice = "سند مالی ویرایش شد." } catch (_: Exception) { notice = "ویرایش سند مالی ناموفق بود." } } }, onDelete = { id -> scope.launch { db.deleteAndEnqueue(context, "financial_entry", id) { db.financeDao().deleteById(id) }; notice = "سند مالی حذف شد." } })
                LedgerPanel(context, accountRole)
                }
                }
            }
        }
    }
}

private fun entityTypeLabel(type: String): String = when (type) {
    "greenhouse" -> "گلخانه"
    "crop_cycle" -> "دوره کشت"
    "farm_activity" -> "عملیات زراعی"
    "inventory_item" -> "کالای انبار"
    "financial_entry" -> "تراکنش مالی"
    else -> "رکورد کسب‌وکار"
}

/** One readable line for a queued change, so the user does not have to read a raw entity id. */
private fun conflictLabel(change: SyncInboxEntity): String {
    val payload = JSONObject(SyncPayloadCipher.decrypt(change.encryptedPayload))
    val title = listOf("name", "title", "subject", "cropCode")
        .firstNotNullOfOrNull { key -> payload.optString(key).takeIf { it.isNotBlank() } }
    return entityTypeLabel(change.entityType) + " • " + (title ?: change.entityId.take(8))
}

@Composable
private fun GitHubBackupPanel(db: AgroDatabase) {
    val scope = rememberCoroutineScope()
    var repository by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(
            "پشتیبان با گذرواژه خودتان رمزگذاری و در یک ریپوی خصوصی گیت‌هاب ذخیره می‌شود؛ برای بازیابی روی گوشی دیگر همان گذرواژه لازم است.",
        )
    }

    fun problem(): String? = when {
        !GitHubBackup.isValidRepository(repository) -> "نام ریپو را به شکل owner/repo وارد کنید."
        !GitHubBackup.isValidToken(token) -> "توکن گیت‌هاب (حداقل ۲۰ نویسه، بدون فاصله) را وارد کنید."
        passphrase.length < PortableBackupCipher.MIN_PASSPHRASE ->
            "گذرواژه پشتیبان باید حداقل ${PortableBackupCipher.MIN_PASSPHRASE} نویسه باشد."
        passphrase != repeated -> "تکرار گذرواژه یکسان نیست."
        else -> null
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("پشتیبان‌گیری روی گیت‌هاب (بدون سرور)", fontWeight = FontWeight.Bold)
        Text(status, color = Muted, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(
            repository,
            { repository = it },
            label = { Text("ریپوی خصوصی (owner/repo)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            token,
            { token = it },
            label = { Text("توکن گیت‌هاب با دسترسی Contents: Read and write") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            passphrase,
            { passphrase = it },
            label = { Text("گذرواژه پشتیبان (حداقل ${PortableBackupCipher.MIN_PASSPHRASE} نویسه)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            repeated,
            { repeated = it },
            label = { Text("تکرار گذرواژه پشتیبان") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = {
                val issue = problem()
                if (issue != null) {
                    status = issue
                } else {
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val dump = LocalBackup.exportDump(db)
                                val envelope = PortableBackupCipher.encrypt(dump, passphrase)
                                GitHubBackup.push(token, repository, GitHubBackup.newFileName(), envelope)
                            }.getOrElse { GitHubBackup.Outcome(false, it.message ?: "ساخت پشتیبان ناموفق بود.") }
                        }
                        status = result.message
                        busy = false
                    }
                }
            }) { Text(if (busy) "در حال ارسال…" else "ارسال پشتیبان") }
            OutlinedButton(enabled = !busy, onClick = {
                val issue = problem()
                if (issue != null) {
                    status = issue
                } else {
                    confirmRestore = true
                    status = "بازیابی، داده‌های محلی این دستگاه را با آخرین پشتیبان گیت‌هاب جایگزین می‌کند."
                }
            }) { Text("بازیابی از گیت‌هاب") }
        }
        if (confirmRestore) {
            Text(
                "همه ردیف‌های محلی با آخرین پشتیبان جایگزین می‌شوند؛ اگر داده تازه‌ای روی این دستگاه دارید، اول پشتیبان بگیرید.",
                color = Color(0xFFFFD180),
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = {
                    confirmRestore = false
                    busy = true
                    scope.launch {
                        status = withContext(Dispatchers.IO) {
                            runCatching {
                                val latest = GitHubBackup.pullLatest(token, repository)
                                val content = latest.content
                                if (!latest.ok) {
                                    latest.message
                                } else if (content.isNullOrBlank()) {
                                    latest.message
                                } else {
                                    val dump = PortableBackupCipher.decrypt(content, passphrase)
                                    val rows = LocalBackup.restoreDump(db, dump)
                                    "بازیابی از ${latest.fileName} انجام شد: $rows ردیف بازگردانی شد."
                                }
                            }.getOrElse { it.message ?: "بازیابی ناموفق بود." }
                        }
                        busy = false
                    }
                }) { Text("تأیید بازیابی") }
                OutlinedButton(enabled = !busy, onClick = { confirmRestore = false }) { Text("انصراف") }
            }
        }
        Text(
            "توکن فقط در حافظه همین صفحه نگه داشته می‌شود و ذخیره نمی‌شود. ریپو باید خصوصی باشد؛ فایل ذخیره‌شده رمزگذاری‌شده است.",
            color = Muted,
            style = MaterialTheme.typography.bodySmall
        )
    }
}
@Composable
private fun BackupPanel(context: android.content.Context, db: AgroDatabase) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("پشتیبان‌گیری رمزگذاری‌شده از همه اطلاعات همین دستگاه.") }
    var busy by remember { mutableStateOf(false) }
    val createBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            status = runCatching {
                val snapshot = LocalBackup.export(context, db)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(snapshot.toByteArray(Charsets.UTF_8)) }
                        ?: error("نوشتن فایل ممکن نشد")
                }
                "فایل پشتیبان ساخته و ذخیره شد."
            }.getOrElse { "ساخت پشتیبان ناموفق بود: ${it.message}" }
            busy = false
        }
    }
    val openBackup = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            status = runCatching {
                val saved = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error("خواندن فایل ممکن نشد")
                }
                val rows = LocalBackup.restore(context, db, saved)
                "بازیابی کامل شد: $rows ردیف بازگردانی شد."
            }.getOrElse { "بازیابی ناموفق بود: ${it.message}" }
            busy = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("پشتیبان‌گیری و بازیابی", fontWeight = FontWeight.Bold)
        Text(status, color = Muted, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = { createBackup.launch("molido-agro-backup.json") }) { Text("ساخت فایل پشتیبان") }
            OutlinedButton(enabled = !busy, onClick = { openBackup.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("بازیابی از فایل") }
        }
        Text("بازیابی، اطلاعات فعلی این دستگاه را با محتوای فایل جایگزین می‌کند.", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SyncInboxPanel(context: android.content.Context, db: AgroDatabase) {
    val changes by db.syncInboxDao().observePending().collectAsState(initial = emptyList())
    val labels = remember { mutableStateMapOf<String, String>() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(changes) {
        for (change in changes) {
            if (labels.containsKey(change.id)) continue
            val label = withContext(Dispatchers.IO) { runCatching { conflictLabel(change) }.getOrNull() }
            if (label != null) labels[change.id] = label
        }
    }
    if (changes.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("تغییرات دریافتی و تعارض‌ها (${changes.size})", fontWeight = FontWeight.Bold)
        changes.forEach { change ->
            Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("${labels[change.id] ?: entityTypeLabel(change.entityType)} • نسخه سرور ${change.serverVersion}")
                    Text(if (change.state == "CONFLICT") "تعارض با تغییر محلی" else "نسخه دریافتی آماده بررسی", color = Muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { scope.launch { runCatching { SyncConflictResolver(context, db).acceptServerVersion(change) } } }) { Text("پذیرش نسخه سرور") }
                        if (change.state == "CONFLICT") {
                            OutlinedButton(onClick = { scope.launch { runCatching { SyncConflictResolver(context, db).keepLocalVersion(change) } } }) { Text("حفظ نسخه دستگاه") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerPanel(context: android.content.Context) {
    var current by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        current = withContext(Dispatchers.IO) { ServerConfig.baseUrl(context) }
    }
    val configured = current.isNotBlank()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        Text("اتصال به سرور همگام‌سازی", fontWeight = FontWeight.Bold)
        Text(
            if (configured) "سرور فعال: $current" else "سروری تنظیم نشده است؛ داده‌ها فقط روی همین دستگاه ذخیره می‌شوند.",
            color = if (configured) Muted else Color(0xFFF0C36D),
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            draft,
            { draft = it },
            label = { Text("آدرس سرور، مثلاً https://molido.example.com") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                status = if (ServerConfig.save(context, draft)) {
                    current = ServerConfig.baseUrl(context)
                    draft = ""
                    "آدرس سرور ذخیره شد؛ اکنون می‌توانید حساب بسازید یا وارد شوید."
                } else {
                    "آدرس معتبر نیست: باید https باشد (یا http فقط برای 127.0.0.1 و localhost)."
                }
            }) { Text("ذخیره آدرس") }
            if (configured) {
                TextButton(onClick = {
                    ServerConfig.clear(context)
                    current = ServerConfig.baseUrl(context)
                    status = "آدرس ذخیره‌شده پاک شد."
                }) { Text("پاک کردن") }
            }
        }
        if (status.isNotBlank()) Text(status, color = Muted, style = MaterialTheme.typography.bodySmall)
        Text(
            "حساب و همگام‌سازی روی سرور خودتان ذخیره می‌شوند؛ برای راه‌اندازی سرور، مسیر docs/LAN_DEPLOYMENT_AND_RECOVERY.md را ببینید.",
            color = Muted,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun AuthPanel(
    context: android.content.Context,
    db: AgroDatabase,
    boundAccount: String?,
    onRoleChanged: (AccountRole?) -> Unit,
    onAuthChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val session = remember(context) { SessionStore(context) }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var currentPassword by remember { mutableStateOf("") }
    var nextPassword by remember { mutableStateOf("") }
    var passwordStatus by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("در حال بررسی وضعیت حساب…") }
    var role by remember { mutableStateOf<AccountRole?>(null) }
    LaunchedEffect(session) {
        status = withContext(Dispatchers.IO) {
            when {
                session.isLocalProfile() -> "حالت محلی فعال است (بدون سرور)؛ داده‌ها فقط روی همین دستگاه ذخیره می‌شوند."
                session.userId() != null -> "حساب متصل: ${session.userId()}"
                else -> "برای همگام‌سازی، وارد حساب شوید یا حساب بسازید؛ بدون سرور هم پروفایل محلی ممکن است."
            }
        }
        val cached = withContext(Dispatchers.IO) { AccountRole.parse(session.role()) }
        if (cached != null) role = cached
        // The role gates approvals on the server; refresh it so the panel never promises more
        // than the account can do. A failure keeps whatever was cached.
        if (withContext(Dispatchers.IO) { !session.isLocalProfile() && session.accessToken() != null }) {
            val remote = withContext(Dispatchers.IO) { runCatching { AuthRepository(context).refreshProfile() }.getOrNull() }
            if (remote != null) role = remote
        }
        onRoleChanged(role)
    }
    var busy by remember { mutableStateOf(false) }
    var switchPreview by remember { mutableStateOf<AccountSwitch.Preview?>(null) }
    var switching by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(horizontal = 16.dp)) {
        Text(status, color = Muted, style = MaterialTheme.typography.bodySmall)
        if (boundAccount != null && boundAccount != session.userId()) {
            val label = if (boundAccount.startsWith(LOCAL_PROFILE_PREFIX)) "پروفایل محلی" else boundAccount
            Text(
                "این دستگاه به «$label» متصل است و برای جلوگیری از افشای داده‌ها، ورود حساب دیگر مسدود می‌شود.",
                color = Muted,
                style = MaterialTheme.typography.bodySmall
            )
            val preview = switchPreview
            if (preview == null) {
                OutlinedButton(enabled = !switching, onClick = {
                    switching = true
                    scope.launch {
                        switchPreview = withContext(Dispatchers.IO) {
                            runCatching { AccountSwitch.preview(context, db, BusinessLocalStore.get(context)) }.getOrNull()
                        }
                        switching = false
                    }
                }) { Text(if (switching) "در حال بررسی داده‌های محلی…" else "تغییر حساب این دستگاه") }
            } else {
                val pending = when {
                    !preview.hasUnsyncedWork -> ""
                    else -> " این پاک‌سازی شامل ${preview.outstandingSyncOperations} عملیات همگام‌نشده و ${preview.pendingBusinessRecords} رکورد CRM/ERP در انتظار ارسال هم می‌شود."
                }
                Text(
                    "همه داده‌های محلی این دستگاه پاک می‌شود و این کار بازگشت‌پذیر نیست.$pending پیش از ادامه، در صورت نیاز از بخش پشتیبان‌گیری نسخه تهیه کنید.",
                    color = Color(0xFFFFD180),
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !switching, onClick = {
                        switching = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching { AccountSwitch.switchAccount(context, db, BusinessLocalStore.get(context)) }
                            }
                            status = result.fold(
                                { "داده‌های محلی پاک شد؛ اکنون می‌توانید وارد حساب جدید شوید یا پروفایل محلی بسازید." },
                                { it.message ?: "پاک‌سازی ناموفق بود." }
                            )
                            switchPreview = null
                            switching = false
                            onAuthChanged()
                        }
                    }) { Text("پاک کردن و تغییر حساب") }
                    OutlinedButton(enabled = !switching, onClick = { switchPreview = null }) { Text("انصراف") }
                }
            }
        }
        OutlinedTextField(user, { user = it }, label = { Text("نام کاربری") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(password, { password = it }, label = { Text("گذرواژه (حداقل ۱۲ نویسه)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !busy, onClick = {
                when {
                    !user.trim().matches(Regex("[A-Za-z0-9_.-]{3,64}")) -> status = "نام کاربری باید ۳ تا ۶۴ نویسه و شامل حروف انگلیسی، عدد، نقطه، خط تیره یا زیرخط باشد."
                    password.length !in 12..256 -> status = "گذرواژه باید حداقل ۱۲ نویسه داشته باشد."
                    else -> {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { AuthRepository(context).login(user.trim(), password) }
                        status = "ورود موفق؛ همگام‌سازی زمان‌بندی شد."
                        password = ""
                        onAuthChanged()
                    } catch (e: Exception) { status = e.message ?: "ورود ناموفق بود." }
                    busy = false
                }
                    }
                }
            }) { Text("ورود") }
            OutlinedButton(enabled = !busy, onClick = {
                when {
                    !user.trim().matches(Regex("[A-Za-z0-9_.-]{3,64}")) -> status = "نام کاربری باید ۳ تا ۶۴ نویسه و شامل حروف انگلیسی، عدد، نقطه، خط تیره یا زیرخط باشد."
                    password.length !in 12..256 -> status = "گذرواژه باید حداقل ۱۲ نویسه داشته باشد."
                    else -> {
                busy = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { AuthRepository(context).register(user.trim(), password) }
                        status = "حساب ساخته شد و ورود انجام شد."
                        password = ""
                        onAuthChanged()
                    } catch (e: Exception) { status = e.message ?: "ثبت‌نام ناموفق بود." }
                    busy = false
                }
                    }
                }
            }) { Text("ساخت حساب") }
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    status = withContext(Dispatchers.IO) {
                        runCatching {
                            val bound = db.appMetadataDao().value("bound_account_id")
                            when {
                                session.userId() != null -> "این دستگاه از قبل حساب فعال دارد."
                                bound != null && bound.startsWith(LOCAL_PROFILE_PREFIX) -> {
                                    session.saveLocalProfile(bound)
                                    "حالت محلی دوباره فعال شد؛ داده‌ها فقط روی همین دستگاه می‌مانند."
                                }
                                bound != null -> "این دستگاه به حساب دیگری متصل است؛ برای دیدن داده‌ها با همان حساب وارد شوید."
                                else -> {
                                    val id = LOCAL_PROFILE_PREFIX + java.util.UUID.randomUUID()
                                    db.bindToAccount(id)
                                    session.saveLocalProfile(id)
                                    "پروفایل محلی ساخته شد؛ همه داده‌ها بدون سرور و فقط روی همین دستگاه ذخیره می‌شوند."
                                }
                            }
                        }.getOrElse { "ساخت پروفایل محلی ناموفق بود: ${it.message}" }
                    }
                    busy = false
                    onAuthChanged()
                }
            }) { Text("شروع بدون سرور") }
            role?.let {
                Text(
                    "نقش حساب: ${it.label} — " +
                        if (it.canApproveFinances) {
                            "اجازه تأییدسندهای مالی را دارد."
                        } else {
                            "اجازه تأیید مالی ندارد؛ تأیید سندها را سرپرست یا حسابدار انجام می‌دهد."
                        },
                    color = if (it.canApproveFinances) Color(0xFF9BE0B1) else Color(0xFFF0C36D),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (session.userId() != null) {
                Text("تغییر گذرواژه", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                OutlinedTextField(currentPassword, { currentPassword = it }, label = { Text("گذرواژه فعلی") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(nextPassword, { nextPassword = it }, label = { Text("گذرواژه جدید (حداقل ۱۲ نویسه)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = !busy, onClick = {
                    when {
                        nextPassword.length !in 12..256 -> passwordStatus = "گذرواژه جدید باید بین ۱۲ و ۲۵۶ نویسه باشد."
                        nextPassword == currentPassword -> passwordStatus = "گذرواژه جدید با گذرواژه فعلی یکسان است."
                        else -> {
                            busy = true
                            scope.launch {
                                passwordStatus = withContext(Dispatchers.IO) {
                                    runCatching { AuthRepository(context).changePassword(currentPassword, nextPassword) }
                                        .fold(
                                            { "گذرواژه تغییر کرد؛ از این پس با گذرواژه جدید وارد شوید." },
                                            { it.message ?: "تغییر گذرواژه ناموفق بود." },
                                        )
                                }
                                currentPassword = ""
                                nextPassword = ""
                                busy = false
                            }
                        }
                    }
                }) { Text("ذخیره گذرواژه جدید") }
                if (passwordStatus.isNotBlank()) {
                    Text(passwordStatus, color = Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (session.userId() != null) {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        status = withContext(Dispatchers.IO) {
                            runCatching { AuthRepository(context).signOut() }
                                .fold({ "از حساب خارج شدید و توکن روی سرور باطل شد." }, { "خروج محلی انجام شد." })
                        }
                        role = null
                        onRoleChanged(null)
                        busy = false
                        onAuthChanged()
                    }
                }) { Text("خروج") }
            }
        }
    }
}

private const val LOCAL_PROFILE_PREFIX = "local-"

private fun tabIcon(t: Tab) = when (t) { Tab.HOME -> "⌂"; Tab.GREENHOUSE -> "🏡"; Tab.SENSORS -> "🌡"; Tab.CROP -> "🌱"; Tab.LOG -> "☑"; Tab.STOCK -> "▣"; Tab.MONEY -> "◉"; Tab.SETTINGS -> "⚙"; Tab.BUSINESS -> "CRM" }

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(11.dp), content = content)
}

@Composable
private fun Heading(text: String) { Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 5.dp)) }

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
private fun PanelCard(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Text(text, modifier = Modifier.padding(14.dp), color = Color.White)
    }
}

@Composable
private fun Metric(title: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(13.dp)) { Text(title, color = Muted, style = MaterialTheme.typography.bodySmall); Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun HomePage(g: Int, c: Int, a: Int, s: Int, balance: Double, versionName: String, versionCode: Int) {
    Page {
        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF285940)), shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("فضای کشت شما", color = Color(0xFFBDE9C9), style = MaterialTheme.typography.labelLarge)
                Text("به مولیدو آگرو خوش آمدید", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = Color.White)
                Text("اطلاعات مزرعه ابتدا روی دستگاه ذخیره می‌شود و بدون اینترنت در دسترس است.", color = Color(0xFFE0F2E5), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Heading("نمای کلی مزرعه")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Metric("گلخانه‌ها", g.toString(), Modifier.weight(1f)); Metric("دوره‌های فعال کشت", c.toString(), Modifier.weight(1f)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Metric("سوابق عملیات", a.toString(), Modifier.weight(1f)); Metric("اقلام انبار", s.toString(), Modifier.weight(1f)) }
        Metric("تراز مالی ثبت‌شده (ریال)", balance.asMoney(), Modifier.fillMaxWidth())
        Heading("درباره برنامه")
        PanelCard("مدیریت گلخانه، کشت، عملیات، انبار و امور مالی در یک فضای فارسی.\nنسخه $versionName • ساخت $versionCode")
        Text("تشخیص تصویری و توصیه‌های هوشمند تا زمان اتصال مدل معتبر و آزمون میدانی، فعال محسوب نمی‌شوند.", color = Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun GreenhousePage(items: List<GreenhouseEntity>, onSave: (String, Double, String) -> Unit, onUpdate: (GreenhouseEntity) -> Unit, onDelete: (String) -> Unit) {
    var name by remember { mutableStateOf("") }; var area by remember { mutableStateOf("") }; var location by remember { mutableStateOf("") }
    Page {
        Heading("ثبت گلخانه")
        Field("نام گلخانه", name) { name = it }
        Field("مساحت (مترمربع)", area) { area = it }
        Text("مساحت گلخانه باید بین ۱٬۰۰۰ تا ۵٬۰۰۰ مترمربع باشد.", color = Muted, style = MaterialTheme.typography.bodySmall)
        Field("موقعیت یا توضیحات", location) { location = it }
        Button(onClick = { onSave(name, area.localizedDoubleOrNull()!!, location); name = ""; area = ""; location = "" }, enabled = name.isNotBlank() && (area.localizedDoubleOrNull()?.let { it.isFinite() && it in 1000.0..5000.0 } == true), modifier = Modifier.fillMaxWidth()) { Text("ذخیره گلخانه") }
        Heading("گلخانه‌های ثبت‌شده (${items.size})")
        if (items.isEmpty()) PanelCard("هنوز گلخانه‌ای ثبت نشده است.")
        items.forEach { item ->
            var editing by remember(item.id) { mutableStateOf(false) }
            var editName by remember(item.id) { mutableStateOf(item.name) }
            var editArea by remember(item.id) { mutableStateOf(item.areaSquareMeters.toString()) }
            var editLocation by remember(item.id) { mutableStateOf(item.location) }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PanelCard("${item.name}\nمساحت: ${item.areaSquareMeters.asMoney()} مترمربع\n${item.location}")
                if (editing) {
                    Field("نام گلخانه", editName) { editName = it }
                    Field("مساحت", editArea) { editArea = it }
                    Field("موقعیت", editLocation) { editLocation = it }
                    Button(enabled = editName.isNotBlank() && (editArea.localizedDoubleOrNull()?.let { it.isFinite() && it in 1000.0..5000.0 } == true), onClick = { onUpdate(item.copy(name = editName.trim(), areaSquareMeters = editArea.localizedDoubleOrNull()!!, location = editLocation.trim())); editing = false }) { Text("ذخیره ویرایش") }
                }
                Row { TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن ویرایش" else "ویرایش") }; TextButton(onClick = { onDelete(item.id) }) { Text("حذف") } }
            }
        }
    }
}

@Composable
private fun CropPage(greenhouses: List<GreenhouseEntity>, cycles: List<CropCycleEntity>, onSave: (String, String, Double, Int?, String) -> Unit, onUpdate: (CropCycleEntity) -> Unit, onDelete: (String) -> Unit) {
    var greenhouse by remember(greenhouses) { mutableStateOf(greenhouses.firstOrNull()?.id.orEmpty()) }
    var crop by remember { mutableStateOf(CropCatalog.initialCrops.first().code) }
    var area by remember { mutableStateOf("") }; var plants by remember { mutableStateOf("") }; var notes by remember { mutableStateOf("") }
    var gMenu by remember { mutableStateOf(false) }; var cMenu by remember { mutableStateOf(false) }
    Page {
        Heading("ثبت دوره کشت")
        Box {
            TextButton(onClick = { gMenu = true }) { Text(greenhouses.firstOrNull { it.id == greenhouse }?.name ?: "انتخاب گلخانه") }
            DropdownMenu(gMenu, { gMenu = false }) { greenhouses.forEach { item -> DropdownMenuItem(text = { Text(item.name) }, onClick = { greenhouse = item.id; gMenu = false }) } }
        }
        Box {
            TextButton(onClick = { cMenu = true }) { Text(CropCatalog.find(crop)?.persianName ?: "انتخاب محصول") }
            DropdownMenu(cMenu, { cMenu = false }) { CropCatalog.initialCrops.forEach { item -> DropdownMenuItem(text = { Text(item.persianName) }, onClick = { crop = item.code; cMenu = false }) } }
        }
        Field("مساحت زیر کشت (مترمربع)", area) { area = it }
        Field("تعداد بوته (اختیاری)", plants) { plants = it }
        Field("یادداشت", notes) { notes = it }
        Button(onClick = { onSave(greenhouse, crop, area.localizedDoubleOrNull()!!, plants.localizedIntOrNull(), notes); area = ""; plants = ""; notes = "" }, enabled = greenhouse.isNotBlank() && (area.localizedDoubleOrNull()?.let { value -> value.isFinite() && value > 0.0 && value <= (greenhouses.firstOrNull { it.id == greenhouse }?.areaSquareMeters ?: 0.0) } == true) && (plants.isBlank() || (plants.localizedIntOrNull() ?: -1) >= 0), modifier = Modifier.fillMaxWidth()) { Text("ثبت دوره کشت") }
        Heading("دوره‌ها (${cycles.size})")
        if (cycles.isEmpty()) PanelCard("دوره کشتی ثبت نشده است.")
        cycles.forEach { item ->
            var editing by remember(item.id) { mutableStateOf(false) }
            var editArea by remember(item.id) { mutableStateOf(item.plantedAreaSquareMeters.toString()) }
            var editPlants by remember(item.id) { mutableStateOf(item.plantCount?.toString().orEmpty()) }
            var editNotes by remember(item.id) { mutableStateOf(item.notes) }
            val gh = greenhouses.firstOrNull { it.id == item.greenhouseId }?.name ?: "گلخانه نامشخص"
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PanelCard("${CropCatalog.find(item.cropCode)?.persianName ?: item.cropCode} • $gh\n${item.plantedAreaSquareMeters.asMoney()} مترمربع • ${if (item.status == "ACTIVE") "فعال" else item.status}")
                if (editing) {
                    Field("مساحت زیر کشت", editArea) { editArea = it }; Field("تعداد بوته", editPlants) { editPlants = it }; Field("یادداشت", editNotes) { editNotes = it }
                    Button(enabled = editArea.localizedDoubleOrNull()?.let { it.isFinite() && it > 0 && it <= (greenhouses.firstOrNull { g -> g.id == item.greenhouseId }?.areaSquareMeters ?: 0.0) } == true && (editPlants.isBlank() || (editPlants.localizedIntOrNull() ?: -1) >= 0), onClick = { onUpdate(item.copy(plantedAreaSquareMeters = editArea.localizedDoubleOrNull()!!, plantCount = editPlants.localizedIntOrNull(), notes = editNotes)); editing = false }) { Text("ذخیره ویرایش") }
                }
                Row { TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن ویرایش" else "ویرایش") }; TextButton(onClick = { onDelete(item.id) }) { Text("حذف") } }
            }
        }
    }
}

@Composable
private fun ActivityPage(greenhouses: List<GreenhouseEntity>, items: List<FarmActivityEntity>, onSave: (String?, String?, String, String, Double?, String?, Double?, String) -> Unit, onUpdate: (FarmActivityEntity) -> Unit, onDelete: (String) -> Unit) {
    val types = listOf("IRRIGATION" to "آبیاری", "FERTILIZER" to "کوددهی", "PEST_CONTROL" to "کنترل آفات", "HARVEST" to "برداشت", "OBSERVATION" to "بازدید و پایش", "OTHER" to "سایر")
    var type by remember { mutableStateOf(types.first().first) }; var greenhouse by remember(greenhouses) { mutableStateOf(greenhouses.firstOrNull()?.id.orEmpty()) }
    var title by remember { mutableStateOf("") }; var qty by remember { mutableStateOf("") }; var unit by remember { mutableStateOf("لیتر") }; var cost by remember { mutableStateOf("") }; var notes by remember { mutableStateOf("") }
    var typeMenu by remember { mutableStateOf(false) }; var gMenu by remember { mutableStateOf(false) }
    Page {
        Heading("ثبت عملیات کشاورزی")
        Box {
            TextButton(onClick = { typeMenu = true }) { Text(types.first { it.first == type }.second) }
            DropdownMenu(typeMenu, { typeMenu = false }) { types.forEach { t -> DropdownMenuItem(text = { Text(t.second) }, onClick = { type = t.first; typeMenu = false }) } }
        }
        Box {
            TextButton(onClick = { gMenu = true }) { Text(greenhouses.firstOrNull { it.id == greenhouse }?.name ?: "بدون انتخاب گلخانه") }
            DropdownMenu(gMenu, { gMenu = false }) {
                DropdownMenuItem(text = { Text("بدون انتخاب") }, onClick = { greenhouse = ""; gMenu = false })
                greenhouses.forEach { g -> DropdownMenuItem(text = { Text(g.name) }, onClick = { greenhouse = g.id; gMenu = false }) }
            }
        }
        Field("شرح عملیات", title) { title = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Column(Modifier.weight(1f)) { Field("مقدار", qty) { qty = it } }; Column(Modifier.weight(1f)) { Field("واحد", unit) { unit = it } } }
        Field("هزینه (ریال، اختیاری)", cost) { cost = it }
        Field("یادداشت", notes) { notes = it }
        Button(onClick = { onSave(greenhouse.ifBlank { null }, null, type, title, qty.localizedDoubleOrNull(), unit, cost.localizedDoubleOrNull(), notes); title = ""; qty = ""; cost = ""; notes = "" }, enabled = title.isNotBlank() && (qty.isBlank() || (qty.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true)) && (cost.isBlank() || (cost.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true)), modifier = Modifier.fillMaxWidth()) { Text("ثبت عملیات") }
        Heading("سوابق اخیر")
        if (items.isEmpty()) PanelCard("عملیاتی ثبت نشده است.")
        items.forEach { item ->
            var editing by remember(item.id) { mutableStateOf(false) }
            var editTitle by remember(item.id) { mutableStateOf(item.title) }
            var editQuantity by remember(item.id) { mutableStateOf(item.quantity?.toString().orEmpty()) }
            var editCost by remember(item.id) { mutableStateOf(item.cost?.toString().orEmpty()) }
            var editNotes by remember(item.id) { mutableStateOf(item.notes) }
            val label = types.firstOrNull { it.first == item.type }?.second ?: item.type
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PanelCard("$label • ${item.title}\n${item.quantity?.let { it.asMoney() + " " + (item.unit ?: "") } ?: "بدون مقدار"}${item.cost?.let { " • هزینه ${it.asMoney()} ریال" } ?: ""}\n${item.notes}")
                if (editing) {
                    Field("شرح عملیات", editTitle) { editTitle = it }; Field("مقدار", editQuantity) { editQuantity = it }; Field("هزینه", editCost) { editCost = it }; Field("یادداشت", editNotes) { editNotes = it }
                    Button(enabled = editTitle.isNotBlank() && (editQuantity.isBlank() || editQuantity.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true) && (editCost.isBlank() || editCost.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true), onClick = { onUpdate(item.copy(title = editTitle.trim(), quantity = editQuantity.localizedDoubleOrNull(), cost = editCost.localizedDoubleOrNull(), notes = editNotes)); editing = false }) { Text("ذخیره ویرایش") }
                }
                Row { TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن ویرایش" else "ویرایش") }; TextButton(onClick = { onDelete(item.id) }) { Text("حذف") } }
            }
        }
    }
}

@Composable
private fun StockPage(items: List<InventoryItemEntity>, onSave: (String, String, Double, String, Double) -> Unit, onUpdate: (InventoryItemEntity) -> Unit, onDelete: (String) -> Unit) {
    var name by remember { mutableStateOf("") }; var category by remember { mutableStateOf("کود و تغذیه") }; var quantity by remember { mutableStateOf("") }; var unit by remember { mutableStateOf("کیلوگرم") }; var minimum by remember { mutableStateOf("0") }
    Page {
        Heading("افزودن نهاده به انبار")
        Field("نام قلم", name) { name = it }; Field("دسته‌بندی", category) { category = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Column(Modifier.weight(1f)) { Field("موجودی", quantity) { quantity = it } }; Column(Modifier.weight(1f)) { Field("واحد", unit) { unit = it } } }
        Field("حداقل موجودی هشدار", minimum) { minimum = it }
        Button(onClick = { onSave(name, category, quantity.localizedDoubleOrNull()!!, unit, minimum.localizedDoubleOrNull() ?: 0.0); name = ""; quantity = "" }, enabled = name.isNotBlank() && (quantity.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true) && (minimum.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true), modifier = Modifier.fillMaxWidth()) { Text("ثبت قلم انبار") }
        Heading("موجودی (${items.size})")
        if (items.isEmpty()) PanelCard("انبار خالی است.")
        items.forEach { item ->
            var editing by remember(item.id) { mutableStateOf(false) }
            var editName by remember(item.id) { mutableStateOf(item.name) }
            var editCategory by remember(item.id) { mutableStateOf(item.category) }
            var editQuantity by remember(item.id) { mutableStateOf(item.quantity.toString()) }
            var editMinimum by remember(item.id) { mutableStateOf(item.minimumQuantity.toString()) }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PanelCard("${item.name} • ${item.quantity.asMoney()} ${item.unit}\n${item.category} • حداقل ${item.minimumQuantity.asMoney()}${if (item.quantity <= item.minimumQuantity) "\nهشدار: موجودی به حداقل رسیده" else ""}")
                if (editing) {
                    Field("نام قلم", editName) { editName = it }; Field("دسته‌بندی", editCategory) { editCategory = it }; Field("موجودی", editQuantity) { editQuantity = it }; Field("حداقل موجودی", editMinimum) { editMinimum = it }
                    Button(enabled = editName.isNotBlank() && editQuantity.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true && editMinimum.localizedDoubleOrNull()?.let { it.isFinite() && it >= 0 } == true, onClick = { onUpdate(item.copy(name = editName.trim(), category = editCategory.trim(), quantity = editQuantity.localizedDoubleOrNull()!!, minimumQuantity = editMinimum.localizedDoubleOrNull()!!, updatedAtEpochMillis = System.currentTimeMillis())); editing = false }) { Text("ذخیره ویرایش") }
                }
                Row { TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن ویرایش" else "ویرایش") }; TextButton(onClick = { onDelete(item.id) }) { Text("حذف") } }
            }
        }
    }
}

@Composable
private fun FinancePage(items: List<FinancialEntryEntity>, balance: Double, onSave: (String, String, Double, String) -> Unit, onUpdate: (FinancialEntryEntity) -> Unit, onDelete: (String) -> Unit) {
    var type by remember { mutableStateOf("EXPENSE") }; var category by remember { mutableStateOf("نهاده و مواد مصرفی") }; var amount by remember { mutableStateOf("") }; var description by remember { mutableStateOf("") }
    Page {
        Heading("ثبت درآمد و هزینه")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { type = "EXPENSE" }, modifier = Modifier.weight(1f)) { Text(if (type == "EXPENSE") "✓ هزینه" else "هزینه") }
            Button(onClick = { type = "INCOME" }, modifier = Modifier.weight(1f)) { Text(if (type == "INCOME") "✓ درآمد" else "درآمد") }
        }
        Field("دسته‌بندی", category) { category = it }; Field("مبلغ به ریال", amount) { amount = it }; Field("شرح", description) { description = it }
        Button(onClick = { onSave(type, category, amount.localizedDoubleOrNull()!!, description); amount = ""; description = "" }, enabled = amount.localizedDoubleOrNull()?.let { it.isFinite() && it > 0.0 } == true, modifier = Modifier.fillMaxWidth()) { Text("ثبت سند مالی") }
        Metric("تراز خالص (ریال)", balance.asMoney(), Modifier.fillMaxWidth())
        Heading("اسناد مالی (${items.size})")
        if (items.isEmpty()) PanelCard("سندی ثبت نشده است.")
        items.forEach { item ->
            var editing by remember(item.id) { mutableStateOf(false) }
            var editCategory by remember(item.id) { mutableStateOf(item.category) }
            var editAmount by remember(item.id) { mutableStateOf(item.amount.toString()) }
            var editDescription by remember(item.id) { mutableStateOf(item.description) }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                PanelCard("${if (item.type == "INCOME") "درآمد" else "هزینه"} • ${item.category}\n${item.amount.asMoney()} ریال\n${item.description}")
                if (editing) {
                    Field("دسته‌بندی", editCategory) { editCategory = it }; Field("مبلغ", editAmount) { editAmount = it }; Field("شرح", editDescription) { editDescription = it }
                    Button(enabled = editCategory.isNotBlank() && editAmount.localizedDoubleOrNull()?.let { it.isFinite() && it > 0 } == true, onClick = { onUpdate(item.copy(category = editCategory.trim(), amount = editAmount.localizedDoubleOrNull()!!, description = editDescription)); editing = false }) { Text("ذخیره ویرایش") }
                }
                Row { TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن ویرایش" else "ویرایش") }; TextButton(onClick = { onDelete(item.id) }) { Text("حذف") } }
            }
        }
    }
}

private fun Double.asMoney(): String = String.format(java.util.Locale("fa", "IR"), "%,.0f", this)
