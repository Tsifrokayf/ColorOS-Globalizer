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

data class DebloatItem(
    val pkg: String,
    val title: String,
    val desc: String,
    val kind: String, // preload | system
    val recommended: Boolean,
    val status: String, // enabled | disabled | removed
)

data class TweakDef(
    val id: String,
    val title: String,
    val category: String,
    val description: String,
    val requiresRoot: Boolean,
    val recommended: Boolean,
)

data class TweakLiveStatus(
    val applied: Boolean,
    val detail: String,
)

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
    val installedStatus: String, // overlay | installed | none
)

data class UserAppItem(
    val pkg: String,
    val important: Boolean,
    val dozeWhitelisted: Boolean,
)

data class BundledFileItem(
    val name: String,
    val path: String,
    val sizeMb: Double,
    val isZip: Boolean,
    val targetId: String,
    val installed: Boolean,
    val desc: String = "",
    val existsLocally: Boolean = true,
)

data class RootPatchLiveStatus(
    val moduleInstalled: Boolean = false,
    val overlayInstalled: Boolean = false,
    val gms: Boolean = false,
    val wearos: Boolean = false,
    val discover: Boolean = false,
    val globalDoze: Boolean = false,
    val globalFeatures: Boolean = false,
    val desktop: Boolean = false,
    val carrier: Boolean = false,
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

data class LiveFullState(
    val hasRoot: Boolean,
    val debloatItems: List<DebloatItem>,
    val tweaksStatus: Map<String, TweakLiveStatus>,
    val globalPack: List<GlobalApkItem>,
    val rootStatus: RootPatchLiveStatus,
    val bundledFiles: List<BundledFileItem>,
    val userApps: List<UserAppItem>,
    val unlockStatus: Map<String, String>,
    val snapshots: List<SnapshotSummary>,
    val changedParams: List<ChangedParam>,
    val lastSync: String,
)

object GlobalizerEngine {
    const val BASE_DIR = "/sdcard/ColorOS-Globalizer"
    const val GLOBAL_APKS_DIR = "$BASE_DIR/global_apks"
    const val BUNDLED_DIR = "$BASE_DIR/bundled_apks"
    const val CONFIGS_DIR = "$BASE_DIR/global_configs"
    const val SNAPS_DIR = "$BASE_DIR/snapshots"
    const val SYNC_STATE_FILE = "$BASE_DIR/sync_state.json"
    const val DEFAULT_GITHUB_MIRROR = "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v17.0.1.203"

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

    val CN_PRELOADS = listOf(
        Triple("com.qiyi.video", "iQIYI · видео", "Китайский видеосервис"),
        Triple("com.baidu.searchbox", "Baidu · поиск", "Китайский поисковик"),
        Triple("com.baidu.BaiduMap", "Baidu Maps", "Китайские карты"),
        Triple("com.baidu.netdisk", "Baidu Netdisk", "Китайское облако"),
        Triple("tv.danmaku.bili", "Bilibili · видео", "Китайский видеохостинг"),
        Triple("com.sdu.didi.psnger", "DiDi · такси", "Китайский сервис такси"),
        Triple("com.larus.nova", "Doubao · ИИ", "Китайский ИИ-помощник"),
        Triple("com.ss.android.ugc.aweme", "Douyin", "Китайский TikTok"),
        Triple("com.xs.fm", "Fanqie Audio", "Китайские аудиокниги"),
        Triple("com.dragon.read", "Fanqie Books", "Китайские книги"),
        Triple("com.phoenix.read", "Hongguo", "Китайские сериалы"),
        Triple("com.jingdong.app.mall", "JD.com", "Китайский маркетплейс"),
        Triple("com.ss.android.article.news", "Toutiao", "Китайские новости"),
        Triple("com.smile.gifmaker", "Kuaishou", "Китайские короткие видео"),
        Triple("com.quark.browser", "Quark Browser", "Китайский браузер"),
        Triple("com.sankuai.meituan", "Meituan", "Китайская доставка"),
        Triple("com.xunmeng.pinduoduo", "Pinduoduo", "Китайский маркетплейс"),
        Triple("com.aliyun.tongyi", "Qianwen · ИИ", "Китайский ИИ-помощник"),
        Triple("com.tencent.mtt", "QQ Browser", "Китайский браузер"),
        Triple("com.taobao.taobao", "Taobao", "Китайский маркетплейс"),
        Triple("com.tencent.qqlive", "Tencent Video", "Китайский видеосервис"),
        Triple("com.tongcheng.android", "Tongcheng", "Китайские путешествия"),
        Triple("com.taobao.idlefish", "Xianyu", "Китайская барахолка"),
        Triple("com.xingin.xhs", "Rednote (Xiaohongshu)", "Китайская соцсеть"),
        Triple("com.sina.weibo", "Weibo", "Китайская соцсеть"),
        Triple("com.eg.android.AlipayGphone", "Alipay", "Китайские платежи"),
        Triple("com.heytap.book", "HeyTap Books", "Китайский книжный магазин"),
        Triple("com.nearme.gamecenter", "Game Center CN", "Китайский игровой магазин"),
        Triple("com.oneplus.bbs", "Сообщество OnePlus CN", "Китайский форум OnePlus"),
        Triple("com.oppo.store", "OPPO Store CN", "Китайский магазин OPPO"),
        Triple("com.oplus.play", "Быстрые игры ColorOS", "Китайские мини-игры"),
    )

    data class SysBloatDef(val pkg: String, val title: String, val desc: String, val recommended: Boolean)

    val CN_SYSTEM_BLOAT = listOf(
        SysBloatDef("com.coloros.assistantscreen", "Breeno Feed (левый экран)", "Китайская лента при свайпе вправо", true),
        SysBloatDef("com.heytap.speechassist", "Breeno Voice (ассистент)", "Китайский голосовой помощник Breeno", true),
        SysBloatDef("com.oplus.ovoicemanager.wakeup", "Голосовая активация Breeno", "Пробуждение Breeno голосом", true),
        SysBloatDef("com.coloros.karaoke", "Караоке ColorOS", "Китайские эффекты караоке", true),
        SysBloatDef("com.oplus.ocar", "Car Connect CN", "Китайский автоинтерфейс", true),
        SysBloatDef("com.heytap.opluscarlink", "CarLink CN", "Китайский CarLink для авто", true),
        SysBloatDef("com.oplus.cardigitalkey", "Цифровой автоключ CN", "Китайские цифровые ключи авто", true),
        SysBloatDef("com.heytap.browser", "Браузер HeyTap CN", "Китайский системный браузер", true),
        SysBloatDef("com.heytap.yoli", "Видео HeyTap CN", "Китайский видеоплеер", true),
        SysBloatDef("com.heytap.music", "Музыка HeyTap CN", "Китайский музыкальный сервис", true),
        SysBloatDef("com.oplus.appdetail", "Проверяльщик APK (AppDetail)", "Навязчивая проверка установки APK", true),
        SysBloatDef("com.oplus.stdsp", "StdCore / Защита установки CN", "Компонент проверки установки CN", false),
        SysBloatDef("com.heytap.pictorial", "Журнал обоев (Pictorial)", "Смена обоев с китайскими карточками", false),
        SysBloatDef("com.oplus.statistics.rom", "Телеметрия ColorOS", "Отправка статистики на серверы CN", true),
        SysBloatDef("com.oplus.logkit", "LogKit CN", "Отправка системных логов в Китай", true),
        SysBloatDef("com.oplus.crashbox", "CrashBox CN", "Отправка отчётов о сбоях в Китай", true),
        SysBloatDef("com.oplus.commercial", "Рекламная служба ColorOS", "Системная реклама и рекомендации", true),
        SysBloatDef("com.heytap.themestore", "Магазин тем CN", "Китайский магазин тем", false),
        SysBloatDef("com.finshell.wallet", "FinShell Wallet CN", "Китайский кошелёк (мешает Mir Pay)", false),
        SysBloatDef("com.unionpay.tsmservice", "UnionPay TSM", "Платёжный компонент UnionPay", false),
        SysBloatDef("com.oplus.heysynergy", "HeySynergy / PC Connect CN", "Мешает Link to Windows", false),
        SysBloatDef("com.coloros.smartdrive", "Режим вождения CN", "Китайский режим вождения", true),
        SysBloatDef("com.redteamobile.roaming", "ORoaming CN", "Китайский виртуальный роуминг", true),
        SysBloatDef("com.oplus.childrenspace", "Детский режим CN", "Китайский детский контроль", false),
    )

    val GLOBAL_TWEAKS = listOf(
        TweakDef("disable_apk_verifier", "Отключить проверяльщик установки APK", "Безопасность", "package_verifier_enable=0, oplus_app_install_check=0 и заморозка com.oplus.appdetail", false, true),
        TweakDef("global_search_dots", "Глобальный поиск по точкам рабочего стола", "Рабочий стол", "Включает supportIndicatorEntryMenu=1 и перезапускает лаунчер", false, true),
        TweakDef("disable_power_breeno", "Отключить Breeno на кнопке питания", "Кнопки", "speech_assist_power_wakeup=0, power_button_long_press=1", false, true),
        TweakDef("side_swipe_disable_cn_feed", "Боковой свайп: убрать Breeno Feed", "Боковой экран", "Отключает com.coloros.assistantscreen при свайпе вправо", false, true),
        TweakDef("side_swipe_google_discover_root", "Боковой свайп: Google Discover (Root)", "Боковой экран", "Bind-mount REGION_NAME=IN в /my_region/etc/extension/com.oplus.app-features.xml", true, false),
        TweakDef("fix_gms_and_aa", "Активировать GMS + Doze для Android Auto", "Google", "oplus_gms_enable=1 + Doze whitelist для GMS/GSF/Play/Android Auto", false, true),
        TweakDef("fix_link_to_windows", "Link to Windows: снять китайский перехват", "Google", "Отключает HeySynergy и снимает ограничения с Link to Windows", false, false),
        TweakDef("fix_nfc_mirpay", "NFC-оплата (Mir Pay / Sber / T-Pay)", "Платежи", "nfc_payment_foreground=1 + отключение FinShell и UnionPay TSM", false, false),
        TweakDef("disable_cn_telemetry_ads", "Отключить рекламу и телеметрию ColorOS", "Приватность", "ad_switch=0 + отключение statistics.rom, logkit, crashbox, commercial", false, true),
        TweakDef("fix_contacts_google_role", "Google Телефон / Сообщения по умолчанию", "Контакты", "Назначает роли DIALER и SMS на Google Phone / Messages", false, false),
        TweakDef("fix_global_wearos_watch", "Фикс подключения Global-часов (Wear OS / Galaxy / OnePlus)", "Часы / Wear OS", "Отключает HeyTap Health CN, включает GMS Wearable и Doze whitelist для часов", false, true),
        TweakDef("fix_bt_a2dp_wearcheck", "Фикс Bluetooth-аудио (A2DP / HFP: OnePlus Buds)", "Bluetooth / Аудио", "Восстанавливает persist.sys.bluetooth.wearcheck_support=true — чинит баг ColorOS 17 без активного A2DP/HFP аудио", true, true),
        TweakDef("fix_external_desktop_safe", "Безопасный режим внешнего монитора (ColorOS 17)", "Внешний дисплей", "Расширенный экран (mirror=0, freeform) с блокировкой AOSP Multi-Desk на экране телефона", false, false),
    )

    val UNLOCK_SERVICES = listOf(
        "com.oplus.account" to "Аккаунт OPPO / OnePlus",
        "com.heytap.vip" to "HeyTap VIP / верификация",
        "com.heytap.cloud" to "Облако HeyTap",
        "com.heytap.openid" to "HeyTap OpenID (токены Deep Testing)",
        "com.heytap.htms" to "HeyTap Mobile Services",
        "com.heytap.mcs" to "HeyTap Push (MCS)",
        "com.heytap.market" to "Магазин HeyTap",
        "com.coloros.findmyphone" to "Поиск устройства (привязка IMEI)",
        "com.oplus.ota" to "Служба обновлений OTA",
        "com.oplus.sau" to "System App Update (SAU)",
        "com.oplus.sauhelper" to "SAU Helper",
        "com.coloros.deeptesting" to "Deep Testing (заявка на разблокировку)",
    )

    val IMPORTANT_APPS = setOf(
        "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
        "com.radolyn.ayugram", "com.whatsapp", "com.vkontakte.android", "com.vk.im",
        "com.google.android.gm", "ru.mail.mailapp", "ru.yandex.mail",
        "ru.sberbankmobile", "com.idamob.tinkoff.android", "ru.alfabank.mobile.android",
        "ru.vtb24.mobilebanking.android", "ru.gazprombank.android.mobilebank.app",
        "ru.ozon.fintech.finance", "ru.nspk.mirpay", "ru.rostel", "ru.gosuslugi.goskey",
        "com.microsoft.todos", "com.microsoft.appmanager", "com.google.android.apps.messaging",
        "com.google.android.dialer", "com.google.android.contacts", "com.discord",
    )

    val BUNDLED_TARGETS = mapOf(
        "AddOn-GoogleNews.zip" to ("zip" to "GoogleNewsOnCOS16"),
        "LSPosed-v2.0.2-7668-release.zip" to ("zip" to "zygisk_lsposed"),
        "ColorOS-Globalizer-RootPatch.zip" to ("zip" to "coloros_globalizer_patch"),
        "ColorOS-Globalizer-GlobalApps.zip" to ("zip" to "coloros_global_apks_overlay"),
        "bindhosts.zip" to ("zip" to "bindhosts"),
        "ASB-V32.zip" to ("zip" to "AutoSystemBoost"),
        "volumealert_bypass.zip" to ("zip" to "volumealert_bypass"),
        "devname.zip" to ("zip" to "changename15"),
        "BootAnimation_glitch.zip" to ("zip" to "BootAnimation"),
        "HapticControlV1.1.zip" to ("zip" to "HapticControl"),
        "DeepTesting.apk" to ("apk" to "com.coloros.deeptesting"),
        "Lsposed-manager.apk" to ("apk" to "org.lsposed.manager"),
        "LuckyTool_v1.3.4.20950.apk" to ("apk" to "com.luckyzyx.luckytool"),
        "Oplus+Assistant+Hook.apk" to ("apk" to "com.xdreamllc.oplus"),
        "ColorOS+AOD+Hook.apk" to ("apk" to "com.laker.colorosaodhook"),
        "OP16HzUnlock-2.6.apk" to ("apk" to "com.op16.hzunlock"),
        "UfoHzTest-1.2.apk" to ("apk" to "com.op16.ufohztest"),
        "Emula-Phone-1.0.53-build73.apk" to ("apk" to "dev.dunno.emula"),
        "OP16DesktopMode-1.1.apk" to ("apk" to "com.op16.desktopmode"),
        "OP16WirelessAdb-1.1.apk" to ("apk" to "com.op16.wirelessadb"),
        "ColorOS-Globalizer-1.2.0.apk" to ("apk" to "com.kostubet.globalizer"),
        "ColorOS-Globalizer-1.1.0.apk" to ("apk" to "com.kostubet.globalizer"),
        "ColorOS-Globalizer-1.0.0.apk" to ("apk" to "com.kostubet.globalizer"),
    )

    val BUNDLED_DESCS = mapOf(
        "OP16HzUnlock-2.6.apk" to "OP15/16 Hz Unlock v2.6 (LSPosed/Vector): 120–195+ Гц (OP15/16) + полный 200 Гц DDIC OC (OP16) во всех режимах + Авто/Термо/Заряд/Энергосбережение",
        "UfoHzTest-1.2.apk" to "UFO Hz Test v1.2 (без Root): нативный TestUFO-тест реальной частоты VSYNC/TE, пропусков кадров и чёткости",
        "Emula-Phone-1.0.53-build73.apk" to "Emula v1.0.53 (NFC-A UID эмулятор без Root) + авто-выдача WRITE_SECURE_SETTINGS и Doze whitelist",
        "OP16DesktopMode-1.1.apk" to "OP16 Desktop Mode v1.1 (LSPosed/Vector): расширенный экран для USB-C/HDMI с защитой Display #0",
        "OP16WirelessAdb-1.1.apk" to "OP16 Wireless ADB v1.1 (LSPosed/Vector): авто-включение Wi-Fi ADB при загрузке и авто-доверие сетей",
        "DeepTesting.apk" to "Заявка на разблокировку загрузчика OnePlus",
        "LSPosed-v2.0.2-7668-release.zip" to "LSPosed Zygisk-модуль (не включайте одновременно с zygisk_vector)",
        "Lsposed-manager.apk" to "Менеджер LSPosed",
        "LuckyTool_v1.3.4.20950.apk" to "LSPosed-модуль тонкой настройки ColorOS",
        "Oplus+Assistant+Hook.apk" to "Перехватчик ассистента для Google / Gemini",
        "ColorOS+AOD+Hook.apk" to "LSPosed-модуль: уведомления любых приложений на AOD",
        "AddOn-GoogleNews.zip" to "Модуль Google Discover (только ColorOS 15/16 — на ColorOS 17 используйте RootPatch!)",
        "bindhosts.zip" to "Systemless hosts (блокировка рекламы, KSU/Magisk/APatch)",
        "ASB-V32.zip" to "AutoSystemBoost V32 — профили производительности и автономности",
        "HapticControlV1.1.zip" to "Тонкая настройка виброотклика с WebUI (@OnePlusMod)",
        "volumealert_bypass.zip" to "Отключение предупреждения о высокой громкости в наушниках",
        "devname.zip" to "Подмена маркетингового имени устройства (OnePlus 15)",
        "BootAnimation_glitch.zip" to "Кастомная Glitch-анимация загрузки (@oneplusmod, 65 MB)",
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

    fun deviceLabel(): String = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})"

    fun loadLiveFullState(): LiveFullState {
        val rootOk = su("id").output.contains("uid=0")
        if (rootOk && RustBridge.isLoaded) {
            runCatching {
                val baseRaw = su(RustBridge.nativeBaseProbeScript()).output
                val rootRaw = su(RustBridge.nativeRootProbeScript()).output
                val user3Raw = su("pm list packages -3 --user 0 2>/dev/null").output
                val reportJson = RustBridge.nativeParseLiveProbeJson(baseRaw, rootRaw)
                val obj = JSONObject(reportJson)

                val enabled = buildSet {
                    val arr = obj.optJSONArray("installed_pkgs") ?: JSONArray()
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
                val disabled = buildSet {
                    val arr = obj.optJSONArray("disabled_pkgs") ?: JSONArray()
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
                val doze = buildSet {
                    val arr = obj.optJSONArray("doze_whitelist") ?: JSONArray()
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
                val activeMods = buildSet {
                    val arr = obj.optJSONArray("active_modules") ?: JSONArray()
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
                val mountsTxt = obj.optString("mounted_text")

                val tweaksObj = obj.optJSONObject("tweaks") ?: JSONObject()
                val tweaksStatus = buildMap {
                    val keys = tweaksObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val t = tweaksObj.optJSONObject(k) ?: continue
                        put(k, TweakLiveStatus(applied = t.optBoolean("applied"), detail = t.optString("detail")))
                    }
                }

                val rp = obj.optJSONObject("root_patch") ?: JSONObject()
                val rootStatus = RootPatchLiveStatus(
                    moduleInstalled = rp.optBoolean("module_installed"),
                    overlayInstalled = rp.optBoolean("overlay_installed"),
                    gms = rp.optBoolean("gms"),
                    wearos = rp.optBoolean("wearos"),
                    discover = rp.optBoolean("discover"),
                    globalDoze = rp.optBoolean("global_doze"),
                    globalFeatures = rp.optBoolean("global_features"),
                    desktop = rp.optBoolean("desktop"),
                    carrier = rp.optBoolean("carrier"),
                )

                fun pkgStatus(pkg: String): String = when {
                    pkg in enabled -> "enabled"
                    pkg in disabled -> "disabled"
                    else -> "removed"
                }

                val debloatItems = buildList {
                    for ((pkg, title, desc) in CN_PRELOADS) {
                        add(DebloatItem(pkg, title, desc, "preload", true, pkgStatus(pkg)))
                    }
                    for (b in CN_SYSTEM_BLOAT) {
                        add(DebloatItem(b.pkg, b.title, b.desc, "system", b.recommended, pkgStatus(b.pkg)))
                    }
                }

                val user3 = user3Raw.lines()
                    .map { it.trim() }
                    .filter { it.startsWith("package:") }
                    .map { it.removePrefix("package:").trim() }
                    .toSet()

                val globalPack = loadGlobalPack(enabled, mountsTxt)
                val bundledFiles = loadBundledFiles(enabled, activeMods)
                val userApps = user3.map { pkg ->
                    UserAppItem(pkg = pkg, important = pkg in IMPORTANT_APPS, dozeWhitelisted = pkg in doze)
                }.sortedWith(compareByDescending<UserAppItem> { it.important }.thenBy { it.pkg })

                val unlockStatus = UNLOCK_SERVICES.associate { (pkg, _) -> pkg to pkgStatus(pkg) }
                val (snaps, changed) = loadSnapshots()
                val syncTime = readLastSyncTime()

                return LiveFullState(
                    hasRoot = true,
                    debloatItems = debloatItems,
                    tweaksStatus = tweaksStatus,
                    globalPack = globalPack,
                    rootStatus = rootStatus,
                    bundledFiles = bundledFiles,
                    userApps = userApps,
                    unlockStatus = unlockStatus,
                    snapshots = snaps,
                    changedParams = changed,
                    lastSync = syncTime,
                )
            }
        }
        val probeCmd = """
            echo "PV=${'$'}(settings get global package_verifier_enable 2>/dev/null)"
            echo "OIC=${'$'}(settings get secure oplus_app_install_check 2>/dev/null)"
            echo "DOTS=${'$'}(settings get global supportIndicatorEntryMenu 2>/dev/null)"
            echo "BRN=${'$'}(settings get secure speech_assist_power_wakeup 2>/dev/null)"
            echo "GMS=${'$'}(settings get secure oplus_gms_enable 2>/dev/null)"
            echo "NFC=${'$'}(settings get secure nfc_payment_foreground 2>/dev/null)"
            echo "AD1=${'$'}(settings get system oplus_customize_ad_switch 2>/dev/null)"
            echo "DIALER=${'$'}(cmd role get-role-holders android.app.role.DIALER 2>/dev/null | tr '\n' ' ')"
            echo "SMS=${'$'}(cmd role get-role-holders android.app.role.SMS 2>/dev/null | tr '\n' ' ')"
            echo "P_GMS=${'$'}(getprop persist.sys.oplus.gservicesRestricted 2>/dev/null)"
            echo "P_DESK=${'$'}(getprop persist.wm.debug.enforce_display_extended_mode 2>/dev/null)"
            echo "DEV_DESK=${'$'}(settings get global development_override_desktop_experience_features 2>/dev/null)"
            echo "EXT_DESK=${'$'}(settings get global force_desktop_mode_on_external_displays 2>/dev/null)"
            echo "MIRROR=${'$'}(settings get secure mirror_built_in_display 2>/dev/null)"
            echo "P_VOLTE=${'$'}(getprop persist.dbg.ims_volte_enable 2>/dev/null)"
            echo "P_WEAR=${'$'}(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)"
            echo "FEAT_CN=${'$'}(pm list features 2>/dev/null | grep -E 'cn\.google\.services|services_updater' | tr '\n' ',')"
            echo "---ENABLED---"; pm list packages -e --user 0 2>/dev/null
            echo "---DISABLED---"; pm list packages -d --user 0 2>/dev/null
            echo "---USER3---"; pm list packages -3 --user 0 2>/dev/null
            echo "---DOZE---"; dumpsys deviceidle whitelist 2>/dev/null
            echo "---MOUNTS---"; cat /proc/1/mounts 2>/dev/null | grep -E "oplus|my_region|my_stock|my_product|product|system_ext" || true
            echo "---REG---"; grep -E "REGION_NAME|enable_non_primary_sa_switch" /my_region/etc/extension/com.oplus.app-features.xml 2>/dev/null || true
            echo "---GMSXML---"; cat /my_product/etc/permissions/oplus_google_cn_gms_features.xml 2>/dev/null || true
            echo "---MODS---"
            for d in /data/adb/modules/* /data/adb/modules_update/*; do [ -d "${'$'}d" ] && [ ! -f "${'$'}d/remove" ] && [ ! -f "${'$'}d/disable" ] && basename "${'$'}d"; done 2>/dev/null || true
        """.trimIndent()

        val raw = if (rootOk) su(probeCmd).output else ""
        val kv = mutableMapOf<String, String>()
        val enabled = mutableSetOf<String>()
        val disabled = mutableSetOf<String>()
        val user3 = mutableSetOf<String>()
        val doze = mutableSetOf<String>()
        val mountsSb = StringBuilder()
        val regSb = StringBuilder()
        val gmsXmlSb = StringBuilder()
        val activeMods = mutableSetOf<String>()

        var section = "kv"
        for (line in raw.lines()) {
            val s = line.trim()
            when (s) {
                "---ENABLED---" -> { section = "enabled"; continue }
                "---DISABLED---" -> { section = "disabled"; continue }
                "---USER3---" -> { section = "user3"; continue }
                "---DOZE---" -> { section = "doze"; continue }
                "---MOUNTS---" -> { section = "mounts"; continue }
                "---REG---" -> { section = "reg"; continue }
                "---GMSXML---" -> { section = "gmsxml"; continue }
                "---MODS---" -> { section = "mods"; continue }
            }
            when (section) {
                "kv" -> if ("=" in s) {
                    val idx = s.indexOf('=')
                    kv[s.substring(0, idx)] = s.substring(idx + 1).trim()
                }
                "enabled" -> if (s.startsWith("package:")) enabled.add(s.removePrefix("package:").trim())
                "disabled" -> if (s.startsWith("package:")) disabled.add(s.removePrefix("package:").trim())
                "user3" -> if (s.startsWith("package:")) user3.add(s.removePrefix("package:").trim())
                "doze" -> if ("," in s) {
                    val parts = s.split(",")
                    if (parts.size >= 2) doze.add(parts[1].trim())
                }
                "mounts" -> mountsSb.appendLine(s)
                "reg" -> regSb.appendLine(s)
                "gmsxml" -> gmsXmlSb.appendLine(s)
                "mods" -> if (s.isNotBlank()) activeMods.add(s)
            }
        }

        val mountsTxt = mountsSb.toString()
        val regTxt = regSb.toString()
        val gmsXmlTxt = gmsXmlSb.toString()

        fun isOff(pkg: String): Boolean = pkg in disabled || pkg !in enabled
        fun pkgStatus(pkg: String): String = when {
            pkg in enabled -> "enabled"
            pkg in disabled -> "disabled"
            else -> "removed"
        }

        val debloatItems = buildList {
            for ((pkg, title, desc) in CN_PRELOADS) {
                add(DebloatItem(pkg, title, desc, "preload", true, pkgStatus(pkg)))
            }
            for (b in CN_SYSTEM_BLOAT) {
                add(DebloatItem(b.pkg, b.title, b.desc, "system", b.recommended, pkgStatus(b.pkg)))
            }
        }

        val discoverActive = ("String:IN" in regTxt) || ("com.oplus.app-features.xml" in mountsTxt)
        val tweaksStatus = mapOf(
            "disable_apk_verifier" to TweakLiveStatus(
                applied = kv["PV"] == "0" && kv["OIC"] == "0" && isOff("com.oplus.appdetail"),
                detail = "verifier=${kv["PV"] ?: "?"}, check=${kv["OIC"] ?: "?"}, appdetail=${if (isOff("com.oplus.appdetail")) "выкл" else "вкл"}",
            ),
            "global_search_dots" to TweakLiveStatus(
                applied = kv["DOTS"] == "1",
                detail = "supportIndicatorEntryMenu=${kv["DOTS"] ?: "?"}",
            ),
            "disable_power_breeno" to TweakLiveStatus(
                applied = kv["BRN"] == "0",
                detail = "speech_assist_power_wakeup=${kv["BRN"] ?: "?"}",
            ),
            "side_swipe_disable_cn_feed" to TweakLiveStatus(
                applied = isOff("com.coloros.assistantscreen"),
                detail = if (isOff("com.coloros.assistantscreen")) "Breeno Feed отключён" else "Breeno Feed активен",
            ),
            "side_swipe_google_discover_root" to TweakLiveStatus(
                applied = discoverActive,
                detail = if (discoverActive) "REGION_NAME=IN активен" else "Не активно",
            ),
            "fix_gms_and_aa" to TweakLiveStatus(
                applied = kv["GMS"] == "1" && "com.google.android.gms" in doze,
                detail = "GMS=${kv["GMS"] ?: "?"}, Doze=${if ("com.google.android.gms" in doze) "OK" else "нет"}",
            ),
            "fix_link_to_windows" to TweakLiveStatus(
                applied = isOff("com.oplus.heysynergy"),
                detail = if (isOff("com.oplus.heysynergy")) "HeySynergy отключён" else "HeySynergy активен",
            ),
            "fix_nfc_mirpay" to TweakLiveStatus(
                applied = kv["NFC"] == "1" && isOff("com.finshell.wallet"),
                detail = "nfc_fg=${kv["NFC"] ?: "?"}, FinShell=${if (isOff("com.finshell.wallet")) "выкл" else "вкл"}",
            ),
            "disable_cn_telemetry_ads" to TweakLiveStatus(
                applied = kv["AD1"] == "0" && isOff("com.oplus.statistics.rom"),
                detail = "ad_switch=${kv["AD1"] ?: "?"}, telemetry=${if (isOff("com.oplus.statistics.rom")) "выкл" else "вкл"}",
            ),
            "fix_contacts_google_role" to TweakLiveStatus(
                applied = ("com.google.android.dialer" in (kv["DIALER"] ?: "")) || ("com.google.android.apps.messaging" in (kv["SMS"] ?: "")),
                detail = "DIALER=${kv["DIALER"].orEmpty().ifBlank { "-" }}, SMS=${kv["SMS"].orEmpty().ifBlank { "-" }}",
            ),
            "fix_global_wearos_watch" to TweakLiveStatus(
                applied = isOff("com.heytap.health") && "com.google.android.gms" in doze,
                detail = "HeyTapHealthCN=${if (isOff("com.heytap.health")) "выкл" else "вкл"}, cn_feat=${kv["FEAT_CN"].orEmpty().ifBlank { "нет" }}",
            ),
            "fix_bt_a2dp_wearcheck" to TweakLiveStatus(
                applied = kv["P_WEAR"] != "false",
                detail = "wearcheck_support=${kv["P_WEAR"].orEmpty().ifBlank { "true (default)" }}",
            ),
            "fix_external_desktop_safe" to TweakLiveStatus(
                applied = kv["EXT_DESK"] == "1" && kv["MIRROR"] == "0" && kv["DEV_DESK"] != "1",
                detail = "ext=${kv["EXT_DESK"] ?: "?"}, mirror=${kv["MIRROR"] ?: "?"}, internal=${kv["DEV_DESK"] ?: "0"}",
            ),
        )

        val gmsXmlClean = gmsXmlTxt.isNotBlank() && ("services_updater" !in gmsXmlTxt) && ("cn.google.services" !in gmsXmlTxt)
        val wearosClean = gmsXmlClean || kv["FEAT_CN"].orEmpty().isBlank()
        val rootStatus = RootPatchLiveStatus(
            moduleInstalled = "coloros_globalizer_patch" in activeMods,
            overlayInstalled = "coloros_global_apks_overlay" in activeMods,
            gms = kv["P_GMS"] == "0" || "oplus_google_cn_gms_features.xml" in mountsTxt,
            wearos = wearosClean,
            discover = discoverActive,
            globalDoze = "sys_deviceidle_whitelist.xml" in mountsTxt,
            globalFeatures = "enable_non_primary_sa_switch" in regTxt,
            desktop = kv["P_DESK"] == "true",
            carrier = kv["P_VOLTE"] == "1",
        )

        val globalPack = loadGlobalPack(enabled, mountsTxt)
        val bundledFiles = loadBundledFiles(enabled, activeMods)
        val userApps = user3.map { pkg ->
            UserAppItem(pkg = pkg, important = pkg in IMPORTANT_APPS, dozeWhitelisted = pkg in doze)
        }.sortedWith(compareByDescending<UserAppItem> { it.important }.thenBy { it.pkg })

        val unlockStatus = UNLOCK_SERVICES.associate { (pkg, _) -> pkg to pkgStatus(pkg) }
        val (snaps, changed) = loadSnapshots()
        val syncTime = readLastSyncTime()

        return LiveFullState(
            hasRoot = rootOk,
            debloatItems = debloatItems,
            tweaksStatus = tweaksStatus,
            globalPack = globalPack,
            rootStatus = rootStatus,
            bundledFiles = bundledFiles,
            userApps = userApps,
            unlockStatus = unlockStatus,
            snapshots = snaps,
            changedParams = changed,
            lastSync = syncTime,
        )
    }

    private fun loadGlobalPack(enabledPkgs: Set<String>, mountsTxt: String): List<GlobalApkItem> {
        val res = su("cat '$GLOBAL_APKS_DIR/index.json' 2>/dev/null")
        if (res.code != 0 || res.output.isBlank()) return emptyList()
        val localFiles = su("ls -1 '$GLOBAL_APKS_DIR' 2>/dev/null").output.lines().toSet()
        return try {
            val arr = JSONArray(res.output)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val f = o.optString("file")
                    val pkg = o.optString("package")
                    val st = when {
                        mountsTxt.contains(f) -> "overlay"
                        pkg in enabledPkgs -> "installed"
                        else -> "none"
                    }
                    add(
                        GlobalApkItem(
                            file = f,
                            pkg = pkg,
                            title = o.optString("title", f),
                            sizeMb = o.optDouble("size_mb", 0.0),
                            category = o.optString("category", "other"),
                            origRelPath = o.optString("orig_rel_path"),
                            devicePath = o.optString("device_path", "$GLOBAL_APKS_DIR/$f"),
                            cnPkg = o.optString("cn_pkg"),
                            existsLocally = localFiles.contains(f),
                            installedStatus = st,
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadBundledFiles(enabledPkgs: Set<String>, activeMods: Set<String>): List<BundledFileItem> {
        val localSizes = mutableMapOf<String, Long>()
        val out = su("for f in '$BUNDLED_DIR'/*; do [ -f \"\$f\" ] && echo \"\$(basename \"\$f\")|\$(stat -c%s \"\$f\" 2>/dev/null || echo 0)\"; done").output
        for (line in out.lines()) {
            val parts = line.split("|")
            if (parts.size != 2) continue
            val name = parts[0].trim()
            if (!name.endsWith(".apk", true) && !name.endsWith(".zip", true)) continue
            localSizes[name] = parts[1].trim().toLongOrNull() ?: 0L
        }
        val allNames = (localSizes.keys + BUNDLED_DESCS.keys).sorted()
        return allNames.map { name ->
            val bytes = localSizes[name]
            val sz = (bytes ?: 0L) / (1024.0 * 1024.0)
            val isZip = name.endsWith(".zip", true)
            val target = BUNDLED_TARGETS[name]
            val targetId = target?.second ?: ""
            val installed = when (target?.first) {
                "zip" -> targetId in activeMods
                "apk" -> targetId in enabledPkgs
                else -> false
            }
            BundledFileItem(
                name = name,
                path = "$BUNDLED_DIR/$name",
                sizeMb = (sz * 100).toInt() / 100.0,
                isZip = isZip,
                targetId = targetId,
                installed = installed,
                desc = BUNDLED_DESCS[name] ?: "",
                existsLocally = bytes != null && bytes > 100L,
            )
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

    private fun saveSnapshot(snap: JSONObject) {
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

    fun debloatBatch(pkgs: List<String>, mode: String, onLog: (String) -> Unit) {
        val snap = if (mode != "restore") createSnapshot() else null
        for (pkg in pkgs) {
            when (mode) {
                "disable" -> {
                    val r = su("pm disable-user --user 0 '$pkg'")
                    if (snap != null) recordAction(snap, "pkg_disable", pkg, mapOf("enabled" to true), mapOf("enabled" to false), "Отключён $pkg")
                    onLog("[Отключение] $pkg: ${r.output.ifBlank { "OK" }}")
                }
                "remove" -> {
                    val r = su("pm uninstall -k --user 0 '$pkg'")
                    if (snap != null) recordAction(snap, "pkg_remove", pkg, mapOf("installed" to true), mapOf("installed" to false), "Удалён для user 0: $pkg")
                    onLog("[Удаление] $pkg: ${r.output.ifBlank { "OK" }}")
                }
                "restore" -> {
                    su("pm install-existing --user 0 '$pkg' 2>/dev/null; pm enable '$pkg' 2>/dev/null")
                    onLog("[Восстановление] $pkg: OK")
                }
            }
        }
    }

    fun setSetting(ns: String, key: String, value: String, snap: JSONObject, note: String, onLog: (String) -> Unit) {
        val prev = su("settings get $ns $key").output
        su("settings put $ns $key '$value'")
        recordAction(snap, "setting", "$ns:$key", mapOf("value" to prev), mapOf("value" to value), note)
        onLog("$note ($ns/$key = $value)")
    }

    fun applyTweaks(ids: List<String>, onLog: (String) -> Unit) {
        val snap = createSnapshot()
        for (id in ids) {
            when (id) {
                "disable_apk_verifier" -> {
                    setSetting("global", "package_verifier_enable", "0", snap, "Отключение проверки APK", onLog)
                    setSetting("global", "verifier_verify_adb_installs", "0", snap, "Отключение проверки ADB APK", onLog)
                    setSetting("secure", "oplus_app_install_check", "0", snap, "Отключение проверки ColorOS", onLog)
                    su("pm disable-user --user 0 com.oplus.appdetail 2>/dev/null")
                    recordAction(snap, "pkg_disable", "com.oplus.appdetail", mapOf("enabled" to true), mapOf("enabled" to false), "Отключён AppDetail")
                    onLog("com.oplus.appdetail отключён")
                }
                "global_search_dots" -> {
                    setSetting("global", "supportIndicatorEntryMenu", "1", snap, "Поиск по точкам", onLog)
                    su("am force-stop com.android.launcher")
                    onLog("Лаунчер перезапущен")
                }
                "disable_power_breeno" -> {
                    setSetting("secure", "speech_assist_power_wakeup", "0", snap, "Отключение Breeno на кнопке питания", onLog)
                    setSetting("global", "power_button_long_press", "1", snap, "Меню выключения на кнопке питания", onLog)
                }
                "side_swipe_disable_cn_feed" -> {
                    su("pm disable-user --user 0 com.coloros.assistantscreen 2>/dev/null")
                    recordAction(snap, "pkg_disable", "com.coloros.assistantscreen", mapOf("enabled" to true), mapOf("enabled" to false), "Отключён Breeno Feed")
                    su("am force-stop com.android.launcher")
                    onLog("Breeno Feed отключён, лаунчер перезапущен")
                }
                "side_swipe_google_discover_root" -> {
                    val cmd = """
                        REG=/my_region/etc/extension/com.oplus.app-features.xml
                        TMP=/data/local/tmp/cg_discover_features.xml
                        if [ -f "${'$'}REG" ]; then
                          if grep -q 'com.android.launcher.REGION_NAME' "${'$'}REG"; then
                            sed -E 's/(com\.android\.launcher\.REGION_NAME[^>]*args="String:)[^"]*(")/\1IN\2/g' "${'$'}REG" > "${'$'}TMP"
                          else
                            sed 's|</extend_features>|\t<app_feature name="com.android.launcher.REGION_NAME" args="String:IN"/>\n</extend_features>|' "${'$'}REG" > "${'$'}TMP"
                          fi
                          chmod 644 "${'$'}TMP"; chcon u:object_r:system_file:s0 "${'$'}TMP" 2>/dev/null || true
                          grep -q " ${'$'}REG " /proc/1/mounts || mount --bind "${'$'}TMP" "${'$'}REG"
                          am force-stop com.android.launcher
                          echo OK
                        fi
                    """.trimIndent()
                    val r = su(cmd)
                    recordAction(snap, "root_mount", "/my_region/etc/extension/com.oplus.app-features.xml", mapOf("mounted" to false), mapOf("mounted" to true), "Google Discover REGION_NAME=IN")
                    onLog("Google Discover (REGION_NAME=IN): ${r.output}")
                }
                "fix_gms_and_aa" -> {
                    setSetting("secure", "oplus_gms_enable", "1", snap, "Включение GMS", onLog)
                    for (p in listOf("com.google.android.gms", "com.google.android.gsf", "com.android.vending", "com.google.android.projection.gearhead")) {
                        su("dumpsys deviceidle whitelist +$p 2>/dev/null; appops set $p RUN_IN_BACKGROUND allow 2>/dev/null; appops set $p RUN_ANY_IN_BACKGROUND allow 2>/dev/null")
                    }
                    onLog("GMS и Android Auto добавлены в Doze whitelist")
                }
                "fix_link_to_windows" -> {
                    su("pm disable-user --user 0 com.oplus.heysynergy 2>/dev/null")
                    recordAction(snap, "pkg_disable", "com.oplus.heysynergy", mapOf("enabled" to true), mapOf("enabled" to false), "Отключён HeySynergy")
                    su("dumpsys deviceidle whitelist +com.microsoft.appmanager 2>/dev/null; pm grant com.microsoft.appmanager android.permission.POST_NOTIFICATIONS 2>/dev/null")
                    onLog("HeySynergy отключён, Link to Windows разрешён фон")
                }
                "fix_nfc_mirpay" -> {
                    setSetting("secure", "nfc_payment_foreground", "1", snap, "Приоритет активного NFC-кошелька", onLog)
                    for (p in listOf("com.finshell.wallet", "com.unionpay.tsmservice")) {
                        su("pm disable-user --user 0 $p 2>/dev/null")
                        recordAction(snap, "pkg_disable", p, mapOf("enabled" to true), mapOf("enabled" to false), "Отключён $p")
                    }
                    onLog("FinShell и UnionPay TSM отключены")
                }
                "disable_cn_telemetry_ads" -> {
                    setSetting("system", "oplus_customize_ad_switch", "0", snap, "Отключение рекламы ColorOS", onLog)
                    setSetting("secure", "ad_switch", "0", snap, "Отключение рекламных рекомендаций", onLog)
                    for (p in listOf("com.oplus.statistics.rom", "com.oplus.logkit", "com.oplus.crashbox", "com.oplus.commercial")) {
                        su("pm disable-user --user 0 $p 2>/dev/null")
                        recordAction(snap, "pkg_disable", p, mapOf("enabled" to true), mapOf("enabled" to false), "Отключён $p")
                    }
                    onLog("Реклама и телеметрия ColorOS отключены")
                }
                "fix_contacts_google_role" -> {
                    su("cmd role add-role-holder android.app.role.DIALER com.google.android.dialer 2>/dev/null")
                    su("cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging 2>/dev/null")
                    onLog("Назначены роли DIALER / SMS для Google Телефон и Сообщения (если установлены)")
                }
                "fix_global_wearos_watch" -> {
                    su("pm disable-user --user 0 com.heytap.health 2>/dev/null")
                    recordAction(snap, "pkg_disable", "com.heytap.health", mapOf("enabled" to true), mapOf("enabled" to false), "Отключён HeyTap Health CN")
                    val wearPkgs = listOf("com.google.android.gms", "com.google.android.wearable.app", "com.google.android.apps.wear.companion", "com.samsung.android.app.watchmanager", "com.samsung.android.geargplugin", "com.samsung.android.waterplugin", "com.heytap.health.international")
                    for (p in wearPkgs) {
                        su("dumpsys deviceidle whitelist +$p 2>/dev/null; appops set $p RUN_IN_BACKGROUND allow 2>/dev/null; appops set $p RUN_ANY_IN_BACKGROUND allow 2>/dev/null; pm grant $p android.permission.POST_NOTIFICATIONS 2>/dev/null")
                    }
                    su("pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableService 2>/dev/null; pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableControlService 2>/dev/null; [ \"$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)\" = \"false\" ] && setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true")
                    onLog("Фикс Global-часов применён! Для полного снятия services_updater/cn.google.services установите Root-патч и перезагрузите телефон.")
                }
                "fix_bt_a2dp_wearcheck" -> {
                    val prev = su("getprop persist.sys.bluetooth.wearcheck_support").output
                    su("setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true")
                    recordAction(snap, "prop", "persist.sys.bluetooth.wearcheck_support", mapOf("value" to prev), mapOf("value" to "true"), "Фикс Bluetooth A2DP/HFP wearcheck_support=true")
                    onLog("persist.sys.bluetooth.wearcheck_support восстановлен в true (переподключите наушники или выполните мягкий ребут).")
                }
                "fix_external_desktop_safe" -> {
                    setSetting("global", "development_override_desktop_experience_features", "0", snap, "Защита лаунчера ColorOS: отключение AOSP Multi-Desk", onLog)
                    setSetting("global", "force_desktop_mode_on_external_displays", "1", snap, "Режим рабочего стола на внешнем дисплее", onLog)
                    setSetting("global", "enable_freeform_support", "1", snap, "Поддержка оконного режима (freeform)", onLog)
                    setSetting("global", "enable_non_resizable_multi_window", "1", snap, "Оконный режим для любых приложений", onLog)
                    setSetting("global", "force_resizable_activities", "1", snap, "Изменение размера окон", onLog)
                    setSetting("secure", "mirror_built_in_display", "0", snap, "Внешний монитор в режиме расширения", onLog)
                    su("setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true; setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true")
                    onLog("Безопасный режим внешнего монитора настроен (выполните мягкий ребут для enable_freeform_support).")
                }
            }
        }
    }

    fun applyNotifyBattery(pkgs: List<String>, action: String, onLog: (String) -> Unit) {
        val snap = createSnapshot()
        for (p in pkgs) {
            if (action == "notify_on" || action == "both") {
                su("pm grant '$p' android.permission.POST_NOTIFICATIONS 2>/dev/null; appops set '$p' POST_NOTIFICATION allow 2>/dev/null")
            }
            if (action == "notify_off") {
                su("appops set '$p' POST_NOTIFICATION ignore 2>/dev/null; pm revoke '$p' android.permission.POST_NOTIFICATIONS 2>/dev/null")
            }
            if (action == "battery_unrestrict" || action == "both") {
                su("dumpsys deviceidle whitelist +'$p' 2>/dev/null; appops set '$p' RUN_IN_BACKGROUND allow 2>/dev/null; appops set '$p' RUN_ANY_IN_BACKGROUND allow 2>/dev/null; am set-standby-bucket '$p' active 2>/dev/null")
            }
        }
        recordAction(snap, if (action == "battery_unrestrict") "battery" else "notify", "${pkgs.size}_apps", mapOf("action" to "default"), mapOf("action" to action), "$action для ${pkgs.size} приложений")
        onLog("Готово: $action применено к ${pkgs.size} приложениям")
    }

    fun downloadApkFromMirror(item: GlobalApkItem, baseUrl: String, onLog: (String) -> Unit): Boolean {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) {
            onLog("Не указан URL зеркала GitHub Releases для загрузки ${item.file}")
            return false
        }
        val urlStr = "$cleanBase/${item.file}"
        onLog("Скачиваю ${item.file} с $urlStr...")
        val localTmp = File.createTempFile("cg_dl_", ".apk")
        return try {
            val ok = if (RustBridge.isLoaded) {
                val r = RustBridge.nativeDownloadFile(urlStr, localTmp.absolutePath, 120)
                if (!r.startsWith("OK:")) {
                    onLog("Ошибка загрузки ${item.file}: ${r.removePrefix("ERR:")}")
                    false
                } else true
            } else {
                val conn = URL(urlStr).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                conn.instanceFollowRedirects = true
                if (conn.responseCode !in 200..299) {
                    onLog("Ошибка загрузки ${item.file}: HTTP ${conn.responseCode}")
                    false
                } else {
                    conn.inputStream.use { input -> FileOutputStream(localTmp).use { out -> input.copyTo(out) } }
                    true
                }
            }
            if (!ok) return false
            su("mkdir -p '$GLOBAL_APKS_DIR' && cp -f '${localTmp.absolutePath}' '${item.devicePath}' && chmod 644 '${item.devicePath}'")
            onLog("Загружен в ${item.devicePath}")
            true
        } catch (e: Exception) {
            onLog("Ошибка сети при загрузке ${item.file}: ${e.message}")
            false
        } finally {
            localTmp.delete()
        }
    }

    fun installGlobalApk(item: GlobalApkItem, disableCn: Boolean, githubMirror: String, snap: JSONObject, onLog: (String) -> Unit): Boolean {
        if (su("[ -f '${item.devicePath}' ] && echo YES").output != "YES") {
            if (!downloadApkFromMirror(item, githubMirror, onLog)) return false
        }
        val tmp = "/data/local/tmp/cg_inst.apk"
        var res = su("cp -f '${item.devicePath}' '$tmp' && pm install -r -g -d '$tmp'; RC=${'$'}?; rm -f '$tmp'; exit ${'$'}RC")
        if (res.code != 0 && res.output.contains("INSTALL_FAILED_CONFLICTING_PROVIDER") && item.cnPkg.isNotBlank() && disableCn) {
            onLog("Конфликт провайдера с ${item.cnPkg} — удаляю CN-версию для user 0 и повторяю...")
            su("pm uninstall -k --user 0 '${item.cnPkg}'")
            recordAction(snap, "pkg_remove", item.cnPkg, mapOf("installed" to true), mapOf("installed" to false), "Удаление CN-аналога ${item.cnPkg}")
            res = su("cp -f '${item.devicePath}' '$tmp' && pm install -r -g -d '$tmp'; RC=${'$'}?; rm -f '$tmp'; exit ${'$'}RC")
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

    fun installBundledFile(item: BundledFileItem, onLog: (String) -> Unit) {
        val path = item.path
        if (!item.existsLocally) {
            val urls = listOf(
                "https://github.com/Tsifrokayf/OP16HzUnlock-144-Hz-185-Hz-Unlock-for-OnePlus-16-15-ColorOS-17-/releases/latest/download/${item.name}",
                "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.0/${item.name}",
                "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.1.0/${item.name}",
                "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.0.0/${item.name}",
            )
            onLog("Скачиваю ${item.name} с GitHub Releases...")
            var downloaded = false
            var lastErr = ""
            for (url in urls) {
                val tmp = File.createTempFile("cg_dl_", if (item.isZip) ".zip" else ".apk")
                try {
                    val ok = if (RustBridge.isLoaded) {
                        val r = RustBridge.nativeDownloadFile(url, tmp.absolutePath, 180)
                        if (r.startsWith("OK:")) true else {
                            lastErr = r.removePrefix("ERR:")
                            false
                        }
                    } else {
                        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                        conn.connectTimeout = 20000
                        conn.readTimeout = 120000
                        conn.instanceFollowRedirects = true
                        conn.setRequestProperty("User-Agent", "ColorOS-Globalizer/1.2")
                        if (conn.responseCode !in 200..299) {
                            lastErr = "HTTP ${conn.responseCode}"
                            false
                        } else {
                            conn.inputStream.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
                            true
                        }
                    }
                    if (ok) {
                        su("mkdir -p '$BUNDLED_DIR' && cp -f '${tmp.absolutePath}' '$path'")
                        onLog("Скачано: ${item.name}")
                        downloaded = true
                        break
                    }
                } catch (e: Exception) {
                    lastErr = e.message ?: "Ошибка сети"
                } finally {
                    tmp.delete()
                }
            }
            if (!downloaded) {
                onLog("Ошибка скачивания ${item.name}: $lastErr")
                return
            }
        }
        if (item.isZip) {
            flashModulePath(path, item.name, onLog)
        } else {
            val tmp = "/data/local/tmp/cg_bundled.apk"
            val r = su("cp -f '$path' '$tmp' && pm install -r -g '$tmp'; RC=${'$'}?; rm -f '$tmp'; exit ${'$'}RC")
            onLog("${item.name}: ${r.output}")
            if (r.code == 0 && item.targetId == "dev.dunno.emula") {
                su(RustBridge.emulaPostInstallCmd())
                onLog("✓ Emula настроена автоматически: выданы WRITE_SECURE_SETTINGS, POST_NOTIFICATIONS, BLUETOOTH_CONNECT и добавлена в Doze whitelist.")
            }
        }
    }

    fun setDiagMode(enable: Boolean, onLog: (String) -> Unit) {
        val cfg = if (enable) "diag,adb" else "adb"
        val r = su("setprop sys.usb.config $cfg && getprop sys.usb.config")
        onLog(if (enable) "Qualcomm USB DIAG включён (${r.output}). Подключите телефон к ПК / WebUSB для разлока LTE/5G бэндов." else "USB возвращён в штатный режим (${r.output}).")
    }

    fun rebootDevice(mode: String, onLog: (String) -> Unit) {
        when (mode) {
            "soft" -> {
                onLog("⚡ Безопасная мягкая перезагрузка (ksud soft-reboot + сохранение Zygisk Next + зачистка дублей демонов)...")
                su(RustBridge.safeSoftRebootCmd())
            }
            "userspace" -> {
                onLog("⚡ Userspace Reboot...")
                su("svc power reboot userspace || setprop ctl.restart zygote")
            }
            else -> {
                onLog("🔁 Полная перезагрузка смартфона...")
                su("svc power reboot || reboot")
            }
        }
    }

    fun uninstallRootModule(moduleId: String, onLog: (String) -> Unit) {
        val safe = moduleId.replace(Regex("[^A-Za-z0-9._-]"), "")
        if (safe.isBlank()) return
        val cmd = if (RustBridge.isLoaded) {
            RustBridge.nativeUninstallModuleCmd(safe)
        } else {
            """
                for d in /data/adb/modules/$safe /data/adb/modules_update/$safe; do
                  [ -f "${'$'}d/uninstall.sh" ] && sh "${'$'}d/uninstall.sh" 2>/dev/null || true
                done
                if [ -x /data/adb/ksud ]; then /data/adb/ksud module uninstall '$safe' 2>/dev/null || true
                elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud module uninstall '$safe' 2>/dev/null || true
                elif [ -x /data/adb/apd ]; then /data/adb/apd module uninstall '$safe' 2>/dev/null || true; fi
                [ -d /data/adb/modules/$safe ] && touch /data/adb/modules/$safe/remove
                rm -rf /data/adb/modules_update/$safe 2>/dev/null || true
            """.trimIndent()
        }
        val r = su(cmd)
        if (!RustBridge.isLoaded && safe == "coloros_globalizer_patch") {
            su(
                "for p in /my_product/etc/permissions/oplus_google_cn_gms_features.xml " +
                    "/my_product/etc/permissions/oplus.feature.control_cn_gms.xml " +
                    "/my_product/etc/config/sys_gms_download_app_whitelist.xml " +
                    "/my_region/etc/extension/com.oplus.app-features.xml " +
                    "/my_region/etc/battery/sys_deviceidle_whitelist.xml; do umount -l \"\$p\" 2>/dev/null || true; done; " +
                    "am force-stop com.android.launcher"
            )
        }
        onLog("Модуль $safe удалён / помечен на удаление (перезагрузите смартфон для полной очистки). ${r.output.take(120)}")
    }

    fun uninstallBundledFile(item: BundledFileItem, onLog: (String) -> Unit) {
        if (item.targetId.isBlank()) {
            onLog("Неизвестный ID для ${item.name}")
            return
        }
        if (item.isZip) {
            uninstallRootModule(item.targetId, onLog)
        } else {
            val r = su("pm uninstall '${item.targetId}' 2>/dev/null || pm uninstall --user 0 '${item.targetId}'")
            onLog("Удаление ${item.name} (${item.targetId}): ${r.output.ifBlank { "OK" }}")
        }
    }

    private fun flashModulePath(srcPath: String, displayName: String, onLog: (String) -> Unit): Boolean {
        val dst = "/sdcard/Download/$displayName"
        su("cp -f '$srcPath' '$dst'")
        val installer = when {
            su("[ -x /data/adb/ksud ] && echo OK").output.isNotBlank() -> "/data/adb/ksud module install '$dst'"
            su("[ -x /data/adb/ksu/bin/ksud ] && echo OK").output.isNotBlank() -> "/data/adb/ksu/bin/ksud module install '$dst'"
            su("command -v magisk && echo OK").output.isNotBlank() -> "magisk --install-module '$dst'"
            su("[ -x /data/adb/apd ] && echo OK").output.isNotBlank() -> "/data/adb/apd module install '$dst'"
            else -> null
        }
        if (installer == null) {
            onLog("Модуль сохранён в $dst — прошейте его в KernelSU-Next / Magisk.")
            return true
        }
        val r = su(installer)
        onLog(r.output)
        return r.code == 0
    }

    fun buildAndInstallOverlayZip(items: List<GlobalApkItem>, onLog: (String) -> Unit): Boolean {
        val outZip = File.createTempFile("ColorOS-Globalizer-GlobalApps", ".zip")
        if (RustBridge.isLoaded) {
            val r = RustBridge.nativeBuildOverlayZip(outZip.absolutePath, RustBridge.buildOverlayItemsJson(items), "")
            if (r == "OK") {
                val ok = flashModulePath(outZip.absolutePath, "ColorOS-Globalizer-GlobalApps.zip", onLog)
                outZip.delete()
                if (ok) onLog("🦀 Overlay ZIP (Rust Core) установлен! Перезагрузите смартфон для применения.")
                return ok
            } else {
                onLog("Rust Overlay builder fallback: $r")
            }
        }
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
            fun putStr(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            putStr("module.prop", "id=coloros_global_apks_overlay\nname=ColorOS 17 Global APKs Overlay\nversion=v1.0\nversionCode=100\nauthor=ColorOS Globalizer\ndescription=Systemless Global ColorOS 17 APKs (${items.size} apps)\n")
            putStr("customize.sh", custLines.joinToString("\n") + "\n")
            putStr("apply.sh", applyLines.joinToString("\n") + "\n")
            putStr("post-fs-data.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("service.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("skip_mount", "")
        }
        val ok = flashModulePath(outZip.absolutePath, "ColorOS-Globalizer-GlobalApps.zip", onLog)
        outZip.delete()
        if (ok) onLog("Overlay ZIP установлен! Перезагрузите смартфон для применения.")
        return ok
    }

    fun buildAndInstallRootPatch(gms: Boolean, wearos: Boolean, discover: Boolean, globalDoze: Boolean, globalFeatures: Boolean, desktop: Boolean, carrier: Boolean, onLog: (String) -> Unit): Boolean {
        val outZip = File.createTempFile("ColorOS-Globalizer-RootPatch", ".zip")
        if (RustBridge.isLoaded) {
            val dozeOverride = "$CONFIGS_DIR/global_deviceidle_whitelist.xml"
            val r = RustBridge.nativeBuildRootPatchZip(
                outZip.absolutePath,
                gms,
                wearos,
                discover,
                globalDoze,
                globalFeatures,
                desktop,
                carrier,
                dozeOverride,
            )
            if (r == "OK") {
                val ok = flashModulePath(outZip.absolutePath, "ColorOS-Globalizer-RootPatch.zip", onLog)
                outZip.delete()
                if (ok) {
                    su("if [ -f /data/adb/modules_update/coloros_globalizer_patch/apply.sh ]; then sh /data/adb/modules_update/coloros_globalizer_patch/apply.sh; elif [ -f /data/adb/modules/coloros_globalizer_patch/apply.sh ]; then sh /data/adb/modules/coloros_globalizer_patch/apply.sh; fi; am force-stop com.android.launcher")
                    onLog("🦀 Root-патч v1.5 (Rust Core) установлен и применён на лету! (Для сброса кеша Wear OS в PackageManager перезагрузите смартфон.)")
                }
                return ok
            } else {
                onLog("Rust RootPatch builder fallback: $r")
            }
        }
        val apply = mutableListOf(
            "#!/system/bin/sh",
            "MODDIR=\"\${0%/*}\"",
            "PATH=/data/adb/ksu/bin:/data/adb/ap/bin:/system/bin:\$PATH",
            "bind_one() { SRC=\"\$1\"; DST=\"\$2\"; [ -f \"\$SRC\" ] && [ -f \"\$DST\" ] || return 0; chmod 0644 \"\$SRC\"; chown 0:0 \"\$SRC\"; chcon u:object_r:system_file:s0 \"\$SRC\" 2>/dev/null || true; umount -l \"\$DST\" 2>/dev/null || umount \"\$DST\" 2>/dev/null || true; mount --bind \"\$SRC\" \"\$DST\" 2>/dev/null || true; mount -o remount,bind,ro \"\$DST\" 2>/dev/null || true; }",
        )
        if (gms || wearos) {
            apply.add("bind_one \"\$MODDIR/files/oplus_google_cn_gms_features.xml\" \"/my_product/etc/permissions/oplus_google_cn_gms_features.xml\"")
            apply.add("bind_one \"\$MODDIR/files/oplus.feature.control_cn_gms.xml\" \"/my_product/etc/permissions/oplus.feature.control_cn_gms.xml\"")
            apply.add("bind_one \"\$MODDIR/files/sys_gms_download_app_whitelist.xml\" \"/my_product/etc/config/sys_gms_download_app_whitelist.xml\"")
            apply.add("setprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true")
            apply.add("command -v resetprop >/dev/null 2>&1 && resetprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true")
        }
        if (wearos) {
            apply.add("for f in /product/etc/permissions/cn.google.services.xml /system/etc/permissions/cn.google.services.xml /system_ext/etc/permissions/cn.google.services.xml /my_product/etc/permissions/cn.google.services.xml; do bind_one \"\$MODDIR/files/empty_permissions.xml\" \"\$f\"; done")
            apply.add("[ \"\$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)\" = \"false\" ] && setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true")
            apply.add("pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableService 2>/dev/null || true")
            apply.add("pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableControlService 2>/dev/null || true")
        }
        if (discover || globalFeatures) {
            apply.add("[ -d /data/adb/modules/GoogleNewsOnCOS16 ] && touch /data/adb/modules/GoogleNewsOnCOS16/disable 2>/dev/null || true")
            apply.add("REG_XML=\"/my_region/etc/extension/com.oplus.app-features.xml\"")
            apply.add("TMP_XML=\"\$MODDIR/files/patched_region_features.xml\"")
            apply.add("umount -l \"\$REG_XML\" 2>/dev/null || umount \"\$REG_XML\" 2>/dev/null || true")
            apply.add("if [ -f \"\$REG_XML\" ]; then")
            apply.add("  grep -v '</extend_features>' \"\$REG_XML\" > \"\$TMP_XML\"")
            if (discover) {
                apply.add("  if grep -q 'com.android.launcher.REGION_NAME' \"\$TMP_XML\"; then sed -E 's/(com\\.android\\.launcher\\.REGION_NAME[^>]*args=\"String:)[^\"]*(\")/\\1IN\\2/g' \"\$TMP_XML\" > \"\$TMP_XML.1\" && mv \"\$TMP_XML.1\" \"\$TMP_XML\"; else printf '\\t<app_feature name=\"com.android.launcher.REGION_NAME\" args=\"String:IN\"/>\\n' >> \"\$TMP_XML\"; fi")
            }
            if (globalFeatures) {
                apply.add("  if ! grep -q 'enable_non_primary_sa_switch' \"\$TMP_XML\"; then printf '\\t<app_feature name=\"com.android.phone.simsettings.enable_non_primary_sa_switch\" args=\"boolean:true\"/>\\n' >> \"\$TMP_XML\"; fi")
                apply.add("  if ! grep -q 'com.oplus.aimemory.asr_server_supported_languages' \"\$TMP_XML\" && [ -f \"\$MODDIR/files/global_ai_langs.xml\" ]; then cat \"\$MODDIR/files/global_ai_langs.xml\" >> \"\$TMP_XML\"; fi")
            }
            apply.add("  printf '</extend_features>\\n' >> \"\$TMP_XML\"")
            apply.add("  bind_one \"\$TMP_XML\" \"\$REG_XML\"")
            apply.add("fi")
        }
        if (globalDoze) {
            apply.add("if [ -f '$CONFIGS_DIR/global_deviceidle_whitelist.xml' ]; then cp -f '$CONFIGS_DIR/global_deviceidle_whitelist.xml' \"\$MODDIR/files/sys_deviceidle_whitelist.xml\"; fi")
            apply.add("bind_one \"\$MODDIR/files/sys_deviceidle_whitelist.xml\" \"/my_region/etc/battery/sys_deviceidle_whitelist.xml\"")
        }
        if (desktop) {
            apply.add("setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true")
            apply.add("setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true")
            apply.add("command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true")
            apply.add("command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true")
        }
        if (carrier) {
            apply.add("for p in persist.dbg.ims_volte_enable persist.dbg.volte_avail_ovr persist.dbg.vt_avail_ovr persist.dbg.wfc_avail_ovr; do setprop \"\$p\" 1 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop \"\$p\" 1 2>/dev/null || true; done")
        }
        val uninstallSh = "#!/system/bin/sh\nfor p in /my_product/etc/permissions/oplus_google_cn_gms_features.xml /my_product/etc/permissions/oplus.feature.control_cn_gms.xml /my_product/etc/config/sys_gms_download_app_whitelist.xml /my_region/etc/extension/com.oplus.app-features.xml /my_region/etc/battery/sys_deviceidle_whitelist.xml; do umount -l \"\$p\" 2>/dev/null || true; done\n"
        ZipOutputStream(FileOutputStream(outZip)).use { z ->
            fun putStr(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
            putStr("module.prop", "id=coloros_globalizer_patch\nname=ColorOS Globalizer Root Patch\nversion=v1.5\nversionCode=150\nauthor=ColorOS Globalizer\ndescription=ColorOS Globalizer Android Root Patch v1.5\n")
            putStr("customize.sh", "#!/system/bin/sh\nmkdir -p \$MODPATH/files\nchmod 0755 \$MODPATH/apply.sh \$MODPATH/post-fs-data.sh \$MODPATH/service.sh \$MODPATH/boot-completed.sh \$MODPATH/uninstall.sh\n")
            putStr("apply.sh", apply.joinToString("\n") + "\n")
            putStr("post-fs-data.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("service.sh", "#!/system/bin/sh\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("boot-completed.sh", "#!/system/bin/sh\nsleep 5\nsh \"\${0%/*}/apply.sh\"\n")
            putStr("uninstall.sh", uninstallSh)
            putStr("skip_mount", "")
            putStr("files/oplus_google_cn_gms_features.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<permissions>\n    <feature name=\"com.google.android.feature.GOOGLE_BUILD\" />\n    <feature name=\"com.google.android.feature.GOOGLE_EXPERIENCE\" />\n    <feature name=\"com.google.android.feature.EXCHANGE_6_2\" />\n    <feature name=\"com.google.android.paid.chrome\" />\n    <feature name=\"com.google.android.paid.gms\" />\n    <feature name=\"com.google.android.feature.TURBO_PRELOAD\" />\n    <feature name=\"com.google.android.feature.WELLBEING\" />\n</permissions>\n")
            putStr("files/oplus.feature.control_cn_gms.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<oplus-config>\n    <oplus-feature name=\"oplus.software.display_extended_mode\" />\n</oplus-config>\n")
            putStr("files/sys_gms_download_app_whitelist.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<config>\n    <version>20260515</version>\n    <core_app pkg=\"com.google.android.gms\" />\n    <enable_component pkg=\"com.google.android.gms.accountsettings.mg.ui.main.MainActivity\" />\n    <switch value=\"enable\" />\n</config>\n")
            putStr("files/empty_permissions.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<permissions>\n</permissions>\n")
            putStr("files/global_ai_langs.xml", "\t<app_feature name=\"com.oplus.aimemory.asr_server_supported_languages\">\n\t\t<StringList args=\"en-US\"/>\n\t\t<StringList args=\"en-GB\"/>\n\t\t<StringList args=\"ru-RU\"/>\n\t\t<StringList args=\"de-DE\"/>\n\t\t<StringList args=\"fr-FR\"/>\n\t\t<StringList args=\"es-ES\"/>\n\t\t<StringList args=\"zh-CN\"/>\n\t</app_feature>\n")
        }
        val ok = flashModulePath(outZip.absolutePath, "ColorOS-Globalizer-RootPatch.zip", onLog)
        outZip.delete()
        if (ok) {
            su("if [ -f /data/adb/modules_update/coloros_globalizer_patch/apply.sh ]; then sh /data/adb/modules_update/coloros_globalizer_patch/apply.sh; elif [ -f /data/adb/modules/coloros_globalizer_patch/apply.sh ]; then sh /data/adb/modules/coloros_globalizer_patch/apply.sh; fi; am force-stop com.android.launcher")
            onLog("Root-патч установлен и применён на лету! (Для сброса кеша Wear OS в PackageManager перезагрузите смартфон.)")
        }
        return ok
    }

    fun rollbackSnapshot(path: String, onLog: (String) -> Unit) {
        val raw = su("cat '$path' 2>/dev/null").output
        if (raw.isBlank()) { onLog("Не удалось прочитать снимок"); return }
        val j = JSONObject(raw)
        val acts = j.optJSONArray("actions") ?: JSONArray()
        for (i in acts.length() - 1 downTo 0) {
            val a = acts.getJSONObject(i)
            val kind = a.optString("kind")
            val target = a.optString("target")
            val before = a.optJSONObject("before") ?: JSONObject()
            when (kind) {
                "pkg_disable", "pkg_remove" -> { su("pm install-existing --user 0 '$target' 2>/dev/null; pm enable '$target' 2>/dev/null"); onLog("[Откат пакета] $target восстановлен") }
                "pkg_install" -> { su("pm uninstall --user 0 '$target' 2>/dev/null"); onLog("[Откат APK] $target удалён") }
                "setting" -> {
                    val parts = target.split(":", limit = 2)
                    if (parts.size == 2) {
                        val oldVal = before.optString("value", "null")
                        if (oldVal == "null" || oldVal.isBlank()) su("settings delete ${parts[0]} ${parts[1]}")
                        else su("settings put ${parts[0]} ${parts[1]} '$oldVal'")
                        onLog("[Откат настройки] $target <- $oldVal")
                    }
                }
                "root_mount" -> { su("umount '$target' 2>/dev/null; am force-stop com.android.launcher"); onLog("[Откат mount] umount $target") }
            }
        }
        onLog("Откат снимка ${j.optString("id")} завершён.")
    }

    fun runPreset(preset: String, githubMirror: String, state: LiveFullState?, onLog: (String) -> Unit) {
        when (preset) {
            "balanced" -> {
                val preloads = state?.debloatItems?.filter { it.status == "enabled" && it.recommended }?.map { it.pkg }.orEmpty()
                if (preloads.isNotEmpty()) debloatBatch(preloads, "disable", onLog)
                applyTweaks(listOf("disable_apk_verifier", "global_search_dots", "disable_power_breeno", "side_swipe_disable_cn_feed", "fix_gms_and_aa", "disable_cn_telemetry_ads"), onLog)
                val imp = state?.userApps?.filter { it.important }?.map { it.pkg }.orEmpty()
                if (imp.isNotEmpty()) applyNotifyBattery(imp, "both", onLog)
                onLog("Сбалансированный профиль применён!")
            }
            "max_noroot" -> {
                val pre = state?.debloatItems?.filter { it.status == "enabled" && it.kind == "preload" }?.map { it.pkg }.orEmpty()
                val sys = state?.debloatItems?.filter { it.status == "enabled" && it.kind == "system" }?.map { it.pkg }.orEmpty()
                if (pre.isNotEmpty()) debloatBatch(pre, "remove", onLog)
                if (sys.isNotEmpty()) debloatBatch(sys, "disable", onLog)
                applyTweaks(listOf("disable_apk_verifier", "global_search_dots", "disable_power_breeno", "side_swipe_disable_cn_feed", "fix_gms_and_aa", "disable_cn_telemetry_ads", "fix_link_to_windows", "fix_nfc_mirpay", "fix_contacts_google_role"), onLog)
                val all = state?.userApps?.map { it.pkg }.orEmpty()
                if (all.isNotEmpty()) applyNotifyBattery(all, "both", onLog)
                onLog("Профиль «Максимум» применён!")
            }
            "unlock_prep" -> {
                for ((pkg, title) in UNLOCK_SERVICES) {
                    if (pkg == "com.coloros.deeptesting") continue
                    su("pm install-existing --user 0 '$pkg' 2>/dev/null; pm enable '$pkg' 2>/dev/null")
                    onLog("[Сервис] $title ($pkg): активен")
                }
                if (su("[ -f '$BUNDLED_DIR/DeepTesting.apk' ] && echo OK").output == "OK") {
                    val r = su("cp -f '$BUNDLED_DIR/DeepTesting.apk' /data/local/tmp/dt.apk && pm install -r -g /data/local/tmp/dt.apk; rm -f /data/local/tmp/dt.apk")
                    onLog("DeepTesting.apk: ${r.output}")
                }
                applyNotifyBattery(listOf("com.coloros.deeptesting", "com.oplus.account", "com.heytap.vip", "com.heytap.mcs"), "both", onLog)
                onLog("Подготовка к разблокировке загрузчика завершена!")
            }
            "notify_all" -> {
                val all = state?.userApps?.map { it.pkg }.orEmpty()
                if (all.isNotEmpty()) applyNotifyBattery(all, "both", onLog)
            }
            "global_apps_full" -> {
                su("pm uninstall com.xiaomi.calendar 2>/dev/null")
                val snap = createSnapshot()
                val pack = (state?.globalPack ?: emptyList()).filter { it.pkg in RECOMMENDED_GLOBAL_PKGS }
                val needOverlay = mutableListOf<GlobalApkItem>()
                for (it in pack) {
                    val ok = installGlobalApk(it, disableCn = true, githubMirror = githubMirror, snap = snap, onLog = onLog)
                    if (!ok) needOverlay.add(it)
                }
                if (needOverlay.isNotEmpty()) {
                    onLog("Для ${needOverlay.size} системных APK собираю Root Overlay ZIP...")
                    buildAndInstallOverlayZip(needOverlay, onLog)
                }
                onLog("Полная замена CN → Global завершена!")
            }
        }
    }
}
