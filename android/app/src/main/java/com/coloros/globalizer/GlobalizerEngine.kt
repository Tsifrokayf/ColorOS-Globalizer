package com.coloros.globalizer

import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ShellResult(val code: Int, val output: String)

data class GlobalApkItem(
    val file: String,
    val pkg: String,
    val title: String,
    val sizeMb: Double,
    val category: String,
    val origRelPath: String,
    val devicePath: String,
    val cnPkg: String,
    val existsLocally: Boolean,
)

data class SnapshotSummary(
    val id: String,
    val createdAt: String,
    val source: String,
    val actionsCount: Int,
    val filePath: String,
)

data class ChangedParam(
    val kind: String,
    val target: String,
    val note: String,
    val before: String,
    val after: String,
    val createdAt: String,
    val source: String,
)

object GlobalizerEngine {
    const val BASE_DIR = "/sdcard/ColorOS-Globalizer"
    const val GLOBAL_APKS_DIR = "$BASE_DIR/global_apks"
    const val BUNDLED_DIR = "$BASE_DIR/bundled_apks"
    const val CONFIGS_DIR = "$BASE_DIR/global_configs"
    const val SNAPS_DIR = "$BASE_DIR/snapshots"
    const val SYNC_STATE_FILE = "$BASE_DIR/sync_state.json"
    const val DEFAULT_GITHUB_MIRROR = "https://github.com/OWNER/ColorOS-Globalizer-APKs/releases/download/v17.0.1.203"

    val RECOMMENDED_GLOBAL_PKGS = setOf(
        "com.oplus.calendar",
        "com.coloros.weather2",
        "com.coloros.weather.service",
        "com.coloros.alarmclock",
        "com.coloros.calculator",
        "com.coloros.note",
        "com.coloros.filemanager",
        "com.coloros.soundrecorder",
        "com.coloros.compass2",
        "com.coloros.smartsidebar",
        "com.oppo.quicksearchbox",
        "com.coloros.assistantscreen",
        "com.heytap.browser",
        "com.oplus.translator",
        "com.oplus.ocrscanner",
    )

    val UNLOCK_SERVICES = listOf(
        "com.oplus.account" to "Аккаунт Oplus/HeyTap",
        "com.heytap.usercenter" to "HeyTap User Center",
        "com.heytap.vip" to "HeyTap VIP",
        "com.heytap.mcs" to "HeyTap Push (MCS)",
        "com.oplus.ota" to "Системное обновление (OTA)",
        "com.oplus.romupdate" to "ROM Update",
        "com.oplus.sau" to "SAU Service",
        "com.oplus.sauhelper" to "SAU Helper",
        "com.coloros.deeptesting" to "Deep Testing",
    )

    fun su(cmd: String): ShellResult {
        return try {
            val p = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            val out = p.inputStream.bufferedReader().readText().trim()
            val rc = p.waitFor()
            ShellResult(rc, out)
        } catch (e: Exception) {
            ShellResult(-1, e.message ?: "su error")
        }
    }

    fun hasRoot(): Boolean = su("id").output.contains("uid=0")

    fun deviceLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"

