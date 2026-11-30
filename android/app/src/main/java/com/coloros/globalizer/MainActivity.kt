package com.coloros.globalizer

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFFE11D48),
                    secondary = Color(0xFF22C55E),
                    background = Color(0xFF0D0F14),
                    surface = Color(0xFF151821),
                    surfaceVariant = Color(0xFF1D2230),
                )
            ) {
                GlobalizerApp()
            }
        }
    }
}

@Composable
fun GlobalizerApp() {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var rootOk by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(listOf("Готов к работе. Хранилище: /sdcard/ColorOS-Globalizer/")) }
    var pack by remember { mutableStateOf<List<GlobalApkItem>>(emptyList()) }
    var selectedApks by remember { mutableStateOf<Set<String>>(emptySet()) }
    var search by remember { mutableStateOf("") }
    var disableCn by remember { mutableStateOf(true) }
    var githubMirror by remember { mutableStateOf(GlobalizerEngine.DEFAULT_GITHUB_MIRROR) }
    var snapshots by remember { mutableStateOf<List<SnapshotSummary>>(emptyList()) }
    var changedParams by remember { mutableStateOf<List<ChangedParam>>(emptyList()) }
    var lastSync by remember { mutableStateOf("...") }

    var rpGms by remember { mutableStateOf(true) }
    var rpDiscover by remember { mutableStateOf(true) }
    var rpDoze by remember { mutableStateOf(true) }
    var rpFeatures by remember { mutableStateOf(true) }
    var rpDesktop by remember { mutableStateOf(true) }
    var rpCarrier by remember { mutableStateOf(false) }

    fun addLog(msg: String) {
        logs = (logs + msg).takeLast(120)
    }

    fun reload() {
        scope.launch(Dispatchers.IO) {
            val r = GlobalizerEngine.hasRoot()
            val p = GlobalizerEngine.loadGlobalPack()
            val (snaps, ch) = GlobalizerEngine.loadSnapshots()
            val sync = GlobalizerEngine.readLastSyncTime()
            withContext(Dispatchers.Main) {
                rootOk = r
                pack = p
                snapshots = snaps
                changedParams = ch
                lastSync = sync
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    fun runAsync(title: String, block: suspend ((String) -> Unit) -> Unit) {
        if (busy) return
        busy = true
        addLog("▶ $title")
        scope.launch(Dispatchers.IO) {
            block { line -> scope.launch(Dispatchers.Main) { addLog(line) } }
            withContext(Dispatchers.Main) { busy = false }
            reload()
        }
    }

    val tabs = listOf("Профили", "Global APK", "Root-патчи", "Бэкапы")

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column {
                        Text("ColorOS Globalizer", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Text(GlobalizerEngine.deviceLabel(), fontSize = 12.sp, color = Color(0xFF94A3B8))
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (rootOk) Color(0xFF14532D) else Color(0xFF7F1D1D),
                    ) {
                        Text(
                            if (rootOk) "Root OK" else "Нет Root",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            fontSize = 12.sp,
                            color = Color.White,
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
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
                .padding(12.dp)
        ) {
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
            }
            Box(modifier = Modifier.weight(1f)) { when (tab) {
                0 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        PresetCard(
                            title = "Полная замена CN → Global APK в 1 клик",
                            desc = "Ставит проверенный набор родных Global ColorOS 17 приложений (Календарь, Погода, Часы, Заметки, Файлы, Боковая панель, Поиск и др.) + автоматически собирает Root Overlay ZIP при конфликте подписи.",
                            btnText = "Заменить CN → Global",
                            btnColor = Color(0xFF16A34A),
                            onClick = { runAsync("Замена CN → Global") { GlobalizerEngine.runPreset("global_apps_full", githubMirror, it) } }
                        )
                    }
                    item {
                        PresetCard(
                            title = "Сбалансированная глобализация",
                            desc = "Отключает проверку APK, Breeno на кнопке питания, рекламу ColorOS, включает GMS и поиск по точкам.",
                            btnText = "Применить профиль",
                            btnColor = Color(0xFFE11D48),
                            onClick = { runAsync("Сбалансированный профиль") { GlobalizerEngine.runPreset("balanced", githubMirror, it) } }
                        )
                    }
                    item {
                        PresetCard(
                            title = "Массово: Уведомления + Батарея (Doze)",
                            desc = "Включает POST_NOTIFICATIONS, AppOps и белый список Doze для всех пользовательских приложений сразу.",
                            btnText = "Включить всем сразу",
                            btnColor = Color(0xFF0284C7),
                            onClick = { runAsync("Массовые уведомления и Doze") { GlobalizerEngine.runPreset("notify_all", githubMirror, it) } }
                        )
                    }
                    item {
                        PresetCard(
                            title = "Разблокировка загрузчика (Deep Testing + Аккаунт)",
                            desc = "Восстанавливает все CN-сервисы HeyTap/OPPO/OTA и доустанавливает DeepTesting.apk из /sdcard/ColorOS-Globalizer/bundled_apks/.",
                            btnText = "Подготовить Deep Testing",
                            btnColor = Color(0xFF2563EB),
                            onClick = { runAsync("Подготовка к разблокировке") { GlobalizerEngine.runPreset("unlock_prep", githubMirror, it) } }
                        )
                    }
                }
                1 -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                    OutlinedTextField(
                        value = search,
                        onValueChange = { search = it },
                        label = { Text("Поиск среди ${pack.size} Global APK...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = githubMirror,
                        onValueChange = { githubMirror = it },
                        label = { Text("GitHub Releases зеркало (если APK нет локально)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Checkbox(checked = disableCn, onCheckedChange = { disableCn = it })
                        Text("Отключать CN-аналог", fontSize = 12.sp, color = Color(0xFFCBD5E1))
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            selectedApks = pack.filter { it.pkg in GlobalizerEngine.RECOMMENDED_GLOBAL_PKGS }.map { it.file }.toSet()
                        }) { Text("Рекоменд.", fontSize = 12.sp) }
                        TextButton(onClick = { selectedApks = emptySet() }) { Text("Сброс", fontSize = 12.sp) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val chosen = pack.filter { it.file in selectedApks }
                                if (chosen.isEmpty()) addLog("Выберите хотя бы один APK")
                                else runAsync("Установка ${chosen.size} Global APK") { log ->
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
                                if (chosen.isEmpty()) addLog("Выберите хотя бы один APK")
                                else runAsync("Сборка Root Overlay ZIP") { log ->
                                    GlobalizerEngine.buildAndInstallOverlayZip(chosen, log)
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("Root Overlay ZIP", fontSize = 12.sp) }
                    }
                    val filtered = remember(pack, search) {
                        val q = search.trim().lowercase()
                        if (q.isBlank()) pack else pack.filter {
                            it.title.lowercase().contains(q) || it.pkg.lowercase().contains(q) || it.file.lowercase().contains(q)
                        }
                    }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                        items(filtered, key = { it.file }) { item ->
                            val checked = item.file in selectedApks
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedApks = if (checked) selectedApks - item.file else selectedApks + item.file
                                }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(10.dp)) {
                                    Checkbox(checked = checked, onCheckedChange = {
                                        selectedApks = if (it) selectedApks + item.file else selectedApks - item.file
                                    })
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                        Text("${item.pkg} · ${item.sizeMb} MB · ${if (item.existsLocally) "На телефоне" else "GitHub"}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                    }
                                }
                            }
                        }
                    }
                }
                2 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Конструктор Root-модуля (KernelSU / Magisk)", fontWeight = FontWeight.Bold, color = Color.White)
                                CheckRow("Полный Global GMS Unlock", rpGms) { rpGms = it }
                                CheckRow("Google Discover (REGION_NAME=IN)", rpDiscover) { rpDiscover = it }
                                CheckRow("Global ColorOS 17 Doze Whitelist", rpDoze) { rpDoze = it }
                                CheckRow("Global ColorOS 17 App Features (5G SA)", rpFeatures) { rpFeatures = it }
                                CheckRow("Extended Desktop Mode", rpDesktop) { rpDesktop = it }
                                CheckRow("VoLTE / VoWiFi Carrier Props", rpCarrier) { rpCarrier = it }
                                Spacer(Modifier.height(6.dp))
                                Button(
                                    onClick = {
                                        runAsync("Сборка и установка Root-патча") { log ->
                                            GlobalizerEngine.buildAndInstallRootPatch(rpGms, rpDiscover, rpDoze, rpFeatures, rpDesktop, rpCarrier, log)
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("Собрать и установить Root-патч") }
                            }
                        }
                    }
                }
                3 -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text("Синхронизация ПК ↔ Телефон", fontWeight = FontWeight.Bold, color = Color.White)
                                Text("Последняя синхронизация с ПК: $lastSync", fontSize = 12.sp, color = Color(0xFF94A3B8))
                                Text("Снимков: ${snapshots.size} · Изменённых параметров: ${changedParams.size}", fontSize = 12.sp, color = Color(0xFF22C55E))
                            }
                        }
                    }
                    item { Text("Снимки для отката (${snapshots.size})", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 4.dp)) }
                    items(snapshots) { s ->
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${s.id} (${s.source})", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                    Text("${s.createdAt} · действий: ${s.actionsCount}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                                }
                                OutlinedButton(onClick = {
                                    runAsync("Откат ${s.id}") { log -> GlobalizerEngine.rollbackSnapshot(s.filePath, log) }
                                }) { Text("Откатить", fontSize = 12.sp) }
                            }
                        }
                    }
                    item { Text("Изменённые параметры (${changedParams.size})", fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(top = 8.dp)) }
                    items(changedParams.take(60)) { ch ->
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("${ch.target} — ${ch.note}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                Text("${ch.before} → ${ch.after} · ${ch.source}", fontSize = 11.sp, color = Color(0xFF94A3B8))
                            }
                        }
                    }
                }
            } }
            Spacer(Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFF090B0F), modifier = Modifier.fillMaxWidth().height(110.dp)) {
                LazyColumn(modifier = Modifier.padding(8.dp)) {
                    items(logs.reversed()) { line ->
                        Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Color(0xFFCBD5E1))
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetCard(title: String, desc: String, btnText: String, btnColor: Color, onClick: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(desc, fontSize = 12.5.sp, color = Color(0xFF94A3B8))
            Button(onClick = onClick, colors = ButtonDefaults.buttonColors(containerColor = btnColor)) {
                Text(btnText, color = Color.White)
            }
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onChange(!checked) }) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, fontSize = 13.sp, color = Color(0xFFE2E8F0))
    }
}
