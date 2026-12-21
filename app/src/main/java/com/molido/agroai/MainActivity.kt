package com.molido.agroai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Agriculture
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Eco
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Grass
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.molido.agroai.data.*
import com.molido.agroai.domain.formatRials
import com.molido.agroai.domain.parseLocalizedDouble
import com.molido.agroai.domain.parseLocalizedRials
import com.molido.agroai.domain.parseLocalizedInt
import com.molido.agroai.domain.CropCatalog
import com.molido.agroai.domain.GreenhouseCatalog
import com.molido.agroai.domain.GreenhouseFormValidation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

private enum class Tab(val title: String, val icon: ImageVector) {
    HOME("خانه", Icons.Rounded.Home),
    GREENHOUSE("گلخانه", Icons.Rounded.Eco),
    CROP("کشت", Icons.Rounded.Grass),
    FINANCE("مالی و فروش", Icons.Rounded.AccountBalanceWallet),
}

private enum class GreenhouseSubTab(val title: String) {
    LIST("گلخانه‌ها"),
    SENSORS("پایش سنسور"),
    DIAGNOSIS("تشخیص بیماری"),
}

private enum class CropSubTab(val title: String) {
    CYCLES("دوره‌های کشت"),
    ACTIVITIES("عملیات روزانه"),
}