    fun loadGlobalPack(): List<GlobalApkItem> {
        val res = su("cat '$GLOBAL_APKS_DIR/index.json' 2>/dev/null")
        if (res.code != 0 || res.output.isBlank()) return emptyList()
        val localFiles = su("ls -1 '$GLOBAL_APKS_DIR' 2>/dev/null").output.lines().toSet()
        return try {
            val arr = JSONArray(res.output)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val f = o.optString("file")
                    add(
                        GlobalApkItem(
                            file = f,
                            pkg = o.optString("package"),
                            title = o.optString("title", f),
                            sizeMb = o.optDouble("size_mb", 0.0),
                            category = o.optString("category", "other"),
                            origRelPath = o.optString("orig_rel_path"),
                            devicePath = o.optString("device_path", "$GLOBAL_APKS_DIR/$f"),
                            cnPkg = o.optString("cn_pkg"),
                            existsLocally = localFiles.contains(f),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun downloadApkFromMirror(item: GlobalApkItem, baseUrl: String, onLog: (String) -> Unit): Boolean {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) {
            onLog("Не указан URL зеркала GitHub Releases для загрузки ${item.file}")
            return false
        }
        val urlStr = "$cleanBase/${item.file}"
        onLog("Скачиваю ${item.file} с $urlStr...")
        return try {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.instanceFollowRedirects = true
            if (conn.responseCode !in 200..299) {
                onLog("Ошибка загрузки ${item.file}: HTTP ${conn.responseCode}")
                return false
            }
            val tmp = File("/data/local/tmp/cg_dl_${item.file}")
            val localTmp = File.createTempFile("cg_dl_", ".apk")
            conn.inputStream.use { input ->
                FileOutputStream(localTmp).use { out -> input.copyTo(out) }
            }
            su("mkdir -p '$GLOBAL_APKS_DIR' && cp -f '${localTmp.absolutePath}' '${item.devicePath}' && chmod 644 '${item.devicePath}'")
            localTmp.delete()
            tmp.delete()
            onLog("Загружен в ${item.devicePath}")
            true
        } catch (e: Exception) {
            onLog("Ошибка сети при загрузке ${item.file}: ${e.message}")
            false
        }
    }

    fun createSnapshot(): JSONObject {
        val id = "snap_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val created = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        return JSONObject().apply {
            put("id", id)
            put("created_at", created)
            put("source", "android")
            put("device", deviceLabel())
            put("actions", JSONArray())
        }
    }

    fun recordAction(
        snap: JSONObject,
        kind: String,
        target: String,
        before: Map<String, Any>,
        after: Map<String, Any>,
        note: String,
    ) {
        val act = JSONObject().apply {
            put("kind", kind)
            put("target", target)
            put("before", JSONObject(before))
            put("after", JSONObject(after))
            put("note", note)
        }
        snap.getJSONArray("actions").put(act)
        saveSnapshot(snap)
    }

    fun saveSnapshot(snap: JSONObject) {
        if (snap.getJSONArray("actions").length() == 0) return
        val id = snap.getString("id")
        val tmp = File.createTempFile("snap_", ".json")
        tmp.writeText(snap.toString(2))
        su("mkdir -p '$SNAPS_DIR' && cp -f '${tmp.absolutePath}' '$SNAPS_DIR/$id.json'")
        tmp.delete()
    }

    fun loadSnapshots(): Pair<List<SnapshotSummary>, List<ChangedParam>> {
        val listOut = su("ls -1t '$SNAPS_DIR'/snap_*.json 2>/dev/null").output
        if (listOut.isBlank()) return emptyList<SnapshotSummary>() to emptyList()
        val summaries = mutableListOf<SnapshotSummary>()
        val latestMap = linkedMapOf<Pair<String, String>, ChangedParam>()
        for (path in listOut.lines().filter { it.endsWith(".json") }) {
            val raw = su("cat '$path' 2>/dev/null").output
            if (raw.isBlank()) continue
            try {
                val j = JSONObject(raw)
                val id = j.optString("id", File(path).nameWithoutExtension)
                val created = j.optString("created_at")
                val src = j.optString("source", "pc")
                val acts = j.optJSONArray("actions") ?: JSONArray()
                summaries.add(SnapshotSummary(id, created, src, acts.length(), path))
                for (i in 0 until acts.length()) {
                    val a = acts.getJSONObject(i)
                    val k = a.optString("kind")
                    val t = a.optString("target")
                    if (t.isNotBlank() && !latestMap.containsKey(k to t)) {
                        latestMap[k to t] = ChangedParam(
                            kind = k,
                            target = t,
                            note = a.optString("note"),
                            before = a.optJSONObject("before")?.toString() ?: "{}",
                            after = a.optJSONObject("after")?.toString() ?: "{}",
                            createdAt = created,
                            source = src,
                        )
                    }
                }
            } catch (_: Exception) {}
        }
        return summaries to latestMap.values.toList()
    }

    fun readLastSyncTime(): String {
        val raw = su("cat '$SYNC_STATE_FILE' 2>/dev/null").output
        return try {
            JSONObject(raw).optString("last_sync", "Ещё не синхронизировано с ПК")
        } catch (_: Exception) {
            "Ещё не синхронизировано с ПК"
        }
    }

    fun rollbackSnapshot(path: String, onLog: (String) -> Unit) {
        val raw = su("cat '$path' 2>/dev/null").output
        if (raw.isBlank()) {
            onLog("Не удалось прочитать снимок $path")
            return
        }
        val j = JSONObject(raw)
        val acts = j.optJSONArray("actions") ?: JSONArray()
        for (i in acts.length() - 1 downTo 0) {
            val a = acts.getJSONObject(i)
            val kind = a.optString("kind")
            val target = a.optString("target")
            val before = a.optJSONObject("before") ?: JSONObject()
            when (kind) {
                "pkg_disable", "pkg_remove" -> {
                    su("pm install-existing --user 0 '$target' 2>/dev/null; pm enable '$target' 2>/dev/null")
                    onLog("[Откат пакета] Восстановлен $target")
                }
                "pkg_install" -> {
                    su("pm uninstall --user 0 '$target' 2>/dev/null")
                    onLog("[Откат APK] Удалён $target")
                }
                "setting" -> {
                    val parts = target.split(":", limit = 2)
                    if (parts.size == 2) {
                        val oldVal = before.optString("value", "null")
                        if (oldVal == "null" || oldVal.isBlank()) {
                            su("settings delete ${parts[0]} ${parts[1]}")
                        } else {
                            su("settings put ${parts[0]} ${parts[1]} '$oldVal'")
                        }
                        onLog("[Откат настройки] $target <- $oldVal")
                    }
                }
                "battery" -> {
                    su("dumpsys deviceidle whitelist -$target; appops set $target RUN_IN_BACKGROUND default")
                    onLog("[Откат батареи] $target -> default")
                }
                "notify" -> {
                    su("appops set $target POST_NOTIFICATION default")
                    onLog("[Откат уведомлений] $target -> default")
                }
            }
        }
        onLog("Откат снимка ${j.optString("id")} завершён.")
    }

    fun setSetting(ns: String, key: String, value: String, snap: JSONObject, note: String, onLog: (String) -> Unit) {
        val prev = su("settings get $ns $key").output
        su("settings put $ns $key '$value'")
        recordAction(snap, "setting", "$ns:$key", mapOf("value" to prev), mapOf("value" to value), note)
        onLog("$note ($ns/$key = $value)")
    }

    fun installGlobalApk(
        item: GlobalApkItem,
        disableCn: Boolean,
        githubMirror: String,
        snap: JSONObject,
        onLog: (String) -> Unit,
    ): Boolean {
        if (su("[ -f '${item.devicePath}' ] && echo YES").output != "YES") {
            if (!downloadApkFromMirror(item, githubMirror, onLog)) return false
        }
        val tmp = "/data/local/tmp/cg_inst.apk"
        var res = su("cp -f '${item.devicePath}' '$tmp' && pm install -r -g -d '$tmp'; RC=$?; rm -f '$tmp'; exit \$RC")
        if (res.code != 0 && res.output.contains("INSTALL_FAILED_CONFLICTING_PROVIDER") && item.cnPkg.isNotBlank() && disableCn) {
            onLog("Конфликт провайдера с ${item.cnPkg} — удаляю CN-версию для user 0 и повторяю...")
            su("pm uninstall -k --user 0 '${item.cnPkg}'")
            recordAction(snap, "pkg_remove", item.cnPkg, mapOf("installed" to true), mapOf("installed" to false), "Удаление CN-аналога ${item.cnPkg}")
            res = su("cp -f '${item.devicePath}' '$tmp' && pm install -r -g -d '$tmp'; RC=$?; rm -f '$tmp'; exit \$RC")
        }
        if (res.code != 0 || !res.output.lowercase().contains("success")) {
            onLog("Не удалось установить ${item.title} через pm: ${res.output}")
            return false
        }
        recordAction(snap, "pkg_install", item.pkg, mapOf("installed" to false), mapOf("installed" to true, "apk" to item.file), "Установлен ${item.title}")
        onLog("Установлен ${item.title} (${item.pkg})")
        if (disableCn && item.cnPkg.isNotBlank() && item.cnPkg != item.pkg) {
            su("pm disable-user --user 0 '${item.cnPkg}' 2>/dev/null")
            recordAction(snap, "pkg_disable", item.cnPkg, mapOf("enabled" to true), mapOf("enabled" to false), "Отключён CN-аналог ${item.cnPkg}")
        }
        return true
    }

    fun flashModuleZip(zipFile: File, onLog: (String) -> Unit): Boolean {
        val dst = "/sdcard/Download/${zipFile.name}"
        su("cp -f '${zipFile.absolutePath}' '$dst'")
        val installer = when {
            su("command -v ksud || [ -x /data/adb/ksu/bin/ksud ] && echo OK").output.isNotBlank() ->
                "/data/adb/ksu/bin/ksud module install '$dst'"
            su("command -v magisk && echo OK").output.isNotBlank() ->
                "magisk --install-module '$dst'"
            su("command -v apd || [ -x /data/adb/ap/bin/apd ] && echo OK").output.isNotBlank() ->
                "/data/adb/ap/bin/apd module install '$dst'"
            else -> null
        }
        if (installer == null) {
            onLog("Модуль сохранён в $dst — прошейте его вручную в KernelSU / Magisk.")
            return true
        }
        val r = su(installer)
        onLog(r.output)
        return r.code == 0
    }

    fun buildAndInstallOverlayZip(items: List<GlobalApkItem>, onLog: (String) -> Unit): Boolean {
        val outZip = File.createTempFile("ColorOS-Globalizer-GlobalApps", ".zip")
        val applyLines = mutableListOf(
            "#!/system/bin/sh",
            "MODDIR=\"\${0%/*}\"",
            "bind_apk() {",
            "  SRC=\"\$1\"; DST=\"\$2\"; PKG=\"\$3\"; CNPKG=\"\$4\"",
            "  [ -f \"\$SRC\" ] || return 0",
            "  if [ ! -f \"\$DST\" ] && [ -n \"\$PKG\" ]; then",
            "    FOUND=\$(pm path \"\$PKG\" 2>/dev/null | head -n 1 | cut -d: -f2)",
            "    case \"\$FOUND\" in /my_stock/*|/my_product/*|/product/*|/system_ext/*|/system/*) DST=\"\$FOUND\" ;; esac",
            "  fi",
            "  if [ ! -f \"\$DST\" ] && [ -n \"\$CNPKG\" ]; then",
            "    FOUND=\$(pm path \"\$CNPKG\" 2>/dev/null | head -n 1 | cut -d: -f2)",
            "    case \"\$FOUND\" in /my_stock/*|/my_product/*|/product/*|/system_ext/*|/system/*) DST=\"\$FOUND\" ;; esac",
            "  fi",
            "  if [ -f \"\$DST\" ]; then",
            "    chmod 0644 \"\$SRC\"; chown 0:0 \"\$SRC\"; chcon u:object_r:system_file:s0 \"\$SRC\" 2>/dev/null || true",
            "    grep -q \" \$DST \" /proc/1/mounts 2>/dev/null || mount --bind \"\$SRC\" \"\$DST\" 2>/dev/null || true",
            "  fi",
            "}",
        )
        val custLines = mutableListOf(
            "#!/system/bin/sh",
            "ui_print '- Installing ColorOS 17 Global APKs Overlay...'",
            "mkdir -p \$MODPATH/files",
        )
        for (it in items) {
            custLines.add("if [ -f '${it.devicePath}' ]; then cp -f '${it.devicePath}' \"\$MODPATH/files/${it.file}\"; ui_print '  + ${it.file}'; fi")
            val dst = if (it.origRelPath.isNotBlank()) "/${it.origRelPath}" else "/my_stock/app/${it.file}"
            applyLines.add("bind_apk \"\$MODDIR/files/${it.file}\" \"$dst\" \"${it.pkg}\" \"${it.cnPkg}\"")
        }
        custLines.add("chmod 0755 \$MODPATH/apply.sh \$MODPATH/post-fs-data.sh \$MODPATH/service.sh")

        ZipOutputStream(FileOutputStream(outZip)).use { z ->
            fun putStr(name: String, text: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
            putStr(
                "module.prop",
                "id=coloros_global_apks_overlay\nname=ColorOS 17 Global APKs Overlay\nversion=v1.0\nversionCode=100\nauthor=ColorOS Globalizer\ndescription=Systemless Global ColorOS 17 APKs (${items.size} apps)\n"
            )
            putStr("customize.sh", custLines.joinToString("\n") + "\n")
            putStr("apply.sh", applyLines.joinToString("\n") + "\n")
            putStr("post-fs-data.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("service.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("skip_mount", "")
        }
        val ok = flashModuleZip(outZip, onLog)
        outZip.delete()
        if (ok) onLog("Overlay ZIP установлен! Перезагрузите смартфон для применения.")
        return ok
    }

    fun buildAndInstallRootPatch(
        gms: Boolean,
        discover: Boolean,
        globalDoze: Boolean,
        globalFeatures: Boolean,
        desktop: Boolean,
        carrier: Boolean,
        onLog: (String) -> Unit,
    ): Boolean {
        val outZip = File.createTempFile("ColorOS-Globalizer-RootPatch", ".zip")
        val apply = mutableListOf(
            "#!/system/bin/sh",
            "MODDIR=\"\${0%/*}\"",
            "bind_one() { SRC=\"\$1\"; DST=\"\$2\"; [ -f \"\$SRC\" ] && [ -f \"\$DST\" ] || return 0; chmod 0644 \"\$SRC\"; chown 0:0 \"\$SRC\"; chcon u:object_r:system_file:s0 \"\$SRC\" 2>/dev/null || true; grep -q \" \$DST \" /proc/1/mounts 2>/dev/null || mount --bind \"\$SRC\" \"\$DST\" 2>/dev/null || true; }",
        )
        if (gms) {
            apply.add("bind_one \"\$MODDIR/files/oplus_google_cn_gms_features.xml\" \"/my_product/etc/permissions/oplus_google_cn_gms_features.xml\"")
            apply.add("bind_one \"\$MODDIR/files/oplus.feature.control_cn_gms.xml\" \"/my_product/etc/permissions/oplus.feature.control_cn_gms.xml\"")
            apply.add("setprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true")
        }
        if (discover || globalFeatures) {
            apply.add("REG_XML=\"/my_region/etc/extension/com.oplus.app-features.xml\"")
            apply.add("TMP_XML=\"\$MODDIR/files/patched_region_features.xml\"")
            apply.add("if [ -f \"\$REG_XML\" ]; then cp -f \"\$REG_XML\" \"\$TMP_XML\"")
            if (discover) {
                apply.add("  if grep -q 'com.android.launcher.REGION_NAME' \"\$TMP_XML\"; then sed -E 's/(com\\.android\\.launcher\\.REGION_NAME[^>]*args=\"String:)[^\"]*(\")/\\1IN\\2/g' \"\$TMP_XML\" > \"\$TMP_XML.1\" && mv \"\$TMP_XML.1\" \"\$TMP_XML\"; else sed 's|</extend_features>|\t<app_feature name=\"com.android.launcher.REGION_NAME\" args=\"String:IN\"/>\n</extend_features>|' \"\$TMP_XML\" > \"\$TMP_XML.1\" && mv \"\$TMP_XML.1\" \"\$TMP_XML\"; fi")
            }
            if (globalFeatures) {
                apply.add("  if ! grep -q 'enable_non_primary_sa_switch' \"\$TMP_XML\"; then sed 's|</extend_features>|\t<app_feature name=\"com.android.phone.simsettings.enable_non_primary_sa_switch\" args=\"boolean:true\"/>\n</extend_features>|' \"\$TMP_XML\" > \"\$TMP_XML.1\" && mv \"\$TMP_XML.1\" \"\$TMP_XML\"; fi")
            }
            apply.add("  bind_one \"\$TMP_XML\" \"\$REG_XML\"")
            apply.add("fi")
        }
        if (globalDoze) {
            apply.add("if [ -f '$CONFIGS_DIR/global_deviceidle_whitelist.xml' ]; then cp -f '$CONFIGS_DIR/global_deviceidle_whitelist.xml' \"\$MODDIR/files/sys_deviceidle_whitelist.xml\"; fi")
            apply.add("bind_one \"\$MODDIR/files/sys_deviceidle_whitelist.xml\" \"/my_region/etc/battery/sys_deviceidle_whitelist.xml\"")
        }
        if (desktop) {
            apply.add("setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true")
        }
        if (carrier) {
            apply.add("for p in persist.dbg.ims_volte_enable persist.dbg.volte_avail_ovr persist.dbg.wfc_avail_ovr; do setprop \"\$p\" 1 2>/dev/null || true; done")
        }
        ZipOutputStream(FileOutputStream(outZip)).use { z ->
            fun putStr(name: String, text: String) {
                z.putNextEntry(ZipEntry(name))
                z.write(text.toByteArray())
                z.closeEntry()
            }
            putStr("module.prop", "id=coloros_globalizer_patch\nname=ColorOS Globalizer Root Patch\nversion=v1.3\nversionCode=130\nauthor=ColorOS Globalizer\ndescription=ColorOS Globalizer Android Root Patch\n")
            putStr("customize.sh", "#!/system/bin/sh\nmkdir -p \$MODPATH/files\nchmod 0755 \$MODPATH/apply.sh \$MODPATH/post-fs-data.sh \$MODPATH/service.sh\n")
            putStr("apply.sh", apply.joinToString("\n") + "\n")
            putStr("post-fs-data.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("service.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("skip_mount", "")
            putStr("files/oplus_google_cn_gms_features.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<permissions>\n    <feature name=\"com.google.android.feature.GOOGLE_EXPERIENCE\" />\n    <feature name=\"com.google.android.feature.EXCHANGE_6_2\" />\n</permissions>\n")
            putStr("files/oplus.feature.control_cn_gms.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<oplus-config>\n    <oplus-feature name=\"oplus.software.country.cn_gms_restricted\" state=\"0\" />\n</oplus-config>\n")
        }
        val ok = flashModuleZip(outZip, onLog)
        outZip.delete()
        if (ok) {
            su("sh /data/adb/modules_update/coloros_globalizer_patch/apply.sh 2>/dev/null || sh /data/adb/modules/coloros_globalizer_patch/apply.sh 2>/dev/null; am force-stop com.android.launcher")
            onLog("Root-патч установлен и применён!")
        }
        return ok
    }

    fun runPreset(preset: String, githubMirror: String, onLog: (String) -> Unit) {
        val snap = createSnapshot()
        when (preset) {
            "balanced" -> {
                setSetting("global", "package_verifier_enable", "0", snap, "Отключение проверки APK", onLog)
                setSetting("secure", "oplus_app_install_check", "0", snap, "Отключение проверки ColorOS", onLog)
                setSetting("global", "supportIndicatorEntryMenu", "1", snap, "Поиск по точкам на рабочем столе", onLog)
                setSetting("secure", "speech_assist_power_wakeup", "0", snap, "Отключение Breeno на кнопке питания", onLog)
                setSetting("secure", "oplus_gms_enable", "1", snap, "Включение GMS", onLog)
                setSetting("system", "oplus_customize_ad_switch", "0", snap, "Отключение системной рекламы", onLog)
                su("am force-stop com.android.launcher")
                onLog("Сбалансированный профиль применён!")
            }
            "unlock_prep" -> {
                for ((pkg, title) in UNLOCK_SERVICES) {
                    if (pkg == "com.coloros.deeptesting") continue
                    su("pm install-existing --user 0 '$pkg' 2>/dev/null; pm enable '$pkg' 2>/dev/null")
                    onLog("[Сервис] $title ($pkg): восстановлен/активен")
                }
                if (su("[ -f '$BUNDLED_DIR/DeepTesting.apk' ] && echo OK").output == "OK") {
                    val r = su("cp -f '$BUNDLED_DIR/DeepTesting.apk' /data/local/tmp/dt.apk && pm install -r -g /data/local/tmp/dt.apk; rm -f /data/local/tmp/dt.apk")
                    onLog("DeepTesting.apk: ${r.output}")
                }
                onLog("Подготовка к разблокировке загрузчика завершена!")
            }
            "notify_all" -> {
                val pkgs = su("pm list packages -3").output.lines().mapNotNull { it.removePrefix("package:").trim().takeIf { p -> p.isNotBlank() } }
                for (p in pkgs) {
                    su("pm grant $p android.permission.POST_NOTIFICATIONS 2>/dev/null; appops set $p POST_NOTIFICATION allow 2>/dev/null; dumpsys deviceidle whitelist +$p 2>/dev/null; appops set $p RUN_IN_BACKGROUND allow 2>/dev/null")
                }
                recordAction(snap, "notify", "all_user_apps", mapOf("count" to 0), mapOf("count" to pkgs.size), "Уведомления и Doze для ${pkgs.size} приложений")
                onLog("Уведомления + Doze whitelist применены к ${pkgs.size} приложениям!")
            }
            "global_apps_full" -> {
                su("pm uninstall com.xiaomi.calendar 2>/dev/null")
                val pack = loadGlobalPack().filter { it.pkg in RECOMMENDED_GLOBAL_PKGS }
                val needOverlay = mutableListOf<GlobalApkItem>()
                for (it in pack) {
                    val ok = installGlobalApk(it, disableCn = true, githubMirror = githubMirror, snap = snap, onLog = onLog)
                    if (!ok) needOverlay.add(it)
                }
                if (needOverlay.isNotEmpty()) {
                    onLog("Для ${needOverlay.size} системных APK с конфликтом подписи собираю Root Overlay ZIP...")
                    buildAndInstallOverlayZip(needOverlay, onLog)
                }
                onLog("Замена CN → Global завершена!")
            }
        }
    }
}
