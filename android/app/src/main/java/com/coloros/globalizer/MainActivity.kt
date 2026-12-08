package com.coloros.globalizer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val openUpdatesTrigger = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }
        if (intent?.getBooleanExtra(UpdateManager.EXTRA_OPEN_UPDATES, false) == true) {
            openUpdatesTrigger.value = true
        }
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE11D48),
                    secondary = Color(0xFF22C55E),
                    background = Color.Transparent,
                    surface = Color(0xC9141822),
                    surfaceVariant = Color(0xD41D2230),
                )
            ) {
                GlobalizerApp(openUpdatesTrigger)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(UpdateManager.EXTRA_OPEN_UPDATES, false)) {
            openUpdatesTrigger.value = true
        }
    }
}

@Composable
fun GlobalizerApp(openUpdatesTrigger: MutableState<Boolean>) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var live by remember { mutableStateOf<LiveFullState?>(null) }
    var busy by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(listOf("Готов к работе (${RustBridge.engineInfo()}). Нажмите «↻» для обновления живого статуса.")) }
    val logListState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            logListState.animateScrollToItem(logs.lastIndex)
        }
    }

    var selectedDebloat by remember { mutableStateOf<Set<String>>(emptySet()) }
    var debloatFilter by remember { mutableStateOf("all") }
    var debloatSearch by remember { mutableStateOf("") }

    var selectedTweaks by remember { mutableStateOf<Set<String>>(emptySet()) }

    var selectedApks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var apkSearch by remember { mutableStateOf("") }
    var apkCat by remember { mutableStateOf("all") }
    var disableCn by remember { mutableStateOf(true) }
    var githubMirror by remember { mutableStateOf(GlobalizerEngine.DEFAULT_GITHUB_MIRROR) }

    var selectedNotify by remember { mutableStateOf<Set<String>>(emptySet()) }
    var notifySearch by remember { mutableStateOf("") }

    val context = LocalContext.current
    var showRebootDialog by remember { mutableStateOf(false) }
    var showUpdatesDialog by remember { mutableStateOf(false) }
    var updateInfo by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var checkingUpdates by remember { mutableStateOf(false) }
    var showWhatsNewBanner by remember { mutableStateOf(false) }
    var rpGms by remember { mutableStateOf(true) }
    var rpWearos by remember { mutableStateOf(true) }
    var rpDiscover by remember { mutableStateOf(true) }
    var rpDoze by remember { mutableStateOf(true) }
    var rpFeatures by remember { mutableStateOf(true) }
    var rpDesktop by remember { mutableStateOf(true) }
    var rpCarrier by remember { mutableStateOf(false) }

    fun addLog(msg: String) {
        logs = (logs + msg).takeLast(120)
    }

    fun checkUpdates(manual: Boolean = false) {
        if (checkingUpdates) return
        checkingUpdates = true
        if (manual) addLog("🔔 Проверяю обновления приложения и патчей...")
        scope.launch(Dispatchers.IO) {
            val res = UpdateManager.checkForUpdates(context)
            if (res.ok && res.totalUpdatesCount > 0) {
                UpdateManager.notifyIfNewUpdates(context, res, force = manual)
            }
            val whatsNew = UpdateManager.shouldShowWhatsNew(context)
            UpdateManager.ensureSeenInitialized(context)
            withContext(Dispatchers.Main) {
                updateInfo = res
                checkingUpdates = false
                if (whatsNew && res.ok) showWhatsNewBanner = true
                if (!res.ok) {
                    if (manual) addLog("Ошибка проверки обновлений: ${res.error}")
                } else if (res.totalUpdatesCount > 0) {
                    addLog("🔔 Доступно обновлений: ${res.totalUpdatesCount} (нажмите 🔔 в шапке)")
                } else if (manual) {
                    addLog("✓ Установлены актуальные версии приложения (v${res.app?.localVersionName ?: "1.2.1"}) и всех патчей.")
                }
            }
        }
    }

    fun reload(showLog: Boolean = false) {
        if (refreshing) return
        refreshing = true
        scope.launch(Dispatchers.IO) {
            val st = GlobalizerEngine.loadLiveFullState()
            withContext(Dispatchers.Main) {
                live = st
                refreshing = false
                if (showLog) addLog("Статус перепроверен: применено твиков ${st.tweaksStatus.values.count { it.applied }}/${GlobalizerEngine.GLOBAL_TWEAKS.size}, Global APK: ${st.globalPack.size}")
            }
        }
    }

    LaunchedEffect(Unit) {
        reload()
        checkUpdates(manual = false)
    }

    LaunchedEffect(openUpdatesTrigger.value) {
        if (openUpdatesTrigger.value) {
            showUpdatesDialog = true
            openUpdatesTrigger.value = false
        }
    }

    fun runAsync(title: String, block: suspend ((String) -> Unit) -> Unit) {
        if (busy) return
        busy = true
        addLog("▶ $title")
        scope.launch(Dispatchers.IO) {
            block { line -> scope.launch(Dispatchers.Main) { addLog(line) } }
            val st = GlobalizerEngine.loadLiveFullState()
            withContext(Dispatchers.Main) {
                live = st
                busy = false
            }
        }
    }

    val tabs = listOf("Профили", "Деблоат", "Твики", "Global APK", "Root-патчи", "Уведомления", "Бэкапы", "Разблокировка")

    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B0D12))) {
        Image(
            painter = painterResource(id = R.drawable.bg_app),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xA60B0D12), Color(0xBF0B0D12), Color(0xE00B0D12))
                    )
                )
        )
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xD612151E))
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_brand),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "ColorOS Globalizer",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${GlobalizerEngine.deviceLabel()} · ${RustBridge.badgeText()}",
                                fontSize = 11.sp,
                                color = Color(0xFF94A3B8),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        StatusPill(if (live?.hasRoot == true) "Root" else "Нет Root", live?.hasRoot == true)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        val updCnt = updateInfo?.totalUpdatesCount ?: 0
                        Button(
                            onClick = { showUpdatesDialog = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (updCnt > 0) Color(0xFF16A34A) else Color(0xFF1E293B),
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp).defaultMinSize(minWidth = 1.dp),
                        ) {
                            Text(
                                if (updCnt > 0) "🔔 $updCnt" else "🔔 Обновления",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        OutlinedButton(
                            onClick = { reload(showLog = true); checkUpdates(manual = true) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp).defaultMinSize(minWidth = 1.dp),
                        ) {
                            Text(
                                if (refreshing || checkingUpdates) "↻ ..." else "↻ Проверить",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                        OutlinedButton(
                            onClick = { showRebootDialog = true },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp).defaultMinSize(minWidth = 1.dp),
                        ) { Text("⚡ Ребут", fontSize = 11.5.sp, maxLines = 1) }
                        Spacer(Modifier.weight(1f))
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pay.cloudtips.ru/p/d783fec6")))
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color(0xFF111827)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp).defaultMinSize(minWidth = 1.dp),
                        ) { Text("☕", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    tabs.forEachIndexed { idx, label ->
                        FilterChip(
                            selected = tab == idx,
                            onClick = { tab = idx },
                            label = { Text(label, fontSize = 12.sp) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (busy || refreshing || checkingUpdates) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp))
            }
            val bannerUpd = updateInfo
            if (bannerUpd != null && bannerUpd.ok && bannerUpd.totalUpdatesCount > 0) {
                Surface(
                    color = Color(0xFF14532D),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF22C55E)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { showUpdatesDialog = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "🔔 Доступно обновлений: ${bannerUpd.totalUpdatesCount}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFBBF7D0),
                            )
                            val names = buildList {
                                if (bannerUpd.app?.hasUpdate == true) add("Globalizer ${bannerUpd.app.remoteVersionName}")
                                if (bannerUpd.rootPatch?.hasUpdate == true) add("RootPatch ${bannerUpd.rootPatch.remoteVersion}")
                                bannerUpd.patchUpdates.forEach { add("${it.title} ${it.remoteVersion}") }
                            }.joinToString(" · ")
                            Text(names, fontSize = 11.sp, color = Color(0xFFDCFCE7))
                        }
                        Text("Открыть →", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            } else if (showWhatsNewBanner) {
                Surface(
                    color = Color(0xFF1E3A8A),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF60A5FA)),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable {
                        showWhatsNewBanner = false
                        UpdateManager.markWhatsNewSeen(context)
                        showUpdatesDialog = true
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "✨ Обновлено до v${updateInfo?.app?.localVersionName ?: "1.2.1"} — посмотреть список изменений",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        Text("✕", fontSize = 13.sp, color = Color(0xFFBFDBFE), modifier = Modifier.clickable {
                            showWhatsNewBanner = false
                            UpdateManager.markWhatsNewSeen(context)
                        }.padding(start = 8.dp))
                    }
                }
            }
            Box(modifier = Modifier.weight(1f)) {
                when (tab) {
                    // 0. ПРОФИЛИ И ОБЗОР
                    0 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        item {
                            val preOn = live?.debloatItems?.count { it.kind == "preload" && it.status == "enabled" } ?: 0
                            val sysOn = live?.debloatItems?.count { it.kind == "system" && it.status == "enabled" } ?: 0
                            val twOn = live?.tweaksStatus?.values?.count { it.applied } ?: 0
                            val snapsCnt = live?.snapshots?.size ?: 0
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                MiniStat("CN вкл", "$preOn+$sysOn", Modifier.weight(1f))
                                MiniStat("Твики", "$twOn/${GlobalizerEngine.GLOBAL_TWEAKS.size}", Modifier.weight(1f))
                                MiniStat("Снимки", "$snapsCnt", Modifier.weight(1f))
                            }
                        }
                        item {
                            PresetCard(
                                title = "Полная замена CN → Global APK в 1 клик",
                                desc = "Ставит проверенный набор родных Global ColorOS 17 приложений (Календарь, Погода, Часы, Заметки, Файлы, Боковая панель, Поиск и др.) + собирает Root Overlay ZIP при конфликте подписи.",
                                btnText = "Заменить CN → Global",
                                btnColor = Color(0xFF16A34A),
                                onClick = { runAsync("Замена CN → Global") { GlobalizerEngine.runPreset("global_apps_full", githubMirror, live, it) } }
                            )
                        }
                        item {
                            PresetCard(
                                title = "Сбалансированная глобализация",
                                desc = "Отключает рекомендованный CN-мусор, проверку APK, Breeno, рекламу/телеметрию, включает GMS, поиск по точкам и уведомления для важных приложений.",
                                btnText = "Применить профиль",
                                btnColor = Color(0xFFE11D48),
                                onClick = { runAsync("Сбалансированный профиль") { GlobalizerEngine.runPreset("balanced", githubMirror, live, it) } }
                            )
                        }
                        item {
                            PresetCard(
                                title = "Максимум (полный деблоат + все твики + Doze)",
                                desc = "Удаляет CN-предустановки из профиля, отключает системный CN-мусор, применяет все твики и снимает ограничения Doze со всех пользовательских приложений.",
                                btnText = "Применить максимум",
                                btnColor = Color(0xFFD97706),
                                onClick = { runAsync("Профиль Максимум") { GlobalizerEngine.runPreset("max_noroot", githubMirror, live, it) } }
                            )
                        }
                        item {
                            PresetCard(
                                title = "Массово: Уведомления + Батарея (Doze)",
                                desc = "Включает POST_NOTIFICATIONS, AppOps и белый список Doze для всех пользовательских приложений сразу.",
                                btnText = "Включить всем сразу",
                                btnColor = Color(0xFF0284C7),
                                onClick = { runAsync("Массовые уведомления и Doze") { GlobalizerEngine.runPreset("notify_all", githubMirror, live, it) } }
                            )
                        }
                        item {
                            Surface(
                                color = Color(0xFF2B1F0B),
                                shape = RoundedCornerShape(14.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFF59E0B)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                        Text("☕ Поддержать проект", fontWeight = FontWeight.Bold, fontSize = 14.5.sp, color = Color(0xFFFCD34D))
                                        Text("Если ColorOS Globalizer помог — угостите автора кофе", fontSize = 11.5.sp, color = Color(0xFFFDE68A))
                                    }
                                    Button(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://pay.cloudtips.ru/p/d783fec6")))
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color(0xFF111827)),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    ) { Text("На кофе", fontWeight = FontWeight.Bold, fontSize = 12.5.sp) }
                                }
                            }
                        }
                        item {
                            PresetCard(
                                title = "Разблокировка загрузчика (Deep Testing + Аккаунт)",
                                desc = "Восстанавливает все CN-сервисы HeyTap/OPPO/OTA и доустанавливает DeepTesting.apk.",
                                btnText = "Подготовить Deep Testing",
                                btnColor = Color(0xFF2563EB),
                                onClick = { runAsync("Подготовка к разблокировке") { GlobalizerEngine.runPreset("unlock_prep", githubMirror, live, it) } }
                            )
                        }
                    }

                    // 1. ДЕБЛОАТ (CN)
                    1 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                        OutlinedTextField(
                            value = debloatSearch,
                            onValueChange = { debloatSearch = it },
                            label = { Text("Поиск CN-пакетов...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            FilterChip(selected = debloatFilter == "all", onClick = { debloatFilter = "all" }, label = { Text("Все", fontSize = 11.sp) })
                            FilterChip(selected = debloatFilter == "preload", onClick = { debloatFilter = "preload" }, label = { Text("Предустановки", fontSize = 11.sp) })
                            FilterChip(selected = debloatFilter == "system", onClick = { debloatFilter = "system" }, label = { Text("Системные", fontSize = 11.sp) })
                            TextButton(onClick = {
                                selectedDebloat = (live?.debloatItems ?: emptyList()).filter { it.recommended && it.status == "enabled" }.map { it.pkg }.toSet()
                            }) { Text("Рекоменд.", fontSize = 11.sp) }
                            TextButton(onClick = { selectedDebloat = emptySet() }) { Text("Сброс", fontSize = 11.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { if (selectedDebloat.isNotEmpty()) runAsync("Отключение ${selectedDebloat.size}") { GlobalizerEngine.debloatBatch(selectedDebloat.toList(), "disable", it) } },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                                contentPadding = PaddingValues(6.dp)
                            ) { Text("Отключить (${selectedDebloat.size})", fontSize = 11.sp) }
                            Button(
                                onClick = { if (selectedDebloat.isNotEmpty()) runAsync("Удаление ${selectedDebloat.size}") { GlobalizerEngine.debloatBatch(selectedDebloat.toList(), "remove", it) } },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(6.dp)
                            ) { Text("Удалить", fontSize = 11.sp) }
                            Button(
                                onClick = { if (selectedDebloat.isNotEmpty()) runAsync("Восстановление ${selectedDebloat.size}") { GlobalizerEngine.debloatBatch(selectedDebloat.toList(), "restore", it) } },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                contentPadding = PaddingValues(6.dp)
                            ) { Text("Вернуть", fontSize = 11.sp) }
                        }
                        val filtered = remember(live, debloatFilter, debloatSearch) {
                            val q = debloatSearch.trim().lowercase()
                            (live?.debloatItems ?: emptyList()).filter {
                                (debloatFilter == "all" || it.kind == debloatFilter) &&
                                    (q.isBlank() || it.pkg.lowercase().contains(q) || it.title.lowercase().contains(q))
                            }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            items(filtered, key = { it.pkg }) { item ->
                                val checked = item.pkg in selectedDebloat
                                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable {
                                    selectedDebloat = if (checked) selectedDebloat - item.pkg else selectedDebloat + item.pkg
                                }) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
                                        Checkbox(checked = checked, onCheckedChange = { selectedDebloat = if (it) selectedDebloat + item.pkg else selectedDebloat - item.pkg })
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                            Text("${item.pkg} · ${item.desc}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                        }
                                        StatusPill(
                                            text = when (item.status) { "enabled" -> "Включён"; "disabled" -> "Отключён"; else -> "Удалён" },
                                            active = item.status != "enabled"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. ТВИКИ ГЛОБАЛИЗАЦИИ (С ЖИВЫМ СТАТУСОМ)
                    2 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                        val twStatus = live?.tweaksStatus ?: emptyMap()
                        val appliedCount = twStatus.values.count { it.applied }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("Применено: $appliedCount / ${GlobalizerEngine.GLOBAL_TWEAKS.size}", fontSize = 12.5.sp, color = Color(0xFF22C55E), fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = {
                                selectedTweaks = GlobalizerEngine.GLOBAL_TWEAKS.filter { it.recommended && twStatus[it.id]?.applied != true }.map { it.id }.toSet()
                            }) { Text("Выбрать не примен.", fontSize = 11.sp) }
                            Button(
                                onClick = {
                                    if (selectedTweaks.isNotEmpty()) runAsync("Применение ${selectedTweaks.size} твиков") {
                                        GlobalizerEngine.applyTweaks(selectedTweaks.toList(), it)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) { Text("Применить (${selectedTweaks.size})", fontSize = 11.sp) }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            items(GlobalizerEngine.GLOBAL_TWEAKS, key = { it.id }) { t ->
                                val st = twStatus[t.id]
                                val applied = st?.applied == true
                                val checked = t.id in selectedTweaks
                                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable {
                                    selectedTweaks = if (checked) selectedTweaks - t.id else selectedTweaks + t.id
                                }) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(checked = checked, onCheckedChange = { selectedTweaks = if (it) selectedTweaks + t.id else selectedTweaks - t.id })
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(t.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                                Text(t.description, fontSize = 11.sp, color = Color(0xFF94A3B8))
                                            }
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 12.dp)) {
                                            StatusPill(if (applied) "Применён" else "Не применён", applied)
                                            Text(st?.detail ?: "...", fontSize = 10.5.sp, color = Color(0xFF94A3B8), modifier = Modifier.weight(1f))
                                            OutlinedButton(
                                                onClick = { runAsync(t.title) { GlobalizerEngine.applyTweaks(listOf(t.id), it) } },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                                modifier = Modifier.height(28.dp)
                                            ) { Text(if (applied) "Повторить" else "Применить", fontSize = 11.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. GLOBAL COLOROS 17 APK PACK
                    3 -> Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                        val pack = live?.globalPack ?: emptyList()
                        OutlinedTextField(value = apkSearch, onValueChange = { apkSearch = it }, label = { Text("Поиск среди ${pack.size} Global APK...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = githubMirror, onValueChange = { githubMirror = it }, label = { Text("GitHub Releases зеркало (подгрузка по требованию)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            FilterChip(selected = apkCat == "all", onClick = { apkCat = "all" }, label = { Text("Все", fontSize = 11.sp) })
                            FilterChip(selected = apkCat == "coloros", onClick = { apkCat = "coloros" }, label = { Text("ColorOS", fontSize = 11.sp) })
                            FilterChip(selected = apkCat == "google", onClick = { apkCat = "google" }, label = { Text("Google", fontSize = 11.sp) })
                            Checkbox(checked = disableCn, onCheckedChange = { disableCn = it })
                            Text("Откл. CN", fontSize = 11.sp, color = Color(0xFFCBD5E1))
                            TextButton(onClick = { selectedApks = pack.filter { it.pkg in GlobalizerEngine.RECOMMENDED_GLOBAL_PKGS }.map { it.file }.toSet() }) { Text("Рекоменд.", fontSize = 11.sp) }
                            TextButton(onClick = { selectedApks = emptySet() }) { Text("Сброс", fontSize = 11.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = {
                                    val chosen = pack.filter { it.file in selectedApks }
                                    if (chosen.isNotEmpty()) runAsync("Установка ${chosen.size} Global APK") { log ->
                                        val snap = GlobalizerEngine.createSnapshot()
                                        chosen.forEach { GlobalizerEngine.installGlobalApk(it, disableCn, githubMirror, snap, log) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                            ) { Text("Установить (${selectedApks.size})", fontSize = 12.sp) }
                            Button(
                                onClick = {
                                    val chosen = pack.filter { it.file in selectedApks }
                                    if (chosen.isNotEmpty()) runAsync("Сборка Root Overlay ZIP") { GlobalizerEngine.buildAndInstallOverlayZip(chosen, it) }
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Root Overlay ZIP", fontSize = 12.sp) }
                        }
                        val filtered = remember(pack, apkSearch, apkCat) {
                            val q = apkSearch.trim().lowercase()
                            pack.filter {
                                (apkCat == "all" || it.category == apkCat) &&
                                    (q.isBlank() || it.title.lowercase().contains(q) || it.pkg.lowercase().contains(q) || it.file.lowercase().contains(q))
                            }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            items(filtered, key = { it.file }) { item ->
                                val checked = item.file in selectedApks
                                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable {
                                    selectedApks = if (checked) selectedApks - item.file else selectedApks + item.file
                                }) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
                                        Checkbox(checked = checked, onCheckedChange = { selectedApks = if (it) selectedApks + item.file else selectedApks - item.file })
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                            Text("${item.pkg} · ${item.sizeMb} MB · ${if (item.existsLocally) "На телефоне" else "GitHub"}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                        }
                                        StatusPill(
                                            text = when (item.installedStatus) { "overlay" -> "Overlay"; "installed" -> "Стоит"; else -> "Нет" },
                                            active = item.installedStatus != "none"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. ROOT-ПАТЧИ И ВСТРОЕННЫЕ МОДУЛИ
                    4 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            val rp = live?.rootStatus ?: RootPatchLiveStatus()
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Живой статус Root-патчей", fontWeight = FontWeight.Bold, color = Color.White)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                        StatusPill("Модуль", rp.moduleInstalled)
                                        StatusPill("Overlay", rp.overlayInstalled)
                                        StatusPill("GMS", rp.gms)
                                        StatusPill("Wear OS", rp.wearos)
                                        StatusPill("Discover", rp.discover)
                                        StatusPill("Doze XML", rp.globalDoze)
                                        StatusPill("5G SA", rp.globalFeatures)
                                        StatusPill("Desktop", rp.desktop)
                                        StatusPill("VoLTE", rp.carrier)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text("Конструктор Root-модуля (KernelSU / Magisk)", fontWeight = FontWeight.Bold, color = Color.White)
                                    CheckRow("Полный Global GMS Unlock", rpGms) { rpGms = it }
                                    CheckRow("Фикс Global-часов (Wear OS / Galaxy / OnePlus)", rpWearos) { rpWearos = it }
                                    CheckRow("Google Discover (REGION_NAME=IN)", rpDiscover) { rpDiscover = it }
                                    CheckRow("Global ColorOS 17 Doze Whitelist", rpDoze) { rpDoze = it }
                                    CheckRow("Global ColorOS 17 App Features (5G SA)", rpFeatures) { rpFeatures = it }
                                    CheckRow("Extended Desktop Mode", rpDesktop) { rpDesktop = it }
                                    CheckRow("VoLTE / VoWiFi Carrier Props", rpCarrier) { rpCarrier = it }
                                    Button(
                                        onClick = { runAsync("Сборка и установка Root-патча") { GlobalizerEngine.buildAndInstallRootPatch(rpGms, rpWearos, rpDiscover, rpDoze, rpFeatures, rpDesktop, rpCarrier, it) } },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Собрать и установить Root-патч") }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = { runAsync("Удаление RootPatch") { GlobalizerEngine.uninstallRootModule("coloros_globalizer_patch", it) } },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("Удалить RootPatch", fontSize = 11.5.sp, color = Color(0xFFFCA5A5)) }
                                        OutlinedButton(
                                            onClick = { runAsync("Удаление GlobalApps Overlay") { GlobalizerEngine.uninstallRootModule("coloros_global_apks_overlay", it) } },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("Удалить Overlay", fontSize = 11.5.sp, color = Color(0xFFFCA5A5)) }
                                    }
                                }
                            }
                        }
                        item {
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("Разлок всех LTE/5G бэндов (Qualcomm EFS DIAG)", fontWeight = FontWeight.Bold, color = Color.White, fontSize = 14.sp)
                                    Text("Переключает USB в режим diag,adb для патча policyman (global_defines.xml → hardware) через ПК-версию Globalizer или WebUSB без QPST.", fontSize = 11.5.sp, color = Color(0xFF94A3B8))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        Button(
                                            onClick = { runAsync("Включение USB DIAG") { GlobalizerEngine.setDiagMode(true, it) } },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("Включить DIAG", fontSize = 11.5.sp) }
                                        OutlinedButton(
                                            onClick = { runAsync("Возврат USB ADB") { GlobalizerEngine.setDiagMode(false, it) } },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        ) { Text("Вернуть ADB", fontSize = 11.5.sp) }
                                    }
                                }
                            }
                        }
                        item { Text("Встроенные модули и APK (GitHub / bundled_apks/)", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 4.dp)) }
                        items(live?.bundledFiles ?: emptyList()) { b ->
                            val patchUpd = updateInfo?.patchUpdates?.firstOrNull { it.target == b.targetId }
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(b.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                            val szTxt = if (b.existsLocally) "${b.sizeMb} MB" else "GitHub Release"
                                            Text("$szTxt · ${if (b.isZip) "Root ZIP-модуль" else "Android APK"}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                            if (b.desc.isNotBlank()) Text(b.desc, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                                            if (patchUpd != null) {
                                                Text("🔔 Обновление: ${patchUpd.installedVersion.ifBlank { "?" }} → ${patchUpd.remoteVersion} · ${patchUpd.changelog}", fontSize = 11.sp, color = Color(0xFFFBBF24))
                                            }
                                        }
                                        StatusPill(
                                            if (patchUpd != null) "Обнова ${patchUpd.remoteVersion}" else if (b.installed) "Установлен" else "Не стоит",
                                            b.installed && patchUpd == null,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        Button(
                                            onClick = {
                                                if (patchUpd != null) {
                                                    runAsync("Обновление ${patchUpd.title} до ${patchUpd.remoteVersion}") { logFn ->
                                                        UpdateManager.installPatchUpdate(patchUpd, logFn)
                                                        checkUpdates(manual = false)
                                                    }
                                                } else {
                                                    runAsync("Установка ${b.name}") { GlobalizerEngine.installBundledFile(b, it) }
                                                }
                                            },
                                            colors = if (patchUpd != null) ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)) else ButtonDefaults.buttonColors(),
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text(if (patchUpd != null) "Обновить до ${patchUpd.remoteVersion}" else if (b.installed) "Переустановить" else "Установить", fontSize = 11.5.sp) }
                                        if (b.installed) {
                                            OutlinedButton(
                                                onClick = { runAsync("Удаление ${b.name}") { GlobalizerEngine.uninstallBundledFile(b, it) } },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                            ) { Text("Удалить", fontSize = 11.5.sp, color = Color(0xFFFCA5A5)) }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5. УВЕДОМЛЕНИЯ И БАТАРЕЯ (DOZE)
                    5 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                        val apps = live?.userApps ?: emptyList()
                        OutlinedTextField(value = notifySearch, onValueChange = { notifySearch = it }, label = { Text("Фильтр приложений (${apps.size})...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton(onClick = { selectedNotify = apps.map { it.pkg }.toSet() }) { Text("Все", fontSize = 11.sp) }
                            TextButton(onClick = { selectedNotify = apps.filter { it.important }.map { it.pkg }.toSet() }) { Text("Важные", fontSize = 11.sp) }
                            TextButton(onClick = { selectedNotify = apps.filter { !it.dozeWhitelisted }.map { it.pkg }.toSet() }) { Text("Без Doze", fontSize = 11.sp) }
                            TextButton(onClick = { selectedNotify = emptySet() }) { Text("Сброс", fontSize = 11.sp) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { if (selectedNotify.isNotEmpty()) runAsync("Уведомления+Doze (${selectedNotify.size})") { GlobalizerEngine.applyNotifyBattery(selectedNotify.toList(), "both", it) } },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                contentPadding = PaddingValues(6.dp)
                            ) { Text("Всё сразу (${selectedNotify.size})", fontSize = 11.sp) }
                            Button(
                                onClick = { if (selectedNotify.isNotEmpty()) runAsync("Doze whitelist (${selectedNotify.size})") { GlobalizerEngine.applyNotifyBattery(selectedNotify.toList(), "battery_unrestrict", it) } },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(6.dp)
                            ) { Text("Только Doze", fontSize = 11.sp) }
                        }
                        val filtered = remember(apps, notifySearch) {
                            val q = notifySearch.trim().lowercase()
                            if (q.isBlank()) apps else apps.filter { it.pkg.lowercase().contains(q) }
                        }
                        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                            items(filtered, key = { it.pkg }) { app ->
                                val checked = app.pkg in selectedNotify
                                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth().clickable {
                                    selectedNotify = if (checked) selectedNotify - app.pkg else selectedNotify + app.pkg
                                }) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
                                        Checkbox(checked = checked, onCheckedChange = { selectedNotify = if (it) selectedNotify + app.pkg else selectedNotify - app.pkg })
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(app.pkg, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                                            if (app.important) Text("Важное приложение", fontSize = 10.5.sp, color = Color(0xFF38BDF8))
                                        }
                                        StatusPill(if (app.dozeWhitelisted) "Doze OK" else "Стандарт", app.dozeWhitelisted)
                                    }
                                }
                            }
                        }
                    }

                    // 6. БЭКАПЫ, СИНХРОНИЗАЦИЯ И ИЗМЕНЁННЫЕ ПАРАМЕТРЫ
                    6 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text("Синхронизация ПК ↔ Телефон", fontWeight = FontWeight.Bold, color = Color.White)
                                    Text("Последняя синхронизация с ПК: ${live?.lastSync ?: "..."}", fontSize = 12.sp, color = Color(0xFF94A3B8))
                                    Text("Снимков: ${live?.snapshots?.size ?: 0} · Изменённых параметров: ${live?.changedParams?.size ?: 0}", fontSize = 12.sp, color = Color(0xFF22C55E))
                                }
                            }
                        }
                        item { Text("Снимки для отката (${live?.snapshots?.size ?: 0})", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 4.dp)) }
                        items(live?.snapshots ?: emptyList()) { s ->
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${s.id} (${s.source})", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                        Text("${s.createdAt} · действий: ${s.actionsCount}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                    }
                                    OutlinedButton(onClick = { runAsync("Откат ${s.id}") { GlobalizerEngine.rollbackSnapshot(s.filePath, it) } }) { Text("Откатить", fontSize = 12.sp) }
                                }
                            }
                        }
                        item { Text("Изменённые параметры (${live?.changedParams?.size ?: 0})", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 8.dp)) }
                        items((live?.changedParams ?: emptyList()).take(80)) { ch ->
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("${ch.target} — ${ch.note}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                    Text("${ch.before} → ${ch.after} · ${ch.source}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                            }
                        }
                    }

                    // 7. РАЗБЛОКИРОВКА ЗАГРУЗЧИКА И СЕРВИСЫ АККАУНТА
                    7 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            PresetCard(
                                title = "Подготовка к разблокировке загрузчика (Deep Testing)",
                                desc = "Восстанавливает все CN-сервисы аккаунта HeyTap/OPPO/OTA и ставит DeepTesting.apk. Для китайского PYB110 заявка подаётся только через CN HeyTap-аккаунт.",
                                btnText = "Восстановить сервисы и поставить Deep Testing",
                                btnColor = Color(0xFF2563EB),
                                onClick = { runAsync("Подготовка к разблокировке") { GlobalizerEngine.runPreset("unlock_prep", githubMirror, live, it) } }
                            )
                        }
                        item { Text("Живой статус сервисов аккаунта и Deep Testing", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 4.dp)) }
                        items(GlobalizerEngine.UNLOCK_SERVICES) { (pkg, title) ->
                            val st = live?.unlockStatus?.get(pkg) ?: "removed"
                            Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                        Text(pkg, fontSize = 11.sp, color = Color(0xFF94A3B8))
                                    }
                                    StatusPill(if (st == "enabled") "Активен" else if (st == "disabled") "Отключён" else "Нет", st == "enabled")
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xDB090B0F),
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(104.dp),
            ) {
                LazyColumn(
                    state = logListState,
                    modifier = Modifier.padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(logs) { line ->
                        Text(line, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFCBD5E1))
                    }
                }
            }
        }
        }
        if (showUpdatesDialog) {
            val u = updateInfo
            val (locVer, locCode) = remember { UpdateManager.getLocalAppVersion(context) }
            AlertDialog(
                onDismissRequest = {
                    showUpdatesDialog = false
                    UpdateManager.markWhatsNewSeen(context)
                    showWhatsNewBanner = false
                },
                containerColor = Color(0xFF151821),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("🔔 Обновления и изменения", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                        StatusPill(if ((u?.totalUpdatesCount ?: 0) > 0) "Есть (${u?.totalUpdatesCount})" else "Актуально", (u?.totalUpdatesCount ?: 0) == 0)
                    }
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    ) {
                        if (u == null) {
                            Text("Загрузка манифеста обновлений...", fontSize = 12.5.sp, color = Color(0xFF94A3B8))
                        } else if (!u.ok) {
                            Text("Не удалось проверить обновления: ${u.error}", fontSize = 12.5.sp, color = Color(0xFFFCA5A5))
                        } else {
                            val app = u.app
                            Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF1E2433), modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "ColorOS Globalizer: v$locVer ($locCode)" +
                                            if (app?.hasUpdate == true) " → v${app.remoteVersionName}!" else " (актуальна)",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = if (app?.hasUpdate == true) Color(0xFF4ADE80) else Color.White,
                                    )
                                    if (u.updatedAt.isNotBlank()) {
                                        Text("Обновлено: ${u.updatedAt}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                    }
                                    if (app != null && app.changelog.isNotEmpty()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text("Что нового в v${app.remoteVersionName}:", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFFCD34D))
                                        app.changelog.forEach { line ->
                                            Text("• $line", fontSize = 11.5.sp, color = Color(0xFFE2E8F0))
                                        }
                                    }
                                    if (app?.hasUpdate == true) {
                                        Spacer(Modifier.height(4.dp))
                                        Button(
                                            onClick = {
                                                showUpdatesDialog = false
                                                runAsync("Обновление ColorOS Globalizer до v${app.remoteVersionName}") { logFn ->
                                                    UpdateManager.installAppUpdate(app, logFn)
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text("Обновить приложение до v${app.remoteVersionName}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }

                            val rp = u.rootPatch
                            if (rp != null && rp.installed) {
                                Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF1E2433), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            "RootPatch: ${rp.installedVersion.ifBlank { "?" }} → ${rp.remoteVersion}" +
                                                if (rp.hasUpdate) " (обновление!)" else " (актуален)",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.5.sp,
                                            color = if (rp.hasUpdate) Color(0xFFFBBF24) else Color.White,
                                        )
                                        if (rp.changelog.isNotBlank()) {
                                            Text(rp.changelog, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                                        }
                                        if (rp.hasUpdate) {
                                            Button(
                                                onClick = {
                                                    showUpdatesDialog = false
                                                    runAsync("Обновление RootPatch до ${rp.remoteVersion}") { logFn ->
                                                        UpdateManager.installPatchUpdate(rp, logFn)
                                                        checkUpdates(manual = false)
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD97706)),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) { Text("Обновить RootPatch до ${rp.remoteVersion}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                                        }
                                    }
                                }
                            }

                            if (u.patchUpdates.isNotEmpty()) {
                                Text("Обновления установленных патчей (${u.patchUpdates.size}):", fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = Color(0xFFFBBF24))
                                u.patchUpdates.forEach { p ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF1E2433), modifier = Modifier.fillMaxWidth()) {
                                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("${p.title}: ${p.installedVersion.ifBlank { "?" }} → ${p.remoteVersion}", fontWeight = FontWeight.Bold, fontSize = 12.5.sp, color = Color.White)
                                            if (p.changelog.isNotBlank()) Text(p.changelog, fontSize = 11.sp, color = Color(0xFFCBD5E1))
                                            Button(
                                                onClick = {
                                                    showUpdatesDialog = false
                                                    runAsync("Обновление ${p.title} до ${p.remoteVersion}") { logFn ->
                                                        UpdateManager.installPatchUpdate(p, logFn)
                                                        checkUpdates(manual = false)
                                                    }
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                            ) { Text("Обновить ${p.title}", fontSize = 12.sp) }
                                        }
                                    }
                                }
                            }

                            val allPatchUpds = buildList {
                                if (rp?.hasUpdate == true) add(rp)
                                addAll(u.patchUpdates)
                            }
                            if (allPatchUpds.size >= 2) {
                                Button(
                                    onClick = {
                                        showUpdatesDialog = false
                                        runAsync("Обновление всех патчей (${allPatchUpds.size})") { logFn ->
                                            allPatchUpds.forEach { UpdateManager.installPatchUpdate(it, logFn) }
                                            checkUpdates(manual = false)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text("Обновить все патчи сразу (${allPatchUpds.size})", fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { checkUpdates(manual = true) }) {
                        Text(if (checkingUpdates) "Проверка..." else "Проверить снова", color = Color(0xFF38BDF8))
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showUpdatesDialog = false
                        UpdateManager.markWhatsNewSeen(context)
                        showWhatsNewBanner = false
                    }) { Text("Закрыть") }
                },
            )
        }
        if (showRebootDialog) {
            AlertDialog(
                onDismissRequest = { showRebootDialog = false },
                containerColor = Color(0xFF151821),
                title = { Text("Перезагрузка устройства", color = Color.White, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Безопасная мягкая перезагрузка (ksud soft-reboot) перезапускает Android (Zygote + SystemUI + PackageManager) за ~5 сек с сохранением Zygisk Next / Vector и зачисткой дублей демонов — применяет bind-mount патчи, Wear OS, 5G SA, LSPosed-модули и Overlay.",
                            fontSize = 12.5.sp,
                            color = Color(0xFF94A3B8)
                        )
                        Button(
                            onClick = {
                                showRebootDialog = false
                                runAsync("Мягкая перезагрузка") { GlobalizerEngine.rebootDevice("soft", it) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B), contentColor = Color(0xFF111827)),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("⚡ Мягкая перезагрузка (Soft Reboot)", fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = {
                                showRebootDialog = false
                                runAsync("Полная перезагрузка") { GlobalizerEngine.rebootDevice("full", it) }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("🔁 Полная перезагрузка (Reboot)", color = Color.White) }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showRebootDialog = false }) { Text("Отмена") }
                }
            )
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(label, fontSize = 11.sp, color = Color(0xFF94A3B8))
        }
    }
}

@Composable
private fun StatusPill(text: String, active: Boolean) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (active) Color(0xFF14532D) else Color(0xFF1E293B),
    ) {
        Text(
            text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            fontSize = 10.5.sp,
            color = if (active) Color(0xFF86EFAC) else Color(0xFF94A3B8),
        )
    }
}

@Composable
private fun PresetCard(title: String, desc: String, btnText: String, btnColor: Color, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(desc, fontSize = 12.sp, color = Color(0xFF94A3B8))
            Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = btnColor)) {
                Text(btnText, color = Color.White, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, fontSize = 12.5.sp, color = Color(0xFFE2E8F0))
    }
}