private enum class FinanceSubTab(val title: String) {
    FINANCE("حسابداری"),
    CUSTOMERS("مشتریان و فروش"),
    STOCK("انبار نهاده"),
}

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
            MaterialTheme(colorScheme = AgroLightColorScheme) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    AgroApp()
                }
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
    var weatherRevision by remember { mutableIntStateOf(0) }
    var currentUser by remember { mutableStateOf<String?>(null) }
    var boundAccount by remember { mutableStateOf<String?>(null) }
    var accountStateLoaded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        SyncScheduler.schedule(context)
        BusinessSyncScheduler.enqueue(context)
        withContext(Dispatchers.IO) {
            if (ServerConfig.saved(context).isNotBlank() && ServerConfig.saved(context) != ServerConfig.DEFAULT_FREE_CLOUD_URL) {
                ServerConfig.save(context, ServerConfig.DEFAULT_FREE_CLOUD_URL)
            }
        }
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
    val balance by db.financeDao().observeBalance().collectAsState(initial = 0L)
    val businessRecords by db.businessRecordDao().observeAll().collectAsState(initial = emptyList())

    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var greenhouseSubTab by rememberSaveable { mutableStateOf(GreenhouseSubTab.LIST) }
    var cropSubTab by rememberSaveable { mutableStateOf(CropSubTab.CYCLES) }
    var financeSubTab by rememberSaveable { mutableStateOf(FinanceSubTab.FINANCE) }
    var quickCreateTarget by remember { mutableStateOf<String?>(null) }

    var accessToken by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tab, greenhouseSubTab, authRevision, sessionTick) {
        if (tab != Tab.GREENHOUSE || greenhouseSubTab != GreenhouseSubTab.SENSORS) return@LaunchedEffect
        accessToken = withContext(Dispatchers.IO) { SessionStore(context).accessToken() }
    }

    var notice by remember { mutableStateOf("") }
    var accountRole by remember { mutableStateOf<AccountRole?>(null) }

    if (!accountStateLoaded) {
        Surface(modifier = Modifier.fillMaxSize(), color = AgroBackground) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = AgroPrimary)
                    Text("در حال بررسی وضعیت امنیت حساب...", color = AgroMuted, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        return
    }

    if (currentUser == null) {
        AuthGateScreen(
            context = context,
            db = db,
            boundAccount = boundAccount,
            onAuthenticated = {
                authRevision += 1
                scope.launch {
                    currentUser = withContext(Dispatchers.IO) { SessionStore(context).userId() }
                    boundAccount = withContext(Dispatchers.IO) { db.appMetadataDao().value("bound_account_id") }
                }
            },
        )
        return
    }

    BackHandler(enabled = tab != Tab.HOME) { tab = Tab.HOME }

    Scaffold(
        containerColor = AgroBackground,
        topBar = {
            Surface(color = AgroSurface, shadowElevation = 1.dp) {
                Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "مولیدو آگرو",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = AgroPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = "مدیریت هوشمند کشاورزی و گلخانه",
                                style = MaterialTheme.typography.bodySmall,
                                color = AgroMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        AgroBadge(
                            text = if (remember(sessionTick) { SessionStore(context).isLocalProfile() }) "حالت محلی" else "ابری متصل",
                            containerColor = AgroPrimaryContainer,
                            contentColor = AgroOnPrimaryContainer,
                        )
                    }
                    HorizontalDivider(color = AgroOutline, thickness = 1.dp)
                }
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = AgroSurface,
                tonalElevation = 2.dp,
            ) {
                Tab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = null, modifier = Modifier.size(22.dp)) },
                        label = {
                            Text(
                                text = t.title,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (tab == t) FontWeight.Bold else FontWeight.Medium,
                            )
                        },
                        alwaysShowLabel = true,
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AgroPrimary,
                            selectedTextColor = AgroPrimary,
                            unselectedIconColor = AgroMuted,
                            unselectedTextColor = AgroMuted,
                            indicatorColor = AgroPrimaryContainer,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(remember(tab, greenhouseSubTab, cropSubTab, financeSubTab) { androidx.compose.foundation.ScrollState(0) })
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (notice.isNotBlank()) {
                Surface(
                    color = if (notice.contains("خطا") || notice.contains("ناموفق") || notice.contains("نشد")) AgroErrorContainer else AgroPrimaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = notice,
                        color = if (notice.contains("خطا") || notice.contains("ناموفق") || notice.contains("نشد")) AgroError else AgroOnPrimaryContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                    IconButton(onClick = { notice = "" }) {
                        Icon(Icons.Rounded.Close, contentDescription = "بستن پیام", tint = AgroMuted)
                    }
                    }
                }
            }

            if (true) {
                when (tab) {
                    Tab.HOME -> {
                        GreenhouseWeatherCard(
                            context = context,
                            revision = weatherRevision,
                            greenhouses = greenhouses,
                            activities = activities,
                            onWeatherChanged = { weatherRevision += 1 },
                        )
                        HomeDashboard(
                            greenhouses = greenhouses,
                            cycles = cycles,
                            activities = activities,
                            stock = stock,
                            finance = finance,
                            balance = balance,
                            onNavigateGreenhouses = { tab = Tab.GREENHOUSE; greenhouseSubTab = GreenhouseSubTab.LIST },
                            onNavigateCrops = { tab = Tab.CROP; cropSubTab = CropSubTab.CYCLES },
                            onNavigateFinance = { tab = Tab.FINANCE; financeSubTab = FinanceSubTab.FINANCE },
                            onNavigateStock = { tab = Tab.FINANCE; financeSubTab = FinanceSubTab.STOCK },
                            onQuickActivity = { tab = Tab.CROP; cropSubTab = CropSubTab.ACTIVITIES; quickCreateTarget = "ACTIVITY" },
                            onQuickCrop = { tab = Tab.CROP; cropSubTab = CropSubTab.CYCLES; quickCreateTarget = "CROP" },
                            onQuickFinance = { tab = Tab.FINANCE; financeSubTab = FinanceSubTab.FINANCE; quickCreateTarget = "FINANCE" },
                            onQuickDiagnosis = { tab = Tab.GREENHOUSE; greenhouseSubTab = GreenhouseSubTab.DIAGNOSIS },
                        )
                        CloudLimitedNotice(context)
                        TeamInvitesCard(
                            context = context,
                            greenhouses = greenhouses,
                            authRevision = authRevision,
                        )
                        SyncInboxPanel(context, db)
                        AuthPanel(context, db, boundAccount, onRoleChanged = { accountRole = it }) {
                            authRevision += 1
                            scope.launch {
                                currentUser = withContext(Dispatchers.IO) { SessionStore(context).userId() }
                                boundAccount = withContext(Dispatchers.IO) { db.appMetadataDao().value("bound_account_id") }
                            }
                        }
                        ToolsAccordionCard(context, db)
                        Text(
                            text = "نسخه ${BuildConfig.VERSION_NAME} (ساخت ${BuildConfig.VERSION_CODE}) • سامانه محصولات خوراکی و گلخانه‌ای",
                            style = MaterialTheme.typography.labelSmall,
                            color = AgroMuted,
                        )
                    }
                    Tab.GREENHOUSE -> {
                        AgroSegmentedTabs(
                            tabs = GreenhouseSubTab.values().map { it.title },
                            selectedIndex = greenhouseSubTab.ordinal,
                            onSelect = { greenhouseSubTab = GreenhouseSubTab.values()[it] },
                        )
                        when (greenhouseSubTab) {
                            GreenhouseSubTab.LIST -> {
                                GreenhouseWeatherCard(
                                    context = context,
                                    revision = weatherRevision,
                                    greenhouses = greenhouses,
                                    activities = activities,
                                    onWeatherChanged = { weatherRevision += 1 },
                                )
                                GreenhousePage(
                                items = greenhouses,
                                onSave = { n, a, l, method, primaryCrop, onResult ->
                                    scope.launch {
                                        try {
                                            val id = UUID.randomUUID().toString()
                                            val item = GreenhouseEntity(
                                                id = id,
                                                name = n.trim(),
                                                areaSquareMeters = a,
                                                location = l.trim(),
                                                cultivationMethod = GreenhouseCatalog.normalizeCultivationMethod(method),
                                                primaryCrop = primaryCrop.trim(),
                                            )
                                            val payload = JSONObject()
                                                .put("id", id)
                                                .put("name", item.name)
                                                .put("areaSquareMeters", a)
                                                .put("location", item.location)
                                                .put("cultivationMethod", item.cultivationMethod)
                                                .put("primaryCrop", item.primaryCrop)
                                                .toString()
                                            db.insertAndEnqueue(context, "greenhouse", id, payload) { db.greenhouseDao().insert(item) }
                                            notice = "گلخانه «${item.name}» ثبت شد."
                                            onResult(null)
                                        } catch (e: Exception) {
                                            val message = if (e is android.database.sqlite.SQLiteConstraintException || e.cause is android.database.sqlite.SQLiteConstraintException) {
                                                "گلخانه‌ای با نام «${n.trim()}» قبلاً ثبت شده است؛ نام دیگری انتخاب کنید."
                                            } else {
                                                "ثبت گلخانه ناموفق بود: ${e.localizedMessage ?: e.javaClass.simpleName}"
                                            }
                                            notice = message
                                            onResult(message)
                                        }
                                    }
                                },
                                onUpdate = { item ->
                                    scope.launch {
                                        try {
                                            val payload = JSONObject()
                                                .put("id", item.id)
                                                .put("name", item.name)
                                                .put("areaSquareMeters", item.areaSquareMeters)
                                                .put("location", item.location)
                                                .put("cultivationMethod", item.cultivationMethod)
                                                .put("primaryCrop", item.primaryCrop)
                                                .put("createdAtEpochMillis", item.createdAtEpochMillis)
                                                .put("isActive", item.isActive)
                                                .toString()
                                            db.updateAndEnqueue(context, "greenhouse", item.id, payload) { db.greenhouseDao().upsert(item) }
                                            notice = "گلخانه ویرایش شد."
                                        } catch (_: Exception) {
                                            notice = "ویرایش گلخانه ناموفق بود."
                                        }
                                    }
                                },
                                onDelete = { id ->
                                    scope.launch {
                                        db.deleteAndEnqueue(context, "greenhouse", id) { db.greenhouseDao().deleteById(id) }
                                        notice = "گلخانه حذف شد."
                                    }
                                },
                            )
                            }
                            GreenhouseSubTab.SENSORS -> SensorMonitoringPage(greenhouses, accessToken)
                            GreenhouseSubTab.DIAGNOSIS -> DiagnosisPanel(context, greenhouses)
                        }
                    }
                    Tab.CROP -> {
                        AgroSegmentedTabs(
                            tabs = CropSubTab.values().map { it.title },
                            selectedIndex = cropSubTab.ordinal,
                            onSelect = { cropSubTab = CropSubTab.values()[it] },
                        )
                        when (cropSubTab) {
                            CropSubTab.CYCLES -> CropPage(
                                greenhouses = greenhouses,
                                cycles = cycles,
                                autoOpenCreate = quickCreateTarget == "CROP",
                                onAutoOpenConsumed = { if (quickCreateTarget == "CROP") quickCreateTarget = null },
                                onSave = { g, c, a, p, n ->
                                    scope.launch {
                                        try {
                                            val id = UUID.randomUUID().toString()
                                            val item = CropCycleEntity(id, g, c, System.currentTimeMillis(), null, a, p, notes = n)
                                            val payload = JSONObject().put("id", id).put("greenhouseId", g).put("cropCode", c).put("plantedAreaSquareMeters", a).put("plantCount", p).put("status", item.status).put("notes", n).put("startDateEpochMillis", item.startDateEpochMillis).toString()
                                            db.insertAndEnqueue(context, "crop_cycle", id, payload) { db.cropCycleDao().insert(item) }
                                            notice = "دوره کشت ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت."
                                        } catch (_: Exception) {
                                            notice = "ثبت دوره کشت ناموفق بود."
                                        }
                                    }
                                },
                                onUpdate = { item ->
                                    scope.launch {
                                        try {
                                            val payload = JSONObject().put("id", item.id).put("greenhouseId", item.greenhouseId).put("cropCode", item.cropCode).put("plantedAreaSquareMeters", item.plantedAreaSquareMeters).put("plantCount", item.plantCount).put("status", item.status).put("notes", item.notes).put("startDateEpochMillis", item.startDateEpochMillis).put("expectedHarvestDateEpochMillis", item.expectedHarvestDateEpochMillis).toString()
                                            db.updateAndEnqueue(context, "crop_cycle", item.id, payload) { db.cropCycleDao().upsert(item) }
                                            notice = "دوره کشت ویرایش شد."
                                        } catch (_: Exception) {
                                            notice = "ویرایش دوره کشت ناموفق بود."
                                        }
                                    }
                                },
                                onDelete = { id ->
                                    scope.launch {
                                        db.deleteAndEnqueue(context, "crop_cycle", id) { db.cropCycleDao().deleteById(id) }
                                        notice = "دوره کشت حذف شد."
                                    }
                                },
                            )
                            CropSubTab.ACTIVITIES -> ActivityPage(
                                greenhouses = greenhouses,
                                items = activities,
                                autoOpenCreate = quickCreateTarget == "ACTIVITY",
                                onAutoOpenConsumed = { if (quickCreateTarget == "ACTIVITY") quickCreateTarget = null },
                                onSave = { g, c, type, title, qty, unit, cost, notes ->
                                    scope.launch {
                                        try {
                                            val id = UUID.randomUUID().toString()
                                            val item = FarmActivityEntity(id, g, null, c, type, title.trim(), qty, unit, cost, notes = notes)
                                            val payload = JSONObject().put("id", id).put("greenhouseId", g).put("cropCode", c).put("type", type).put("title", item.title).put("quantity", qty).put("unit", unit).put("cost", cost).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("notes", notes).toString()
                                            db.insertAndEnqueue(context, "farm_activity", id, payload) { db.farmActivityDao().insert(item) }
                                            notice = "عملیات ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت."
                                        } catch (_: Exception) {
                                            notice = "ثبت عملیات ناموفق بود."
                                        }
                                    }
                                },
                                onUpdate = { item ->
                                    scope.launch {
                                        try {
                                            val payload = JSONObject().put("id", item.id).put("greenhouseId", item.greenhouseId).put("cropCycleId", item.cropCycleId).put("cropCode", item.cropCode).put("type", item.type).put("title", item.title).put("quantity", item.quantity).put("unit", item.unit).put("cost", item.cost).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("notes", item.notes).toString()
                                            db.updateAndEnqueue(context, "farm_activity", item.id, payload) { db.farmActivityDao().upsert(item) }
                                            notice = "عملیات ویرایش شد."
                                        } catch (_: Exception) {
                                            notice = "ویرایش عملیات ناموفق بود."
                                        }
                                    }
                                },
                                onDelete = { id ->
                                    scope.launch {
                                        db.deleteAndEnqueue(context, "farm_activity", id) { db.farmActivityDao().deleteById(id) }
                                        notice = "عملیات حذف شد."
                                    }
                                },
                            )
                        }
                    }
                    Tab.FINANCE -> {
                        AgroSegmentedTabs(
                            tabs = FinanceSubTab.values().map { it.title },
                            selectedIndex = financeSubTab.ordinal,
                            onSelect = { financeSubTab = FinanceSubTab.values()[it] },
                        )
                        when (financeSubTab) {
                            FinanceSubTab.FINANCE -> {
                                FinancePage(
                                    greenhouses = greenhouses,
                                    items = finance,
                                    balance = balance,
                                    autoOpenCreate = quickCreateTarget == "FINANCE",
                                    onAutoOpenConsumed = { if (quickCreateTarget == "FINANCE") quickCreateTarget = null },
                                    onSave = { type, cat, amount, desc, greenhouseId ->
                                        scope.launch {
                                            try {
                                                val id = UUID.randomUUID().toString()
                                                val item = FinancialEntryEntity(id, greenhouseId, type, cat, amount, description = desc)
                                                val payload = JSONObject().put("id", id).put("greenhouseId", greenhouseId).put("type", type).put("category", cat).put("amount", amount).put("currency", item.currency).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("description", desc).toString()
                                                db.insertAndEnqueue(context, "financial_entry", id, payload) { db.financeDao().insert(item) }
                                                notice = "سند مالی ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت."
                                            } catch (_: Exception) {
                                                notice = "ثبت سند مالی ناموفق بود."
                                            }
                                        }
                                    },
                                    onUpdate = { item ->
                                        scope.launch {
                                            try {
                                                val payload = JSONObject().put("id", item.id).put("greenhouseId", item.greenhouseId).put("type", item.type).put("category", item.category).put("amount", item.amount).put("currency", item.currency).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("description", item.description).toString()
                                                db.updateAndEnqueue(context, "financial_entry", item.id, payload) { db.financeDao().upsert(item) }
                                                notice = "سند مالی ویرایش شد."
                                            } catch (_: Exception) {
                                                notice = "ویرایش سند مالی ناموفق بود."
                                            }
                                        }
                                    },
                                    onDelete = { id ->
                                        scope.launch {
                                            db.deleteAndEnqueue(context, "financial_entry", id) { db.financeDao().deleteById(id) }
                                            notice = "سند مالی حذف شد."
                                        }
                                    },
                                )
                                SharedPurchasePanel(
                                    greenhouses = greenhouses,
                                    finance = finance,
                                    onSaveSharedPurchase = { amount, desc ->
                                        scope.launch {
                                            try {
                                                val id = UUID.randomUUID().toString()
                                                val item = FinancialEntryEntity(id, null, com.molido.agroai.domain.GreenhouseSales.SHARED_POOL_TYPE, com.molido.agroai.domain.GreenhouseSales.SHARED_PURCHASE_CATEGORY_PREFIX, amount, description = desc)
                                                val payload = JSONObject().put("id", id).put("greenhouseId", JSONObject.NULL).put("type", item.type).put("category", item.category).put("amount", amount).put("currency", item.currency).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("description", desc).toString()
                                                db.insertAndEnqueue(context, "financial_entry", id, payload) { db.financeDao().insert(item) }
                                                notice = "خرید مشترک ثبت شد؛ حالا هزینه‌اش را خودکار تقسیم کنید."
                                            } catch (_: Exception) {
                                                notice = "ثبت خرید مشترک ناموفق بود."
                                            }
                                        }
                                    },
                                    onApplyAllocation = { purchase, allocations ->
                                        scope.launch {
                                            try {
                                                allocations.forEach { allocation ->
                                                    val entryId = com.molido.agroai.domain.GreenhouseSales.allocationEntryId(purchase.id, allocation.greenhouseId)
                                                    val desc = com.molido.agroai.domain.GreenhouseSales.allocationDescription(purchase.id, allocation)
                                                    val item = FinancialEntryEntity(entryId, allocation.greenhouseId, "EXPENSE", com.molido.agroai.domain.GreenhouseSales.ALLOCATION_CATEGORY, allocation.amountRials, description = desc)
                                                    val payload = JSONObject().put("id", entryId).put("greenhouseId", allocation.greenhouseId).put("type", "EXPENSE").put("category", item.category).put("amount", allocation.amountRials).put("currency", item.currency).put("occurredAtEpochMillis", item.occurredAtEpochMillis).put("description", desc).put("allocationOf", purchase.id).put("allocationBasis", allocation.basis.name).toString()
                                                    // Deterministic id: applying again never duplicates.
                                                    runCatching { db.insertAndEnqueue(context, "financial_entry", entryId, payload) { db.financeDao().insert(item) } }
                                                }
                                                notice = "هزینه خرید مشترک خودکار بین گلخانه‌ها تقسیم شد."
                                            } catch (_: Exception) {
                                                notice = "تقسیم هزینه ناموفق بود."
                                            }
                                        }
                                    },
                                    onReverseAllocation = { purchase ->
                                        scope.launch {
                                            finance.filter { it.category == com.molido.agroai.domain.GreenhouseSales.ALLOCATION_CATEGORY && it.description.contains(purchase.id) }
                                                .forEach { entry ->
                                                    db.deleteAndEnqueue(context, "financial_entry", entry.id) { db.financeDao().deleteById(entry.id) }
                                                }
                                            notice = "تقسیم هزینه برگردانده شد؛ می‌توانید دوباره تقسیم کنید."
                                        }
                                    },
                                )
                                CollapsibleLedgerSection(context, accountRole)
                            }
                            FinanceSubTab.CUSTOMERS -> {
                                CrmErpPage(
                                    accountId = currentUser?.takeUnless { it.startsWith(LOCAL_PROFILE_PREFIX) },
                                    legacyRecords = businessRecords,
                                    onLegacySave = { type, title, description, amount ->
                                        scope.launch {
                                            try {
                                                val id = UUID.randomUUID().toString()
                                                val now = System.currentTimeMillis()
                                                val payload = JSONObject().put("id", id).put("recordType", type).put("title", title)
                                                    .put("description", description).put("amount", amount).put("status", "LOCAL_DRAFT")
                                                    .put("createdAtEpochMillis", now).toString()
                                                val item = BusinessRecordEntity(id, type, title, "LOCAL_DRAFT", payload, now)
                                                db.insertAndEnqueue(context, type, id, payload) { db.businessRecordDao().insert(item) }
                                                notice = "رکورد ذخیره شد و در صف همگام‌سازی قرار گرفت."
                                            } catch (_: Exception) {
                                                notice = "ذخیره رکورد ناموفق بود؛ اطلاعات را بررسی کنید."
                                            }
                                        }
                                    },
                                    onNotice = { notice = it },
                                )
                                CollapsibleCloudSalesSection(context, greenhouses, cycles)
                            }
                            FinanceSubTab.STOCK -> StockPage(
                                items = stock,
                                onSave = { n, cat, q, u, min ->
                                    scope.launch {
                                        try {
                                            val id = UUID.randomUUID().toString()
                                            val item = InventoryItemEntity(id, n.trim(), cat, q, u, min)
                                            val payload = JSONObject().put("id", id).put("name", item.name).put("category", cat).put("quantity", q).put("unit", u).put("minimumQuantity", min).put("updatedAtEpochMillis", item.updatedAtEpochMillis).toString()
                                            db.insertAndEnqueue(context, "inventory_item", id, payload) { db.inventoryDao().insert(item) }
                                            notice = "قلم انبار ثبت شد؛ تغییر در صف همگام‌سازی محلی قرار گرفت."
                                        } catch (_: Exception) {
                                            notice = "نام قلم انبار باید یکتا باشد."
                                        }
                                    }
                                },
                                onUpdate = { item ->
                                    scope.launch {
                                        try {
                                            val payload = JSONObject().put("id", item.id).put("name", item.name).put("category", item.category).put("quantity", item.quantity).put("unit", item.unit).put("minimumQuantity", item.minimumQuantity).put("updatedAtEpochMillis", item.updatedAtEpochMillis).toString()
                                            db.updateAndEnqueue(context, "inventory_item", item.id, payload) { db.inventoryDao().upsert(item) }
                                            notice = "قلم انبار ویرایش شد."
                                        } catch (_: Exception) {
                                            notice = "ویرایش قلم انبار ناموفق بود."
                                        }
                                    }
                                },
                                onDelete = { id ->
                                    scope.launch {
                                        db.deleteAndEnqueue(context, "inventory_item", id) { db.inventoryDao().deleteById(id) }
                                        notice = "قلم انبار حذف شد."
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeDashboard(
    greenhouses: List<GreenhouseEntity>,
    cycles: List<CropCycleEntity>,
    activities: List<FarmActivityEntity>,
    stock: List<InventoryItemEntity>,
    finance: List<FinancialEntryEntity>,
    balance: Long,
    onNavigateGreenhouses: () -> Unit,
    onNavigateCrops: () -> Unit,
    onNavigateFinance: () -> Unit,
    onNavigateStock: () -> Unit,
    onQuickActivity: () -> Unit,
    onQuickCrop: () -> Unit,
    onQuickFinance: () -> Unit,
    onQuickDiagnosis: () -> Unit,
) {
    val activeGreenhouses = greenhouses.count { it.isActive }
    val activeCycles = cycles.count { it.status == "ACTIVE" }
    val lowStockCount = stock.count { it.minimumQuantity > 0.0 && it.quantity <= it.minimumQuantity }

    AgroSectionHeader("وضعیت کلی مزرعه")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        KpiCard(
            title = "گلخانه‌های فعال",
            value = activeGreenhouses.toString(),
            subtitle = if (greenhouses.isEmpty()) "ثبت نشده" else "${greenhouses.sumOf { it.areaSquareMeters }.asMoney()} م²",
            icon = Icons.Rounded.Eco,
            tint = AgroPrimary,
            tintContainer = AgroPrimaryContainer,
            onClick = onNavigateGreenhouses,
            modifier = Modifier.weight(1f),
        )
        KpiCard(
            title = "دوره‌های کشت فعال",
            value = activeCycles.toString(),
            subtitle = "از ${cycles.size} دوره کل",
            icon = Icons.Rounded.Grass,
            tint = AgroPrimary,
            tintContainer = AgroPrimaryContainer,
            onClick = onNavigateCrops,
            modifier = Modifier.weight(1f),
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val negative = balance < 0L
        KpiCard(
            title = "تراز مالی (ریال)",
            value = formatRials(balance),
            subtitle = "${finance.size} سند ثبت‌شده",
            icon = Icons.Rounded.AccountBalanceWallet,
            tint = if (negative) AgroError else AgroPrimary,
            tintContainer = if (negative) AgroErrorContainer else AgroPrimaryContainer,
            onClick = onNavigateFinance,
            modifier = Modifier.weight(1f),
        )
        KpiCard(
            title = "هشدار کمبود انبار",
            value = lowStockCount.toString(),
            subtitle = if (lowStockCount == 0) "وضعیت عادی" else "نیازمند تأمین",
            icon = Icons.Rounded.WarningAmber,
            tint = if (lowStockCount > 0) AgroWarning else AgroPrimary,
            tintContainer = if (lowStockCount > 0) AgroWarningContainer else AgroPrimaryContainer,
            onClick = onNavigateStock,
            modifier = Modifier.weight(1f),
        )
    }

    AgroSectionHeader("ثبت سریع")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuickActionCard(
            title = "ثبت آبیاری / عملیات",
            subtitle = "آبیاری، کوددهی، برداشت",
            icon = Icons.Rounded.WaterDrop,
            onClick = onQuickActivity,
            modifier = Modifier.weight(1f),
        )
        QuickActionCard(
            title = "ثبت دوره کشت",
            subtitle = "شروع کشت جدید",
            icon = Icons.Rounded.Agriculture,
            onClick = onQuickCrop,
            modifier = Modifier.weight(1f),
        )
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        QuickActionCard(
            title = "ثبت هزینه / درآمد",
            subtitle = "سند حسابداری فوری",
            icon = Icons.Rounded.Payments,
            onClick = onQuickFinance,
            modifier = Modifier.weight(1f),
        )
        QuickActionCard(
            title = "تشخیص و پایش",
            subtitle = "بررسی علائم بیماری",
            icon = Icons.Rounded.Sensors,
            onClick = onQuickDiagnosis,
            modifier = Modifier.weight(1f),
        )
    }

    if (activities.isNotEmpty()) {
        AgroSectionHeader("آخرین عملیات ثبت‌شده", count = activities.size)
        AgroCard {
            activities.take(3).forEachIndexed { idx, act ->
                if (idx > 0) HorizontalDivider(color = AgroOutline)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = act.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = AgroOnSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    AgroBadge(text = activityTypeLabel(act.type))
                }
            }
        }
    }
}

@Composable
private fun KpiCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    tintContainer: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = AgroSurface),
        border = BorderStroke(1.dp, AgroOutline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(tintContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = AgroOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = AgroMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun QuickActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = AgroSurface),
        border = BorderStroke(1.dp, AgroOutline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(AgroPrimaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = AgroOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = AgroMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ToolsAccordionCard(context: android.content.Context, db: AgroDatabase) {
    var expanded by remember { mutableStateOf(false) }
    AgroCard {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).background(AgroSurfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Backup, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(20.dp))
                }
                Column {
                    Text("پشتیبان‌گیری و بروزرسانی", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
                    Text("پشتیبان محلی، گیت‌هاب و بررسی نسخه جدید", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
                }
            }
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = AgroMuted)
        }
        AnimatedVisibility(visible = expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 8.dp)) {
                HorizontalDivider(color = AgroOutline)
                UpdateCheckerCard()
                HorizontalDivider(color = AgroOutline)
                BackupPanel(context, db)
                HorizontalDivider(color = AgroOutline)
                GitHubBackupPanel(db)
            }
        }
    }
}

@Composable
private fun CollapsibleCloudSalesSection(
    context: android.content.Context,
    greenhouses: List<GreenhouseEntity>,
    cycles: List<CropCycleEntity>,
) {
    var expanded by remember { mutableStateOf(false) }
    AgroCard {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("مدیریت پیشرفته فروش و سفارش‌های ابری", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
                Text("سفارش‌های همگام‌شده با سرور و گردش فروش", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            }
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = AgroMuted)
        }
        AnimatedVisibility(visible = expanded) {
            Box(modifier = Modifier.padding(top = 8.dp)) {
                CrmPanel(context, greenhouses, cycles)
            }
        }
    }
}

@Composable
private fun CollapsibleLedgerSection(context: android.content.Context, accountRole: AccountRole?) {
    var expanded by remember { mutableStateOf(false) }
    AgroCard {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("دفتر کل و تأیید اسناد سروری", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
                Text("مشاهده تراز و تأیید اسناد همگام‌شده", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            }
            Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = AgroMuted)
        }
        AnimatedVisibility(visible = expanded) {
            Box(modifier = Modifier.padding(top = 8.dp)) {
                LedgerPanel(context, accountRole)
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

private fun activityTypeLabel(type: String): String = when (type) {
    "IRRIGATION" -> "آبیاری"
    "FERTILIZER" -> "کوددهی"
    "PEST_CONTROL" -> "کنترل آفات"
    "HARVEST" -> "برداشت"
    "OBSERVATION" -> "بازدید و پایش"
    else -> "سایر"
}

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
        mutableStateOf("پشتیبان با گذرواژه خودتان رمزگذاری و در یک ریپوی خصوصی گیت‌هاب ذخیره می‌شود.")
    }

    fun problem(): String? = when {
        !GitHubBackup.isValidRepository(repository) -> "نام ریپو را به شکل owner/repo وارد کنید."
        !GitHubBackup.isValidToken(token) -> "توکن گیت‌هاب (حداقل ۲۰ نویسه، بدون فاصله) را وارد کنید."
        passphrase.length < PortableBackupCipher.MIN_PASSPHRASE ->
            "گذرواژه پشتیبان باید حداقل ${PortableBackupCipher.MIN_PASSPHRASE} نویسه باشد."
        passphrase != repeated -> "تکرار گذرواژه یکسان نیست."
        else -> null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پشتیبان‌گیری روی گیت‌هاب", fontWeight = FontWeight.Bold, color = AgroOnSurface)
        Text(status, color = AgroMuted, style = MaterialTheme.typography.bodySmall)
        AgroField("ریپوی خصوصی (owner/repo)", repository) { repository = it }
        OutlinedTextField(
            token,
            { token = it },
            label = { Text("توکن گیت‌هاب (Contents: Read & Write)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            passphrase,
            { passphrase = it },
            label = { Text("گذرواژه پشتیبان (حداقل ${PortableBackupCipher.MIN_PASSPHRASE} نویسه)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            repeated,
            { repeated = it },
            label = { Text("تکرار گذرواژه پشتیبان") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                onClick = {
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
                },
            ) { Text(if (busy) "در حال ارسال…" else "ارسال پشتیبان", maxLines = 1) }
            OutlinedButton(
                enabled = !busy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                onClick = {
                    val issue = problem()
                    if (issue != null) {
                        status = issue
                    } else {
                        confirmRestore = true
                        status = "بازیابی، داده‌های محلی این دستگاه را با آخرین پشتیبان گیت‌هاب جایگزین می‌کند."
                    }
                },
            ) { Text("بازیابی", maxLines = 1) }
        }
        if (confirmRestore) {
            Text(
                "همه ردیف‌های محلی با آخرین پشتیبان جایگزین می‌شوند؛ اگر داده تازه‌ای دارید، اول پشتیبان بگیرید.",
                color = AgroWarning,
                style = MaterialTheme.typography.bodySmall,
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
                                if (!latest.ok || content.isNullOrBlank()) {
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
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پشتیبان‌گیری و بازیابی فایل", fontWeight = FontWeight.Bold, color = AgroOnSurface)
        Text(status, color = AgroMuted, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                onClick = { createBackup.launch("molido-agro-backup.json") },
            ) { Text("ساخت فایل پشتیبان", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            OutlinedButton(
                enabled = !busy,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                onClick = { openBackup.launch(arrayOf("application/json", "text/plain", "*/*")) },
            ) { Text("بازیابی از فایل", maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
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
    AgroSectionHeader("تغییرات دریافتی و تعارض‌ها", count = changes.size)
    changes.forEach { change ->
        AgroCard(borderColor = AgroWarning) {
            Text("${labels[change.id] ?: entityTypeLabel(change.entityType)} • نسخه سرور ${change.serverVersion}", fontWeight = FontWeight.SemiBold)
            Text(if (change.state == "CONFLICT") "تعارض با تغییر محلی" else "نسخه دریافتی آماده بررسی", color = AgroMuted, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scope.launch { runCatching { SyncConflictResolver(context, db).acceptServerVersion(change) } } }) { Text("پذیرش نسخه سرور") }
                if (change.state == "CONFLICT") {
                    OutlinedButton(onClick = { scope.launch { runCatching { SyncConflictResolver(context, db).keepLocalVersion(change) } } }) { Text("حفظ نسخه دستگاه") }
                }
            }
        }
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
    var showChangePassword by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("در حال بررسی وضعیت حساب…") }
    var role by remember { mutableStateOf<AccountRole?>(null) }

    LaunchedEffect(session) {
        status = withContext(Dispatchers.IO) {
            when {
                session.isLocalProfile() -> "حالت محلی فعال است (بدون سرور)؛ داده‌ها فقط روی همین دستگاه ذخیره می‌شوند."
                session.userId() != null -> "حساب متصل: ${session.userId()}"
                else -> "سرور رایگان ابری آماده است؛ می‌توانید وارد شوید، حساب بسازید یا بدون حساب ادامه دهید."
            }
        }
        val cached = withContext(Dispatchers.IO) { AccountRole.parse(session.role()) }
        if (cached != null) role = cached
        if (withContext(Dispatchers.IO) { !session.isLocalProfile() && session.accessToken() != null }) {
            val remote = withContext(Dispatchers.IO) { runCatching { AuthRepository(context).refreshProfile() }.getOrNull() }
            if (remote != null) role = remote
        }
        onRoleChanged(role)
    }

    var busy by remember { mutableStateOf(false) }
    var switchPreview by remember { mutableStateOf<AccountSwitch.Preview?>(null) }
    var switching by remember { mutableStateOf(false) }

    AgroCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.CloudDone, contentDescription = null, tint = AgroPrimary, modifier = Modifier.size(20.dp))
                Text("حساب کاربری و سرور رایگان", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
            }
            AgroBadge(text = "سرور رایگان فعال")
        }
        Text(status, color = AgroMuted, style = MaterialTheme.typography.bodySmall)

        if (boundAccount != null && boundAccount != session.userId()) {
            val label = if (boundAccount.startsWith(LOCAL_PROFILE_PREFIX)) "پروفایل محلی" else boundAccount
            Text(
                "این دستگاه به «$label» متصل است و برای جلوگیری از افشای داده‌ها، ورود حساب دیگر مسدود می‌شود.",
                color = AgroMuted,
                style = MaterialTheme.typography.bodySmall,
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
                val pending = if (!preview.hasUnsyncedWork) "" else " این پاک‌سازی شامل ${preview.outstandingSyncOperations} عملیات همگام‌نشده و ${preview.pendingBusinessRecords} رکورد فروش و کسب‌وکار در انتظار ارسال هم می‌شود."
                Text(
                    "همه داده‌های محلی این دستگاه پاک می‌شود و این کار بازگشت‌پذیر نیست.$pending پیش از ادامه، در صورت نیاز از بخش پشتیبان‌گیری نسخه تهیه کنید.",
                    color = AgroWarning,
                    style = MaterialTheme.typography.bodySmall,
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

        AgroField("نام کاربری", user) { user = it }
        OutlinedTextField(
            password,
            { password = it },
            label = { Text("گذرواژه (حداقل ۱۲ نویسه)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                onClick = {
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
                },
            ) { Text("ورود", maxLines = 1, softWrap = false) }
            OutlinedButton(
                enabled = !busy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(12.dp),
                onClick = {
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
                },
            ) { Text("ساخت حساب", maxLines = 1, softWrap = false) }
        }
        TextButton(
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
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
                                    val id = LOCAL_PROFILE_PREFIX + UUID.randomUUID()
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
            },
        ) { Text("شروع بدون سرور (پروفایل محلی)", maxLines = 1) }

        role?.let {
            Text(
                "نقش حساب: ${it.label} — " + if (it.canApproveFinances) "اجازه تأیید اسناد مالی را دارد." else "اجازه تأیید مالی ندارد.",
                color = if (it.canApproveFinances) AgroPrimary else AgroWarning,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        if (session.userId() != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { showChangePassword = !showChangePassword }) {
                    Text(if (showChangePassword) "بستن تغییر گذرواژه" else "تغییر گذرواژه")
                }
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
                }) { Text("خروج از حساب", color = AgroError) }
            }
            AnimatedVisibility(visible = showChangePassword) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(currentPassword, { currentPassword = it }, label = { Text("گذرواژه فعلی") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(nextPassword, { nextPassword = it }, label = { Text("گذرواژه جدید (حداقل ۱۲ نویسه)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password, autoCorrectEnabled = false), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = !busy, onClick = {
                        when {
                            nextPassword.length !in 12..256 -> passwordStatus = "گذرواژه جدید باید بین ۱۲ و ۲۵۶ نویسه باشد."
                            nextPassword == currentPassword -> passwordStatus = "گذرواژه جدید با گذرواژه فعلی یکسان است."
                            else -> {
                                busy = true
                                scope.launch {
                                    passwordStatus = withContext(Dispatchers.IO) {
                                        runCatching { AuthRepository(context).changePassword(currentPassword, nextPassword) }
                                            .fold({ "گذرواژه تغییر کرد؛ از این پس با گذرواژه جدید وارد شوید." }, { it.message ?: "تغییر گذرواژه ناموفق بود." })
                                    }
                                    currentPassword = ""; nextPassword = ""; busy = false
                                }
                            }
                        }
                    }) { Text("ذخیره گذرواژه جدید") }
                    if (passwordStatus.isNotBlank()) Text(passwordStatus, color = AgroMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

private const val LOCAL_PROFILE_PREFIX = "local-"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OptionChipGroup(
    label: String,
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = AgroOnSurface)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            options.forEach { opt ->
                val isSelected = opt == selected
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isSelected) AgroPrimaryContainer else AgroSurfaceVariant,
                    border = BorderStroke(1.dp, if (isSelected) AgroPrimary else AgroOutline),
                    modifier = Modifier.clickable { onSelect(opt) },
                ) {
                    Text(
                        text = opt,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isSelected) AgroPrimary else AgroOnSurface,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GreenhousePage(
    items: List<GreenhouseEntity>,
    /** onResult receives null on success, or a Persian error message on failure. */
    onSave: (String, Double, String, String, String, (String?) -> Unit) -> Unit,
    onUpdate: (GreenhouseEntity) -> Unit,
    onDelete: (String) -> Unit,
) {
    var showForm by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var area by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var cultivationType by remember { mutableStateOf(GreenhouseCatalog.DEFAULT_CULTIVATION_TYPE) }
    var primaryCrop by remember { mutableStateOf(GreenhouseCatalog.PRIMARY_FOOD_CROPS.first()) }
    var formError by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    AgroCollapsibleForm(
        addButtonLabel = "ثبت گلخانه جدید",
        formTitle = "افزودن گلخانه",
        expanded = showForm,
        onExpandedChange = { showForm = it },
    ) {
        AgroField("نام گلخانه", name) { name = it; formError = "" }
        AgroField("مساحت (مترمربع)", area) { area = it; formError = "" }
        AgroField("موقعیت یا توضیحات", location, { location = it }, singleLine = false)
        OptionChipGroup(
            label = "نوع کشت گلخانه",
            options = GreenhouseCatalog.CULTIVATION_TYPES,
            selected = cultivationType,
            onSelect = { cultivationType = it },
        )
        OptionChipGroup(
            label = "محصول اصلی (خوراکی)",
            options = GreenhouseCatalog.PRIMARY_FOOD_CROPS,
            selected = primaryCrop,
            onSelect = { primaryCrop = it },
        )
        if (formError.isNotBlank()) {
            Text(
                text = formError,
                color = AgroError,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            )
        }
        Button(
            onClick = {
                val check = GreenhouseFormValidation.validate(name, area, items.map { it.name })
                val parsedArea = check.areaSquareMeters
                if (!check.isValid || parsedArea == null) {
                    formError = check.errors.joinToString("\n")
                } else {
                    saving = true
                    formError = ""
                    onSave(name, parsedArea, location, cultivationType, primaryCrop) { error ->
                        saving = false
                        if (error == null) {
                            name = ""; area = ""; location = ""
                            cultivationType = GreenhouseCatalog.DEFAULT_CULTIVATION_TYPE
                            primaryCrop = GreenhouseCatalog.PRIMARY_FOOD_CROPS.first()
                            showForm = false
                        } else {
                            formError = error
                        }
                    }
                }
            },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text(if (saving) "در حال ذخیره..." else "ذخیره گلخانه") }
    }

    AgroSectionHeader("گلخانه‌های ثبت‌شده", count = items.size)
    if (items.isEmpty()) {
        AgroEmptyState(
            icon = Icons.Rounded.Eco,
            title = "هنوز گلخانه‌ای ثبت نشده است",
            subtitle = "برای شروع، از دکمه «ثبت گلخانه جدید» اولین واحد گلخانه را اضافه کنید.",
        )
    }
    items.filter { item ->
        when (salesFilter) {
            "ALL" -> true
            null -> item.greenhouseId == null
            else -> item.greenhouseId == salesFilter
        }
    }.forEach { item ->
        var editing by remember(item.id) { mutableStateOf(false) }
        var editName by remember(item.id) { mutableStateOf(item.name) }
        var editArea by remember(item.id) { mutableStateOf(item.areaSquareMeters.toString()) }
        var editLocation by remember(item.id) { mutableStateOf(item.location) }
        var editCultivation by remember(item.id) { mutableStateOf(GreenhouseCatalog.normalizeCultivationMethod(item.cultivationMethod)) }
        var editPrimaryCrop by remember(item.id) { mutableStateOf(item.primaryCrop.ifBlank { GreenhouseCatalog.PRIMARY_FOOD_CROPS.first() }) }
        AgroCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
                AgroBadge(text = "${item.areaSquareMeters.asMoney()} مترمربع")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AgroBadge(
                    text = GreenhouseCatalog.badgeText(item.cultivationMethod, item.primaryCrop),
                    containerColor = AgroSurfaceVariant,
                    contentColor = AgroPrimary,
                )
            }
            if (item.location.isNotBlank()) {
                Text(item.location, style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            }
            AnimatedVisibility(visible = editing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgroField("نام گلخانه", editName) { editName = it }
                    AgroField("مساحت (مترمربع)", editArea) { editArea = it }
                    AgroField("موقعیت", editLocation) { editLocation = it }
                    OptionChipGroup(
                        label = "نوع کشت گلخانه",
                        options = GreenhouseCatalog.CULTIVATION_TYPES,
                        selected = editCultivation,
                        onSelect = { editCultivation = it },
                    )
                    OptionChipGroup(
                        label = "محصول اصلی (خوراکی)",
                        options = GreenhouseCatalog.PRIMARY_FOOD_CROPS,
                        selected = editPrimaryCrop,
                        onSelect = { editPrimaryCrop = it },
                    )
                    Button(
                        enabled = GreenhouseFormValidation.validate(editName, editArea, items.map { it.name }, ignoreName = item.name).isValid,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            onUpdate(
                                item.copy(
                                    name = editName.trim(),
                                    areaSquareMeters = parseLocalizedDouble(editArea)!!,
                                    location = editLocation.trim(),
                                    cultivationMethod = GreenhouseCatalog.normalizeCultivationMethod(editCultivation),
                                    primaryCrop = editPrimaryCrop.trim(),
                                )
                            )
                            editing = false
                        },
                    ) { Text("ذخیره ویرایش") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن" else "ویرایش") }
                AgroConfirmDeleteButton(onConfirm = { onDelete(item.id) })
            }
        }
    }
}

@Composable
private fun CropPage(
    greenhouses: List<GreenhouseEntity>,
    cycles: List<CropCycleEntity>,
    autoOpenCreate: Boolean,
    onAutoOpenConsumed: () -> Unit,
    onSave: (String, String, Double, Int?, String) -> Unit,
    onUpdate: (CropCycleEntity) -> Unit,
    onDelete: (String) -> Unit,
) {
    var showForm by remember { mutableStateOf(false) }
    LaunchedEffect(autoOpenCreate) {
        if (autoOpenCreate) {
            showForm = true
            onAutoOpenConsumed()
        }
    }
    var greenhouse by remember(greenhouses) { mutableStateOf(greenhouses.firstOrNull()?.id.orEmpty()) }
    var crop by remember { mutableStateOf(CropCatalog.initialCrops.first().code) }
    var area by remember { mutableStateOf("") }
    var plants by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AgroCollapsibleForm(
        addButtonLabel = "ثبت دوره کشت جدید",
        formTitle = "شروع دوره کشت",
        expanded = showForm,
        onExpandedChange = { showForm = it },
    ) {
        AgroDropdownSelector(
            label = "گلخانه",
            selectedText = greenhouses.firstOrNull { it.id == greenhouse }?.name ?: "انتخاب گلخانه",
            items = greenhouses.map { it.id to it.name },
            onSelect = { greenhouse = it },
        )
        AgroDropdownSelector(
            label = "محصول",
            selectedText = CropCatalog.find(crop)?.persianName ?: "انتخاب محصول",
            items = CropCatalog.initialCrops.map { it.code to it.persianName },
            onSelect = { crop = it },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgroField("مساحت (م²)", area, { area = it }, Modifier.weight(1f))
            AgroField("تعداد بوته", plants, { plants = it }, Modifier.weight(1f))
        }
        AgroField("یادداشت", notes) { notes = it }
        Button(
            onClick = {
                onSave(greenhouse, crop, parseLocalizedDouble(area)!!, parseLocalizedInt(plants), notes)
                area = ""; plants = ""; notes = ""; showForm = false
            },
            enabled = greenhouse.isNotBlank() && (parseLocalizedDouble(area)?.let { value -> value.isFinite() && value > 0.0 && value <= (greenhouses.firstOrNull { it.id == greenhouse }?.areaSquareMeters ?: 0.0) } == true) && (plants.isBlank() || (parseLocalizedInt(plants) ?: -1) >= 0),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text("ثبت دوره کشت") }
    }

    AgroSectionHeader("دوره‌های کشت", count = cycles.size)
    if (cycles.isEmpty()) {
        AgroEmptyState(
            icon = Icons.Rounded.Grass,
            title = "دوره کشتی ثبت نشده است",
            subtitle = "ابتدا یک گلخانه بسازید و سپس دوره کشت محصول خوراکی را ثبت کنید.",
        )
    }
    cycles.forEach { item ->
        var editing by remember(item.id) { mutableStateOf(false) }
        var editArea by remember(item.id) { mutableStateOf(item.plantedAreaSquareMeters.toString()) }
        var editPlants by remember(item.id) { mutableStateOf(item.plantCount?.toString().orEmpty()) }
        var editNotes by remember(item.id) { mutableStateOf(item.notes) }
        val gh = greenhouses.firstOrNull { it.id == item.greenhouseId }?.name ?: "گلخانه نامشخص"
        AgroCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${CropCatalog.find(item.cropCode)?.persianName ?: item.cropCode} • $gh", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
                AgroBadge(text = if (item.status == "ACTIVE") "فعال" else item.status)
            }
            Text("مساحت زیر کشت: ${item.plantedAreaSquareMeters.asMoney()} مترمربع" + (item.plantCount?.let { " • $it بوته" } ?: ""), style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            if (item.notes.isNotBlank()) Text(item.notes, style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            AnimatedVisibility(visible = editing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgroField("مساحت زیر کشت", editArea) { editArea = it }
                    AgroField("تعداد بوته", editPlants) { editPlants = it }
                    AgroField("یادداشت", editNotes) { editNotes = it }
                    Button(
                        enabled = parseLocalizedDouble(editArea)?.let { it.isFinite() && it > 0 && it <= (greenhouses.firstOrNull { g -> g.id == item.greenhouseId }?.areaSquareMeters ?: 0.0) } == true && (editPlants.isBlank() || (parseLocalizedInt(editPlants) ?: -1) >= 0),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            onUpdate(item.copy(plantedAreaSquareMeters = parseLocalizedDouble(editArea)!!, plantCount = parseLocalizedInt(editPlants), notes = editNotes))
                            editing = false
                        },
                    ) { Text("ذخیره ویرایش") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن" else "ویرایش") }
                AgroConfirmDeleteButton(onConfirm = { onDelete(item.id) })
            }
        }
    }
}

@Composable
private fun ActivityPage(
    greenhouses: List<GreenhouseEntity>,
    items: List<FarmActivityEntity>,
    autoOpenCreate: Boolean,
    onAutoOpenConsumed: () -> Unit,
    onSave: (String?, String?, String, String, Double?, String?, Long?, String) -> Unit,
    onUpdate: (FarmActivityEntity) -> Unit,
    onDelete: (String) -> Unit,
) {
    var showForm by remember { mutableStateOf(false) }
    LaunchedEffect(autoOpenCreate) {
        if (autoOpenCreate) {
            showForm = true
            onAutoOpenConsumed()
        }
    }
    val types = listOf("IRRIGATION" to "آبیاری", "FERTILIZER" to "کوددهی", "PEST_CONTROL" to "کنترل آفات", "HARVEST" to "برداشت", "OBSERVATION" to "بازدید و پایش", "OTHER" to "سایر")
    var type by remember { mutableStateOf(types.first().first) }
    var greenhouse by remember(greenhouses) { mutableStateOf(greenhouses.firstOrNull()?.id.orEmpty()) }
    var title by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("لیتر") }
    var cost by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AgroCollapsibleForm(
        addButtonLabel = "ثبت عملیات جدید",
        formTitle = "ثبت عملیات روزانه",
        expanded = showForm,
        onExpandedChange = { showForm = it },
    ) {
        AgroDropdownSelector(
            label = "نوع عملیات",
            selectedText = types.first { it.first == type }.second,
            items = types,
            onSelect = { type = it },
        )
        AgroDropdownSelector(
            label = "گلخانه",
            selectedText = greenhouses.firstOrNull { it.id == greenhouse }?.name ?: "بدون انتخاب",
            items = listOf("" to "بدون انتخاب") + greenhouses.map { it.id to it.name },
            onSelect = { greenhouse = it },
        )
        AgroField("شرح عملیات", title) { title = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgroField("مقدار", qty, { qty = it }, Modifier.weight(1f))
            AgroField("واحد", unit, { unit = it }, Modifier.weight(1f))
        }
        AgroField("هزینه (ریال، اختیاری)", cost) { cost = it }
        AgroField("یادداشت", notes) { notes = it }
        Button(
            onClick = {
                onSave(greenhouse.ifBlank { null }, null, type, title, parseLocalizedDouble(qty), unit, parseLocalizedRials(cost), notes)
                title = ""; qty = ""; cost = ""; notes = ""; showForm = false
            },
            enabled = title.isNotBlank() && (qty.isBlank() || (parseLocalizedDouble(qty)?.let { it.isFinite() && it >= 0.0 } == true)) && (cost.isBlank() || (parseLocalizedRials(cost)?.let { it >= 0L } == true)),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text("ثبت عملیات") }
    }

    AgroSectionHeader("سوابق عملیات", count = items.size)
    if (items.isEmpty()) {
        AgroEmptyState(
            icon = Icons.Rounded.WaterDrop,
            title = "عملیاتی ثبت نشده است",
            subtitle = "آبیاری، کوددهی، سم‌پاشی یا برداشت روزانه را از دکمه بالا ثبت کنید.",
        )
    }
    items.filter { item ->
        when (salesFilter) {
            "ALL" -> true
            null -> item.greenhouseId == null
            else -> item.greenhouseId == salesFilter
        }
    }.forEach { item ->
        var editing by remember(item.id) { mutableStateOf(false) }
        var editTitle by remember(item.id) { mutableStateOf(item.title) }
        var editQuantity by remember(item.id) { mutableStateOf(item.quantity?.toString().orEmpty()) }
        var editCost by remember(item.id) { mutableStateOf(item.cost?.toString().orEmpty()) }
        var editNotes by remember(item.id) { mutableStateOf(item.notes) }
        val label = activityTypeLabel(item.type)
        AgroCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface, modifier = Modifier.weight(1f))
                AgroBadge(text = label)
            }
            Text(
                (item.quantity?.let { "${it.asMoney()} ${item.unit ?: ""}" } ?: "بدون مقدار") + (item.cost?.let { " • هزینه ${formatRials(it)} ریال" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = AgroMuted,
            )
            if (item.notes.isNotBlank()) Text(item.notes, style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            AnimatedVisibility(visible = editing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgroField("شرح عملیات", editTitle) { editTitle = it }
                    AgroField("مقدار", editQuantity) { editQuantity = it }
                    AgroField("هزینه (ریال)", editCost) { editCost = it }
                    AgroField("یادداشت", editNotes) { editNotes = it }
                    Button(
                        enabled = editTitle.isNotBlank() && (editQuantity.isBlank() || (parseLocalizedDouble(editQuantity)?.let { it.isFinite() && it >= 0 } == true)) && (editCost.isBlank() || (parseLocalizedRials(editCost)?.let { it >= 0L } == true)),
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            onUpdate(item.copy(title = editTitle.trim(), quantity = parseLocalizedDouble(editQuantity), cost = parseLocalizedRials(editCost), notes = editNotes))
                            editing = false
                        },
                    ) { Text("ذخیره ویرایش") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن" else "ویرایش") }
                AgroConfirmDeleteButton(onConfirm = { onDelete(item.id) })
            }
        }
    }
}

@Composable
private fun StockPage(
    items: List<InventoryItemEntity>,
    onSave: (String, String, Double, String, Double) -> Unit,
    onUpdate: (InventoryItemEntity) -> Unit,
    onDelete: (String) -> Unit,
) {
    var showForm by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("کود") }
    var qty by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("کیلوگرم") }
    var min by remember { mutableStateOf("0") }

    val lowCount = items.count { it.minimumQuantity > 0.0 && it.quantity <= it.minimumQuantity }
    if (lowCount > 0) {
        AgroCard(containerColor = AgroWarningContainer, borderColor = AgroWarning.copy(alpha = 0.4f)) {
            Text("هشدار: $lowCount قلم در انبار به حداقل موجودی رسیده است.", color = AgroWarning, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
        }
    }

    AgroCollapsibleForm(
        addButtonLabel = "ثبت کالای جدید در انبار",
        formTitle = "افزودن قلم انبار",
        expanded = showForm,
        onExpandedChange = { showForm = it },
    ) {
        AgroField("نام کالا (کود، بذر، سم...)", name) { name = it }
        AgroField("دسته‌بندی", category) { category = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgroField("موجودی", qty, { qty = it }, Modifier.weight(1f))
            AgroField("واحد", unit, { unit = it }, Modifier.weight(1f))
        }
        AgroField("حداقل موجودی هشدار", min) { min = it }
        Button(
            onClick = {
                onSave(name, category, parseLocalizedDouble(qty)!!, unit, parseLocalizedDouble(min) ?: 0.0)
                name = ""; qty = ""; showForm = false
            },
            enabled = name.isNotBlank() && (parseLocalizedDouble(qty)?.let { it.isFinite() && it >= 0.0 } == true) && (parseLocalizedDouble(min)?.let { it.isFinite() && it >= 0.0 } == true),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text("ذخیره در انبار") }
    }

    AgroSectionHeader("موجودی انبار نهاده", count = items.size)
    if (items.isEmpty()) {
        AgroEmptyState(
            icon = Icons.Rounded.Inventory2,
            title = "انبار خالی است",
            subtitle = "کود، بذر، سم و تجهیزات مصرفی را با حد هشدار ثبت کنید.",
        )
    }
    items.filter { item ->
        when (salesFilter) {
            "ALL" -> true
            null -> item.greenhouseId == null
            else -> item.greenhouseId == salesFilter
        }
    }.forEach { item ->
        var editing by remember(item.id) { mutableStateOf(false) }
        var editName by remember(item.id) { mutableStateOf(item.name) }
        var editQty by remember(item.id) { mutableStateOf(item.quantity.toString()) }
        var editMin by remember(item.id) { mutableStateOf(item.minimumQuantity.toString()) }
        val low = item.minimumQuantity > 0.0 && item.quantity <= item.minimumQuantity
        AgroCard(borderColor = if (low) AgroWarning else AgroOutline) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("${item.name} (${item.category})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface, modifier = Modifier.weight(1f))
                AgroBadge(
                    text = if (low) "کمبود موجودی" else "${item.quantity.asMoney()} ${item.unit}",
                    containerColor = if (low) AgroWarningContainer else AgroPrimaryContainer,
                    contentColor = if (low) AgroWarning else AgroOnPrimaryContainer,
                )
            }
            Text("موجودی فعلی: ${item.quantity.asMoney()} ${item.unit} • حداقل هشدار: ${item.minimumQuantity.asMoney()}", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            AnimatedVisibility(visible = editing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgroField("نام کالا", editName) { editName = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AgroField("موجودی", editQty, { editQty = it }, Modifier.weight(1f))
                        AgroField("حداقل هشدار", editMin, { editMin = it }, Modifier.weight(1f))
                    }
                    Button(
                        enabled = editName.isNotBlank() && parseLocalizedDouble(editQty)?.let { it.isFinite() && it >= 0 } == true && parseLocalizedDouble(editMin)?.let { it.isFinite() && it >= 0 } == true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            onUpdate(item.copy(name = editName.trim(), quantity = parseLocalizedDouble(editQty)!!, minimumQuantity = parseLocalizedDouble(editMin) ?: 0.0))
                            editing = false
                        },
                    ) { Text("ذخیره ویرایش") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن" else "ویرایش") }
                AgroConfirmDeleteButton(onConfirm = { onDelete(item.id) })
            }
        }
    }
}

@Composable
private fun FinancePage(
    greenhouses: List<GreenhouseEntity>,
    items: List<FinancialEntryEntity>,
    balance: Long,
    autoOpenCreate: Boolean,
    onAutoOpenConsumed: () -> Unit,
    onSave: (String, String, Long, String, String?) -> Unit,
    onUpdate: (FinancialEntryEntity) -> Unit,
    onDelete: (String) -> Unit,
) {
    var showForm by remember { mutableStateOf(false) }
    LaunchedEffect(autoOpenCreate) {
        if (autoOpenCreate) {
            showForm = true
            onAutoOpenConsumed()
        }
    }
    var type by remember { mutableStateOf("EXPENSE") }
    var category by remember { mutableStateOf("نهاده و مصرفی") }
    var selectedGreenhouseId by remember { mutableStateOf<String?>(null) }
    var salesFilter by remember { mutableStateOf<String?>("ALL") }
    var amount by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }

    val totalIncome = items.filter { it.type == "INCOME" }.sumOf { it.amount }
    val totalExpense = items.filter { it.type == "EXPENSE" }.sumOf { it.amount }

    AgroCard {
        Text("تراز خالص (ریال)", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
        Text(
            text = formatRials(balance),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = if (balance < 0L) AgroError else AgroPrimary,
        )
        HorizontalDivider(color = AgroOutline)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("کل درآمد", style = MaterialTheme.typography.labelSmall, color = AgroMuted)
                Text(formatRials(totalIncome), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroPrimary)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("کل هزینه", style = MaterialTheme.typography.labelSmall, color = AgroMuted)
                Text(formatRials(totalExpense), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroError)
            }
        }
    }

    // فروش محصول هر گلخانه جداست؛ مجموع همه فقط خلاصه جداگانه است.
    val saleTotals = com.molido.agroai.domain.GreenhouseSales.saleTotals(
        items.filter { it.type == "INCOME" }.map { it.greenhouseId to it.amount },
        greenhouses.map { it.id },
    )
    AgroCard {
        Text("فروش محصول هر گلخانه (جدا)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface)
        if (greenhouses.isEmpty()) {
            Text("برای ثبت فروش اول یک گلخانه بسازید.", style = MaterialTheme.typography.bodySmall, color = AgroWarning)
        }
        greenhouses.forEach { greenhouse ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(greenhouse.name, style = MaterialTheme.typography.bodySmall, color = AgroOnSurface)
                Text("${formatRials(saleTotals.perGreenhouse[greenhouse.id] ?: 0L)} ریال", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AgroPrimary)
            }
        }
        if (saleTotals.unassigned > 0L) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("بدون گلخانه (نیازمند تعیین گلخانه)", style = MaterialTheme.typography.bodySmall, color = AgroWarning)
                Text("${formatRials(saleTotals.unassigned)} ریال", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AgroWarning)
            }
        }
        HorizontalDivider(color = AgroOutline)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("مجموع فروش همه گلخانه‌ها (خلاصه)", style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            Text("${formatRials(saleTotals.assignedTotal)} ریال", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AgroMuted)
        }
    }

    AgroCollapsibleForm(
        addButtonLabel = "ثبت سند مالی جدید",
        formTitle = "ثبت درآمد یا هزینه",
        expanded = showForm,
        onExpandedChange = { showForm = it },
    ) {
        AgroSegmentedTabs(
            tabs = listOf("هزینه", "درآمد"),
            selectedIndex = if (type == "EXPENSE") 0 else 1,
            onSelect = { type = if (it == 0) "EXPENSE" else "INCOME" },
        )
        AgroDropdownSelector(
            label = if (type == "INCOME") "گلخانه فروش (اجباری)" else "گلخانه",
            selectedText = greenhouses.firstOrNull { it.id == selectedGreenhouseId }?.name ?: "انتخاب نشده",
            items = greenhouses.map { it.id to it.name },
            onSelect = { selectedGreenhouseId = it },
        )
        if (type == "INCOME" && selectedGreenhouseId == null) {
            Text("فروش محصول هر گلخانه جداست؛ گلخانه این فروش را انتخاب کنید.", style = MaterialTheme.typography.bodySmall, color = AgroWarning)
        }
        AgroField("دسته‌بندی", category) { category = it }
        AgroField("مبلغ (ریال)", amount) { amount = it }
        AgroField("شرح سند", description) { description = it }
        Button(
            onClick = {
                onSave(type, category, parseLocalizedRials(amount)!!, description, selectedGreenhouseId)
                amount = ""; description = ""; showForm = false
            },
            enabled = parseLocalizedRials(amount)?.let { it > 0L } == true &&
                (type != "INCOME" || com.molido.agroai.domain.GreenhouseSales.isValidSale(selectedGreenhouseId, greenhouses.map { it.id })),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            shape = RoundedCornerShape(12.dp),
        ) { Text("ثبت سند مالی") }
    }

    AgroSectionHeader("اسناد مالی", count = items.size)
    AgroDropdownSelector(
        label = "فیلتر گلخانه",
        selectedText = when (salesFilter) {
            "ALL" -> "همه"
            null -> "بدون گلخانه"
            else -> greenhouses.firstOrNull { it.id == salesFilter }?.name ?: "همه"
        },
        items = listOf("ALL" to "همه") + greenhouses.map { it.id to it.name } + listOf("UNASSIGNED" to "بدون گلخانه"),
        onSelect = { salesFilter = if (it == "UNASSIGNED") null else it },
    )
    if (items.isEmpty()) {
        AgroEmptyState(
            icon = Icons.Rounded.AccountBalanceWallet,
            title = "سندی ثبت نشده است",
            subtitle = "درآمدهای فروش و هزینه‌های گلخانه را برای محاسبه دقیق سود و زیان ثبت کنید.",
        )
    }
    items.filter { item ->
        when (salesFilter) {
            "ALL" -> true
            null -> item.greenhouseId == null
            else -> item.greenhouseId == salesFilter
        }
    }.forEach { item ->
        var editing by remember(item.id) { mutableStateOf(false) }
        var editCategory by remember(item.id) { mutableStateOf(item.category) }
        var editAmount by remember(item.id) { mutableStateOf(item.amount.toString()) }
        var editDescription by remember(item.id) { mutableStateOf(item.description) }
        var editGreenhouseId by remember(item.id) { mutableStateOf(item.greenhouseId) }
        val isIncome = item.type == "INCOME"
        AgroCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(item.category, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AgroOnSurface, modifier = Modifier.weight(1f))
                AgroBadge(
                    text = if (isIncome) "درآمد" else "هزینه",
                    containerColor = if (isIncome) AgroPrimaryContainer else AgroErrorContainer,
                    contentColor = if (isIncome) AgroOnPrimaryContainer else AgroError,
                )
            }
            Text(
                text = "${formatRials(item.amount)} ریال",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (isIncome) AgroPrimary else AgroError,
            )
            Text(
                text = "گلخانه: " + (greenhouses.firstOrNull { it.id == item.greenhouseId }?.name ?: "بدون گلخانه"),
                style = MaterialTheme.typography.labelSmall,
                color = if (item.greenhouseId == null) AgroWarning else AgroMuted,
            )
            if (item.description.isNotBlank()) Text(item.description, style = MaterialTheme.typography.bodySmall, color = AgroMuted)
            AnimatedVisibility(visible = editing) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AgroDropdownSelector(
                        label = "گلخانه",
                        selectedText = greenhouses.firstOrNull { it.id == editGreenhouseId }?.name ?: "بدون گلخانه",
                        items = greenhouses.map { it.id to it.name },
                        onSelect = { editGreenhouseId = it },
                    )
                    AgroField("دسته‌بندی", editCategory) { editCategory = it }
                    AgroField("مبلغ", editAmount) { editAmount = it }
                    AgroField("شرح", editDescription) { editDescription = it }
                    Button(
                        enabled = editCategory.isNotBlank() && parseLocalizedRials(editAmount)?.let { it > 0L } == true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        onClick = {
                            onUpdate(item.copy(greenhouseId = editGreenhouseId, category = editCategory.trim(), amount = parseLocalizedRials(editAmount)!!, description = editDescription))
                            editing = false
                        },
                    ) { Text("ذخیره ویرایش") }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { editing = !editing }) { Text(if (editing) "بستن" else "ویرایش") }
                AgroConfirmDeleteButton(onConfirm = { onDelete(item.id) })
            }
        }
    }
}

private fun Double.asMoney(): String = String.format(java.util.Locale("fa", "IR"), "%,.0f", this)
/**
 * Wave 1 honest labelling: the default free Supabase cloud is a subset of the self-hosted
 * API. Say so in the app, with the exact missing capabilities, instead of letting ERP
 * features fail silently. Full parity needs the self-hosted server (see docs/IMPLEMENTATION_STATUS.md).
 */
@Composable
private fun CloudLimitedNotice(context: android.content.Context) {
    val isCloud = remember(context) { ServerConfig.isSupabaseUrl(ServerConfig.baseUrl(context)) }
    if (!isCloud) return
    Surface(
        color = AgroPrimaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "حالت ابری محدود: ابر پیش‌فرض فقط ورود، همگام‌سازی، سرنخ و فعالیت CRM، محصول، برداشت، گزارش مالی، سنسور و دعوت تیمی را دارد. " +
                "سفارش فروش/خرید، تسویه، انبار پیشرفته و FEFO، لات و مرجوعی، بهای تمام‌شده دوره کشت و تشخیص بیماری سمت سرور روی ابر پیش‌فرض نیستند و به سرور خودمیزبان نیاز دارند.",
            color = AgroOnPrimaryContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
        )
    }
}
