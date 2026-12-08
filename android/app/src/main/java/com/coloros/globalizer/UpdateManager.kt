package com.coloros.globalizer

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdateInfo(
    val remoteVersionName: String,
    val remoteVersionCode: Int,
    val localVersionName: String,
    val localVersionCode: Int,
    val hasUpdate: Boolean,
    val apkName: String,
    val apkUrl: String,
    val releaseUrl: String,
    val changelog: List<String>,
)

data class PatchUpdateInfo(
    val title: String,
    val file: String,
    val kind: String, // apk | zip
    val target: String,
    val installed: Boolean,
    val installedVersion: String,
    val installedCode: Int,
    val remoteVersion: String,
    val remoteCode: Int,
    val hasUpdate: Boolean,
    val url: String,
    val changelog: String,
)

data class UpdateCheckResult(
    val ok: Boolean,
    val updatedAt: String = "",
    val app: AppUpdateInfo? = null,
    val rootPatch: PatchUpdateInfo? = null,
    val patchUpdates: List<PatchUpdateInfo> = emptyList(),
    val allPatches: List<PatchUpdateInfo> = emptyList(),
    val error: String? = null,
) {
    val totalUpdatesCount: Int
        get() = (if (app?.hasUpdate == true) 1 else 0) +
            (if (rootPatch?.hasUpdate == true) 1 else 0) +
            patchUpdates.size

    val signature: String
        get() = buildString {
            if (app?.hasUpdate == true) append("app:${app.remoteVersionCode}|")
            if (rootPatch?.hasUpdate == true) append("rp:${rootPatch.remoteCode}:${rootPatch.remoteVersion}|")
            patchUpdates.sortedBy { it.target }.forEach {
                append("${it.target}:${it.remoteCode}:${it.remoteVersion}|")
            }
        }
}

object UpdateManager {
    private val MANIFEST_URLS = listOf(
        "https://tsifrokayf.github.io/ColorOS-Globalizer/updates.json",
        "https://raw.githubusercontent.com/Tsifrokayf/ColorOS-Globalizer/main/docs/updates.json",
    )
    private const val PREFS_NAME = "cg_updater_prefs"
    private const val CHANNEL_ID = "cg_updates"
    private const val NOTIF_ID = 7101
    const val EXTRA_OPEN_UPDATES = "open_updates"

    fun getLocalAppVersion(context: Context): Pair<String, Int> {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
            (pi.versionName ?: "1.2.0") to code
        } catch (_: Exception) {
            "1.2.0" to 120
        }
    }

    private fun fetchManifestJson(): JSONObject {
        val bust = System.currentTimeMillis() / 60000L
        var lastErr = "Сеть недоступна"
        for (base in MANIFEST_URLS) {
            try {
                val conn = URL("$base?t=$bust").openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                conn.readTimeout = 12000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "ColorOS-Globalizer-Android")
                conn.setRequestProperty("Cache-Control", "no-cache")
                if (conn.responseCode in 200..299) {
                    val txt = conn.inputStream.bufferedReader().readText()
                    return JSONObject(txt)
                }
                lastErr = "HTTP ${conn.responseCode}"
            } catch (e: Exception) {
                lastErr = e.message ?: "Ошибка сети"
            }
        }
        throw IllegalStateException("Не удалось загрузить updates.json ($lastErr)")
    }

    private fun readInstalledModulesVersions(): Map<String, Pair<String, Int>> {
        val cmd = """
            for d in /data/adb/modules/* /data/adb/modules_update/*; do
              [ -d "${'$'}d" ] || continue
              [ -f "${'$'}d/remove" ] && continue
              [ -f "${'$'}d/disable" ] && continue
              [ -f "${'$'}d/module.prop" ] || continue
              ID=${'$'}(basename "${'$'}d")
              VER=${'$'}(grep '^version=' "${'$'}d/module.prop" 2>/dev/null | head -n1 | cut -d= -f2-)
              VC=${'$'}(grep '^versionCode=' "${'$'}d/module.prop" 2>/dev/null | head -n1 | cut -d= -f2-)
              echo "${'$'}ID|${'$'}VER|${'$'}VC"
            done 2>/dev/null || true
        """.trimIndent()
        val out = GlobalizerEngine.su(cmd).output
        val map = mutableMapOf<String, Pair<String, Int>>()
        for (line in out.lines()) {
            val parts = line.split("|")
            if (parts.size < 3) continue
            val id = parts[0].trim()
            if (id.isBlank()) continue
            val ver = parts[1].trim()
            val code = parts[2].trim().toIntOrNull() ?: 0
            val existing = map[id]
            if (existing == null || code >= existing.second) {
                map[id] = ver to code
            }
        }
        return map
    }

    private fun getInstalledApkVersion(context: Context, pkg: String): Pair<String, Int>? {
        return try {
            val pi = context.packageManager.getPackageInfo(pkg, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
            (pi.versionName ?: "") to code
        } catch (_: Exception) {
            null
        }
    }

    private fun isNewer(instCode: Int, instVer: String, remCode: Int, remVer: String): Boolean {
        if (remCode > 0 && instCode > 0) return remCode > instCode
        if (remCode > 0 && instCode <= 0) return true
        if (remVer.isNotBlank() && instVer.isNotBlank()) {
            return remVer.trim().removePrefix("v") != instVer.trim().removePrefix("v")
        }
        return false
    }

    private fun checkForUpdatesViaRust(context: Context): UpdateCheckResult? {
        if (!RustBridge.isLoaded) return null
        return runCatching {
            val (localVer, localCode) = getLocalAppVersion(context)
            val modsRaw = GlobalizerEngine.su(RustBridge.readModulesVersionsCmd()).output
            val apkVersObj = JSONObject()
            val pkgsToQuery = buildSet {
                add(context.packageName)
                add("com.kostubet.globalizer")
                GlobalizerEngine.BUNDLED_TARGETS.values.forEach { (kind, id) ->
                    if (kind != "zip" && id.isNotBlank()) add(id)
                }
            }
            for (pkg in pkgsToQuery) {
                getInstalledApkVersion(context, pkg)?.let { (v, c) ->
                    apkVersObj.put(pkg, JSONArray().put(v).put(c))
                }
            }
            val rawJson = RustBridge.nativeCheckUpdatesJson(
                localVer,
                localCode,
                apkVersObj.toString(),
                modsRaw,
            )
            val root = JSONObject(rawJson)
            if (!root.optBoolean("ok", false)) {
                return UpdateCheckResult(ok = false, error = root.optString("error", "Ошибка Rust updater"))
            }
            fun parsePatch(o: JSONObject): PatchUpdateInfo = PatchUpdateInfo(
                title = o.optString("title"),
                file = o.optString("file"),
                kind = o.optString("kind", "apk"),
                target = o.optString("target"),
                installed = o.optBoolean("installed"),
                installedVersion = o.optString("installed_version"),
                installedCode = o.optInt("installed_code"),
                remoteVersion = o.optString("remote_version"),
                remoteCode = o.optInt("remote_code"),
                hasUpdate = o.optBoolean("has_update"),
                url = o.optString("url"),
                changelog = o.optString("changelog"),
            )
            val appInfo = root.optJSONObject("app")?.let { a ->
                val clArr = a.optJSONArray("changelog") ?: JSONArray()
                val cl = buildList { for (i in 0 until clArr.length()) add(clArr.optString(i)) }
                AppUpdateInfo(
                    remoteVersionName = a.optString("remote_version"),
                    remoteVersionCode = a.optInt("remote_code"),
                    localVersionName = localVer,
                    localVersionCode = localCode,
                    hasUpdate = a.optBoolean("has_update"),
                    apkName = a.optString("apk_name"),
                    apkUrl = a.optString("apk_url"),
                    releaseUrl = a.optString("release_url"),
                    changelog = cl,
                )
            }
            val rpInfo = root.optJSONObject("root_patch")?.let { parsePatch(it) }
            val updArr = root.optJSONArray("patch_updates") ?: JSONArray()
            val patchUpdates = buildList {
                for (i in 0 until updArr.length()) updArr.optJSONObject(i)?.let { add(parsePatch(it)) }
            }
            val allArr = root.optJSONArray("all_patches") ?: JSONArray()
            val allPatches = buildList {
                for (i in 0 until allArr.length()) allArr.optJSONObject(i)?.let { add(parsePatch(it)) }
            }
            UpdateCheckResult(
                ok = true,
                updatedAt = root.optString("updated_at"),
                app = appInfo,
                rootPatch = rpInfo,
                patchUpdates = patchUpdates,
                allPatches = allPatches,
            )
        }.getOrNull()
    }

    fun checkForUpdates(context: Context): UpdateCheckResult {
        checkForUpdatesViaRust(context)?.let { if (it.ok) return it }
        return try {
            val root = fetchManifestJson()
            val updatedAt = root.optString("updated_at")
            val (localVer, localCode) = getLocalAppVersion(context)

            val appObj = root.optJSONObject("app")
            val appInfo = appObj?.let { a ->
                val remCode = a.optInt("versionCode", 0)
                val remVer = a.optString("versionName", "")
                val clArr = a.optJSONArray("changelog") ?: JSONArray()
                val cl = buildList { for (i in 0 until clArr.length()) add(clArr.optString(i)) }
                AppUpdateInfo(
                    remoteVersionName = remVer,
                    remoteVersionCode = remCode,
                    localVersionName = localVer,
                    localVersionCode = localCode,
                    hasUpdate = isNewer(localCode, localVer, remCode, remVer),
                    apkName = a.optString("apk_name", "ColorOS-Globalizer-$remVer.apk"),
                    apkUrl = a.optString("apk_url"),
                    releaseUrl = a.optString("release_url"),
                    changelog = cl,
                )
            }

            val mods = readInstalledModulesVersions()

            val rpObj = root.optJSONObject("root_patch")
            val rpInfo = rpObj?.let { rp ->
                val id = rp.optString("id", "coloros_globalizer_patch")
                val inst = mods[id]
                val remVer = rp.optString("version", "")
                val remCode = rp.optInt("versionCode", 0)
                PatchUpdateInfo(
                    title = rp.optString("name", "ColorOS Globalizer Root Patch"),
                    file = rp.optString("zip_name", "ColorOS-Globalizer-RootPatch.zip"),
                    kind = "zip",
                    target = id,
                    installed = inst != null,
                    installedVersion = inst?.first ?: "",
                    installedCode = inst?.second ?: 0,
                    remoteVersion = remVer,
                    remoteCode = remCode,
                    hasUpdate = inst != null && isNewer(inst.second, inst.first, remCode, remVer),
                    url = rp.optString("zip_url"),
                    changelog = rp.optString("changelog"),
                )
            }

            val patchesArr = root.optJSONArray("patches") ?: JSONArray()
            val allPatches = mutableListOf<PatchUpdateInfo>()
            val outdated = mutableListOf<PatchUpdateInfo>()
            for (i in 0 until patchesArr.length()) {
                val o = patchesArr.optJSONObject(i) ?: continue
                val kind = o.optString("kind", "apk")
                val target = o.optString("target")
                val remVer = o.optString("version")
                val remCode = o.optInt("versionCode", 0)
                val inst: Pair<String, Int>? = if (kind == "zip") mods[target] else getInstalledApkVersion(context, target)
                val hasUpd = inst != null && isNewer(inst.second, inst.first, remCode, remVer)
                val item = PatchUpdateInfo(
                    title = o.optString("title", o.optString("file")),
                    file = o.optString("file"),
                    kind = kind,
                    target = target,
                    installed = inst != null,
                    installedVersion = inst?.first ?: "",
                    installedCode = inst?.second ?: 0,
                    remoteVersion = remVer,
                    remoteCode = remCode,
                    hasUpdate = hasUpd,
                    url = o.optString("url"),
                    changelog = o.optString("changelog"),
                )
                allPatches.add(item)
                if (hasUpd) outdated.add(item)
            }

            UpdateCheckResult(
                ok = true,
                updatedAt = updatedAt,
                app = appInfo,
                rootPatch = rpInfo,
                patchUpdates = outdated,
                allPatches = allPatches,
            )
        } catch (e: Exception) {
            UpdateCheckResult(ok = false, error = e.message ?: "Ошибка проверки обновлений")
        }
    }

    fun shouldShowWhatsNew(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val (_, localCode) = getLocalAppVersion(context)
        val seen = prefs.getInt("last_seen_app_code", 0)
        return seen in 1 until localCode
    }

    fun markWhatsNewSeen(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val (_, localCode) = getLocalAppVersion(context)
        prefs.edit().putInt("last_seen_app_code", localCode).apply()
    }

    fun ensureSeenInitialized(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains("last_seen_app_code")) {
            val (_, localCode) = getLocalAppVersion(context)
            prefs.edit().putInt("last_seen_app_code", localCode).apply()
        }
    }

    fun notifyIfNewUpdates(context: Context, result: UpdateCheckResult, force: Boolean = false) {
        if (!result.ok || result.totalUpdatesCount <= 0) return
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sig = result.signature
        if (!force && prefs.getString("last_notified_sig", "") == sig) return

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Обновления ColorOS Globalizer и патчей",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Уведомления о новых версиях приложения, RootPatch и встроенных модулей"
            }
            nm.createNotificationChannel(ch)
        }

        val lines = mutableListOf<String>()
        result.app?.takeIf { it.hasUpdate }?.let {
            lines.add("• Приложение: ${it.localVersionName} → ${it.remoteVersionName}")
            it.changelog.firstOrNull()?.let { c -> lines.add("  $c") }
        }
        result.rootPatch?.takeIf { it.hasUpdate }?.let {
            lines.add("• RootPatch: ${it.installedVersion.ifBlank { "old" }} → ${it.remoteVersion}")
            if (it.changelog.isNotBlank()) lines.add("  ${it.changelog}")
        }
        result.patchUpdates.forEach { p ->
            lines.add("• ${p.title}: ${p.installedVersion.ifBlank { "?" }} → ${p.remoteVersion}")
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATES, true)
        }
        val pi = PendingIntent.getActivity(
            context,
            101,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = if (result.totalUpdatesCount == 1) {
            "Доступно обновление ColorOS Globalizer"
        } else {
            "Доступно обновлений: ${result.totalUpdatesCount}"
        }
        val summary = lines.firstOrNull() ?: "Нажмите, чтобы посмотреть список изменений"
        val bigText = lines.joinToString("\n")

        val builder = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        val notif = builder
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(Notification.BigTextStyle().bigText(bigText))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()

        nm.notify(NOTIF_ID, notif)
        prefs.edit().putString("last_notified_sig", sig).apply()
    }

    private fun downloadUrlToFile(urlStr: String, dest: File, onLog: (String) -> Unit): Boolean {
        if (RustBridge.isLoaded) {
            val r = RustBridge.nativeDownloadFile(urlStr, dest.absolutePath, 150)
            if (r.startsWith("OK:")) return dest.length() > 100L
            onLog("Rust downloader fallback: ${r.removePrefix("ERR:")}")
        }
        return try {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 20000
            conn.readTimeout = 120000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "ColorOS-Globalizer-Updater/1.2")
            if (conn.responseCode !in 200..299) {
                onLog("Ошибка скачивания (HTTP ${conn.responseCode}): $urlStr")
                return false
            }
            conn.inputStream.use { inp -> FileOutputStream(dest).use { out -> inp.copyTo(out) } }
            dest.length() > 100L
        } catch (e: Exception) {
            onLog("Ошибка сети: ${e.message}")
            false
        }
    }

    fun installAppUpdate(app: AppUpdateInfo, onLog: (String) -> Unit): Boolean {
        onLog("Скачиваю ${app.apkName} (${app.remoteVersionName})...")
        val tmp = File.createTempFile("cg_self_upd_", ".apk")
        return try {
            if (!downloadUrlToFile(app.apkUrl, tmp, onLog)) return false
            val devTmp = "/data/local/tmp/cg_self_update.apk"
            onLog("Устанавливаю обновление ColorOS Globalizer ${app.remoteVersionName}...")
            val r = GlobalizerEngine.su("cp -f '${tmp.absolutePath}' '$devTmp' && pm install -r -g '$devTmp'; RC=${'$'}?; rm -f '$devTmp'; exit ${'$'}RC")
            onLog(r.output.ifBlank { if (r.code == 0) "Обновлено!" else "Ошибка установки (rc=${r.code})" })
            r.code == 0
        } finally {
            tmp.delete()
        }
    }

    fun installPatchUpdate(patch: PatchUpdateInfo, onLog: (String) -> Unit): Boolean {
        onLog("Скачиваю ${patch.title} (${patch.remoteVersion})...")
        val ext = if (patch.kind == "zip") ".zip" else ".apk"
        val tmp = File.createTempFile("cg_patch_upd_", ext)
        return try {
            if (!downloadUrlToFile(patch.url, tmp, onLog)) return false
            if (patch.kind == "zip") {
                val dst = "/sdcard/Download/${patch.file}"
                GlobalizerEngine.su("mkdir -p '${GlobalizerEngine.BUNDLED_DIR}' && cp -f '${tmp.absolutePath}' '${GlobalizerEngine.BUNDLED_DIR}/${patch.file}' && cp -f '${tmp.absolutePath}' '$dst'")
                val installer = when {
                    GlobalizerEngine.su("[ -x /data/adb/ksud ] && echo OK").output.isNotBlank() -> "/data/adb/ksud module install '$dst'"
                    GlobalizerEngine.su("[ -x /data/adb/ksu/bin/ksud ] && echo OK").output.isNotBlank() -> "/data/adb/ksu/bin/ksud module install '$dst'"
                    GlobalizerEngine.su("command -v magisk && echo OK").output.isNotBlank() -> "magisk --install-module '$dst'"
                    GlobalizerEngine.su("[ -x /data/adb/apd ] && echo OK").output.isNotBlank() -> "/data/adb/apd module install '$dst'"
                    else -> null
                }
                if (installer == null) {
                    onLog("Модуль сохранён в $dst — установите через KernelSU-Next / Magisk.")
                    return true
                }
                val r = GlobalizerEngine.su(installer)
                onLog(r.output.ifBlank { "Модуль установлен!" })
                if (r.code == 0 && patch.target == "coloros_globalizer_patch") {
                    GlobalizerEngine.su("if [ -f /data/adb/modules_update/coloros_globalizer_patch/apply.sh ]; then sh /data/adb/modules_update/coloros_globalizer_patch/apply.sh; elif [ -f /data/adb/modules/coloros_globalizer_patch/apply.sh ]; then sh /data/adb/modules/coloros_globalizer_patch/apply.sh; fi; am force-stop com.android.launcher")
                    onLog("✓ RootPatch ${patch.remoteVersion} применён на лету! Выполните мягкий ребут для полного обновления.")
                }
                r.code == 0
            } else {
                val devTmp = "/data/local/tmp/cg_patch_inst.apk"
                GlobalizerEngine.su("mkdir -p '${GlobalizerEngine.BUNDLED_DIR}' && cp -f '${tmp.absolutePath}' '${GlobalizerEngine.BUNDLED_DIR}/${patch.file}'")
                val r = GlobalizerEngine.su("cp -f '${tmp.absolutePath}' '$devTmp' && pm install -r -g '$devTmp'; RC=${'$'}?; rm -f '$devTmp'; exit ${'$'}RC")
                onLog("${patch.title}: ${r.output.ifBlank { if (r.code == 0) "Success" else "Ошибка" }}")
                if (r.code == 0 && patch.target == "dev.dunno.emula") {
                    GlobalizerEngine.su(RustBridge.emulaPostInstallCmd())
                    onLog("✓ Emula настроена: выданы WRITE_SECURE_SETTINGS, уведомления и Doze whitelist.")
                }
                r.code == 0
            }
        } finally {
            tmp.delete()
        }
    }
}
