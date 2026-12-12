use serde::{Deserialize, Serialize};
use std::collections::HashMap;

pub const APP_VERSION_NAME: &str = "1.2.0";
pub const APP_VERSION_CODE: i32 = 120;
pub const ROOT_PATCH_VERSION: &str = "v1.5";
pub const ROOT_PATCH_VERSION_CODE: i32 = 150;

pub const GITHUB_GLOBAL_APKS_MIRROR: &str =
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v17.0.1.203";
pub const GITHUB_BUNDLED_MIRRORS: &[&str] = &[
    "https://github.com/Tsifrokayf/OP16HzUnlock-144-Hz-185-Hz-Unlock-for-OnePlus-16-15-ColorOS-17-/releases/latest/download",
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.0",
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.1.0",
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.0.0",
];
pub const MANIFEST_URLS: &[&str] = &[
    "https://tsifrokayf.github.io/ColorOS-Globalizer/updates.json",
    "https://raw.githubusercontent.com/Tsifrokayf/ColorOS-Globalizer/main/docs/updates.json",
];

pub const RECOMMENDED_GLOBAL_PACK_PKGS: &[&str] = &[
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
];

pub const CN_PRELOADS: &[(&str, &str, &str)] = &[
    ("com.qiyi.video", "iQIYI · видео", "Китайский видеосервис"),
    ("com.baidu.searchbox", "Baidu · поиск", "Китайский поисковик"),
    ("com.baidu.BaiduMap", "Baidu Maps", "Китайские карты"),
    ("com.baidu.netdisk", "Baidu Netdisk", "Китайское облако"),
    ("tv.danmaku.bili", "Bilibili · видео", "Китайский видеохостинг"),
    ("com.sdu.didi.psnger", "DiDi · такси", "Китайский сервис такси"),
    ("com.larus.nova", "Doubao · ИИ", "Китайский ИИ-помощник"),
    ("com.ss.android.ugc.aweme", "Douyin", "Китайский TikTok"),
    ("com.xs.fm", "Fanqie Audio", "Китайские аудиокниги"),
    ("com.dragon.read", "Fanqie Books", "Китайские книги"),
    ("com.phoenix.read", "Hongguo", "Китайские сериалы"),
    ("com.jingdong.app.mall", "JD.com", "Китайский маркетплейс"),
    ("com.ss.android.article.news", "Toutiao", "Китайские новости"),
    ("com.smile.gifmaker", "Kuaishou", "Китайские короткие видео"),
    ("com.quark.browser", "Quark Browser", "Китайский браузер"),
    ("com.sankuai.meituan", "Meituan", "Китайская доставка"),
    ("com.xunmeng.pinduoduo", "Pinduoduo", "Китайский маркетплейс"),
    ("com.aliyun.tongyi", "Qianwen · ИИ", "Китайский ИИ-помощник"),
    ("com.tencent.mtt", "QQ Browser", "Китайский браузер"),
    ("com.taobao.taobao", "Taobao", "Китайский маркетплейс"),
    ("com.tencent.qqlive", "Tencent Video", "Китайский видеосервис"),
    ("com.tongcheng.android", "Tongcheng", "Китайские путешествия"),
    ("com.taobao.idlefish", "Xianyu", "Китайская барахолка"),
    ("com.xingin.xhs", "Rednote (Xiaohongshu)", "Китайская соцсеть"),
    ("com.sina.weibo", "Weibo", "Китайская соцсеть"),
    ("com.eg.android.AlipayGphone", "Alipay", "Китайские платежи"),
    ("com.heytap.book", "HeyTap Books", "Китайский книжный магазин"),
    ("com.nearme.gamecenter", "Game Center CN", "Китайский игровой магазин"),
    ("com.oneplus.bbs", "Сообщество OnePlus CN", "Китайский форум OnePlus"),
    ("com.oppo.store", "OPPO Store CN", "Китайский магазин OPPO"),
    ("com.oplus.play", "Быстрые игры ColorOS", "Китайские мини-игры"),
];

pub const CN_SYSTEM_BLOAT: &[(&str, &str, &str, bool)] = &[
    ("com.coloros.assistantscreen", "Breeno Feed (левый экран)", "Китайская лента при свайпе вправо на рабочем столе", true),
    ("com.heytap.speechassist", "Breeno Voice (ассистент)", "Китайский голосовой помощник Breeno", true),
    ("com.oplus.ovoicemanager.wakeup", "Голосовая активация Breeno", "Пробуждение Breeno голосом и в авто", true),
    ("com.coloros.karaoke", "Караоке ColorOS", "Китайские системные эффекты караоке", true),
    ("com.oplus.ocar", "Car Connect CN", "Китайский автоинтерфейс (не Android Auto)", true),
    ("com.heytap.opluscarlink", "CarLink CN", "Китайский CarLink для авто", true),
    ("com.oplus.cardigitalkey", "Цифровой автоключ CN", "Китайский сервис цифровых ключей авто", true),
    ("com.heytap.browser", "Браузер HeyTap CN", "Китайский системный браузер с рекламой", true),
    ("com.heytap.yoli", "Видео HeyTap CN", "Китайский онлайн-видеоплеер", true),
    ("com.heytap.music", "Музыка HeyTap CN", "Китайский музыкальный сервис", true),
    ("com.oplus.appdetail", "Проверяльщик APK (AppDetail)", "Навязчивая китайская проверка при установке APK", true),
    ("com.oplus.stdsp", "StdCore / Защита установки CN", "Компонент китайской проверки установки приложений", false),
    ("com.heytap.pictorial", "Журнал обоев (Pictorial)", "Смена обоев блокировки с китайскими карточками", false),
    ("com.oplus.statistics.rom", "Телеметрия ColorOS", "Сбор и отправка статистики на китайские серверы", true),
    ("com.oplus.logkit", "LogKit CN", "Отправка системных логов в Китай", true),
    ("com.oplus.crashbox", "CrashBox CN", "Отправка отчётов о сбоях в Китай", true),
    ("com.oplus.commercial", "Рекламная служба ColorOS", "Рекомендации и рекламные баннеры в системе", true),
    ("com.heytap.themestore", "Магазин тем CN", "Китайский магазин тем (отключать только если не нужен)", false),
    ("com.finshell.wallet", "FinShell Wallet CN", "Китайский кошелёк (может мешать Mir Pay / T-Pay по NFC)", false),
    ("com.unionpay.tsmservice", "UnionPay TSM", "Платёжный компонент UnionPay (может мешать NFC в РФ)", false),
    ("com.oplus.heysynergy", "HeySynergy / PC Connect CN", "Китайский перехватчик связи с ПК (мешает Link to Windows)", false),
    ("com.coloros.smartdrive", "Режим вождения CN", "Китайский режим вождения", true),
    ("com.redteamobile.roaming", "ORoaming CN", "Китайский виртуальный роуминг", true),
    ("com.oplus.childrenspace", "Детский режим CN", "Китайский детский контроль", false),
];

pub const KEEP_PROTECTED: &[(&str, &str)] = &[
    ("com.android.launcher", "Рабочий стол и индикатор страниц."),
    ("com.heytap.quicksearchbox", "Нужен для глобального поиска по точкам."),
    ("com.heytap.vip", "Служба аккаунтов OPPO/OnePlus."),
    ("com.heytap.cloud", "Синхронизация и бэкапы OPPO."),
    ("com.heytap.market", "Может открывать ссылки на системные обновления."),
    ("com.oplus.account", "Аккаунт производителя."),
    ("com.coloros.alarmclock", "Будильники и таймеры."),
    ("com.coloros.backuprestore", "Резервное копирование и перенос данных."),
    ("com.coloros.filemanager", "Штатный файловый менеджер."),
    ("com.oplus.consumerIRApp", "ИК-пульт для бытовой техники."),
    ("com.oplus.phonemanagerlite", "Системное управление устройством."),
];

pub const UNLOCK_ACCOUNT_SERVICES: &[(&str, &str)] = &[
    ("com.oplus.account", "Аккаунт OPPO / OnePlus (основной сервис входа)"),
    ("com.heytap.vip", "Служба HeyTap VIP / верификация аккаунта"),
    ("com.heytap.cloud", "Облако HeyTap (привязка устройства к аккаунту)"),
    ("com.heytap.openid", "HeyTap OpenID (авторизация токенов Deep Testing)"),
    ("com.heytap.htms", "HeyTap Mobile Services (фоновая авторизация)"),
    ("com.heytap.mcs", "HeyTap Push / MCS (уведомление об одобрении заявки)"),
    ("com.heytap.market", "Магазин HeyTap (обновление системных компонентов входа)"),
    ("com.coloros.findmyphone", "Поиск устройства (привязка IMEI/аккаунта)"),
    ("com.oplus.ota", "Служба обновлений OTA (проверка версии прошивки для Deep Testing)"),
    ("com.oplus.sau", "System App Update (SAU)"),
    ("com.oplus.sauhelper", "SAU Helper"),
    ("com.coloros.deeptesting", "Deep Testing (заявка на разблокировку загрузчика)"),
];

pub const IMPORTANT_APPS: &[&str] = &[
    "org.telegram.messenger",
    "org.telegram.messenger.web",
    "org.thunderdog.challegram",
    "com.radolyn.ayugram",
    "com.whatsapp",
    "com.vkontakte.android",
    "com.vk.im",
    "com.google.android.gm",
    "ru.mail.mailapp",
    "ru.yandex.mail",
    "ru.sberbankmobile",
    "com.idamob.tinkoff.android",
    "ru.alfabank.mobile.android",
    "ru.vtb24.mobilebanking.android",
    "ru.gazprombank.android.mobilebank.app",
    "ru.ozon.fintech.finance",
    "ru.nspk.mirpay",
    "ru.rostel",
    "ru.gosuslugi.goskey",
    "com.microsoft.todos",
    "com.microsoft.appmanager",
    "com.google.android.apps.messaging",
    "com.google.android.dialer",
    "com.google.android.contacts",
    "com.discord",
];

/// (filename, kind: "apk"|"zip", target: pkg or ksu_module_id, description)
pub const BUNDLED_TARGETS: &[(&str, &str, &str, &str)] = &[
    ("OP16HzUnlock-2.24.apk", "apk", "com.op16.hzunlock", "OP15/16 Hz Unlock v2.24 (LSPosed/Vector): универсальный анлок 120–200 Гц для OnePlus (AA601 + AD296 BOE + AA688) + авто-LTPO 1 Гц из коробки + эко-рендер + keyguard + Умный YouTube"),
    ("UfoHzTest-1.2.apk", "apk", "com.op16.ufohztest", "UFO Hz Test v1.2 (без Root): нативный TestUFO-тест реальной частоты VSYNC/TE, пропусков кадров и чёткости"),
    ("Emula-Phone-1.0.53-build73.apk", "apk", "dev.dunno.emula", "Emula v1.0.53 (NFC-A UID эмулятор без Root) + авто-выдача WRITE_SECURE_SETTINGS и Doze whitelist"),
    ("OP16DesktopMode-1.1.apk", "apk", "com.op16.desktopmode", "OP16 Desktop Mode v1.1 (LSPosed/Vector): расширенный экран для USB-C/HDMI с защитой Display #0 от краша ColorOS 17"),
    ("OP16WirelessAdb-1.1.apk", "apk", "com.op16.wirelessadb", "OP16 Wireless ADB v1.1 (LSPosed/Vector): авто-включение Wi-Fi ADB при загрузке и авто-доверие сетей"),
    ("DeepTesting.apk", "apk", "com.coloros.deeptesting", "Заявка на разблокировку загрузчика OnePlus"),
    ("LSPosed-v2.0.2-7668-release.zip", "zip", "zygisk_lsposed", "LSPosed Zygisk-модуль (не включайте одновременно с zygisk_vector)"),
    ("Lsposed-manager.apk", "apk", "org.lsposed.manager", "Менеджер LSPosed"),
    ("LuckyTool_v1.3.4.20950.apk", "apk", "com.luckyzyx.luckytool", "LSPosed-модуль тонкой настройки ColorOS"),
    ("Oplus+Assistant+Hook.apk", "apk", "com.xdreamllc.oplus", "Перехватчик ассистента для Google / Gemini"),
    ("ColorOS+AOD+Hook.apk", "apk", "com.laker.colorosaodhook", "LSPosed-модуль: уведомления любых приложений на AOD"),
    ("AddOn-GoogleNews.zip", "zip", "GoogleNewsOnCOS16", "Модуль Google Discover (только ColorOS 15/16 — для ColorOS 17 используйте RootPatch!)"),
    ("bindhosts.zip", "zip", "bindhosts", "Systemless hosts (блокировка рекламы, KSU/Magisk/APatch)"),
    ("ASB-V32.zip", "zip", "AutoSystemBoost", "AutoSystemBoost V32 — профили производительности и автономности"),
    ("HapticControlV1.1.zip", "zip", "HapticControl", "Тонкая настройка виброотклика с WebUI (@OnePlusMod)"),
    ("volumealert_bypass.zip", "zip", "volumealert_bypass", "Отключение предупреждения о высокой громкости в наушниках"),
    ("devname.zip", "zip", "changename15", "Подмена маркетингового имени устройства (OnePlus 15)"),
    ("BootAnimation_glitch.zip", "zip", "BootAnimation", "Кастомная Glitch-анимация загрузки (@oneplusmod, 65 MB)"),
    ("ColorOS-Globalizer-RootPatch.zip", "zip", "coloros_globalizer_patch", "Полный Root-патч v1.5"),
    ("ColorOS-Globalizer-GlobalApps.zip", "zip", "coloros_global_apks_overlay", "Overlay Global ColorOS 17 APK"),
    ("ColorOS-Globalizer-1.1.0.apk", "apk", "com.kostubet.globalizer", "ColorOS Globalizer Android APK v1.1.0"),
    ("ColorOS-Globalizer-1.0.0.apk", "apk", "com.kostubet.globalizer", "ColorOS Globalizer Android APK"),
];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TweakDef {
    pub id: String,
    pub title: String,
    pub category: String,
    pub description: String,
    pub requires_root: bool,
    pub recommended: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChinaGlobalPair {
    pub id: String,
    pub title: String,
    pub cn_pkg: String,
    pub global_pkg: String,
    pub hint: String,
    #[serde(default)]
    pub safe_keep_cn: bool,
}

pub fn global_tweaks() -> Vec<TweakDef> {
    vec![
        TweakDef {
            id: "disable_apk_verifier".into(),
            title: "Отключить китайский проверяльщик установки APK".into(),
            category: "Ограничения и безопасность".into(),
            description: "Отключает проверку APK (package_verifier_enable=0, verifier_verify_adb_installs=0, oplus_app_install_check=0) и замораживает com.oplus.appdetail.".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "global_search_dots".into(),
            title: "Глобальный поиск по нажатию на точки рабочего стола".into(),
            category: "Рабочий стол и кнопки".into(),
            description: "Включает supportIndicatorEntryMenu=1 и настраивает ярлык индикатора страниц на «Глобальный поиск».".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "disable_power_breeno".into(),
            title: "Отключить вызов Breeno на удержании кнопки питания".into(),
            category: "Рабочий стол и кнопки".into(),
            description: "Выключает speech_assist_power_wakeup=0 — удержание кнопки питания больше не запускает китайского помощника Breeno.".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "side_swipe_disable_cn_feed".into(),
            title: "Боковой свайп: убрать китайский Breeno Feed (без Root)".into(),
            category: "Боковой экран (Лента)".into(),
            description: "Отключает китайский экран Breeno Feed (com.coloros.assistantscreen) при свайпе вправо.".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "side_swipe_google_discover_root".into(),
            title: "Боковой свайп: включить Google Ленту / Discover (Root / Temp-Root)".into(),
            category: "Боковой экран (Лента)".into(),
            description: "Подменяет com.android.launcher.REGION_NAME=IN через bind-mount /my_region/etc/extension/com.oplus.app-features.xml и перезапускает лаунчер.".into(),
            requires_root: true,
            recommended: false,
        },
        TweakDef {
            id: "fix_gms_and_aa".into(),
            title: "Активировать Google Сервисы (GMS) + фон для Android Auto".into(),
            category: "Google и Сервисы".into(),
            description: "Включает системный переключатель GMS, добавляет Google Play Services / GSF / Android Auto в белый список Doze.".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "fix_link_to_windows".into(),
            title: "Link to Windows (Связь с ПК): снять китайский перехват".into(),
            category: "Google и Сервисы".into(),
            description: "Отключает китайский HeySynergy (com.oplus.heysynergy), снимает ограничения батареи и включает разрешения для Link to Windows.".into(),
            requires_root: false,
            recommended: false,
        },
        TweakDef {
            id: "fix_nfc_mirpay".into(),
            title: "NFC-оплата (Mir Pay / Sber Pay / T-Pay): убрать конфликт с FinShell".into(),
            category: "Платежи и NFC".into(),
            description: "Включает nfc_payment_foreground=1 и отключает китайские FinShell Wallet / UnionPay TSM.".into(),
            requires_root: false,
            recommended: false,
        },
        TweakDef {
            id: "disable_cn_telemetry_ads".into(),
            title: "Отключить китайскую рекламу и телеметрию ColorOS".into(),
            category: "Приватность".into(),
            description: "Выключает рекламные флаги ColorOS (oplus_customize_ad_switch=0) и отключает службы статистики/логов.".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "fix_contacts_google_role".into(),
            title: "Назначить Google Телефон / Сообщения по умолчанию (если установлены)".into(),
            category: "Контакты и Звонки".into(),
            description: "Переключает системные роли DIALER и SMS на Google Phone / Google Messages.".into(),
            requires_root: false,
            recommended: false,
        },
        TweakDef {
            id: "fix_global_wearos_watch".into(),
            title: "Фикс подключения Global-часов (Wear OS / Galaxy Watch / OnePlus Watch / Pixel Watch)".into(),
            category: "Часы и Wear OS".into(),
            description: "Отключает HeyTap Health CN, включает GMS WearableService и добавляет приложения часов в Doze whitelist.".into(),
            requires_root: false,
            recommended: true,
        },
        TweakDef {
            id: "fix_bt_a2dp_wearcheck".into(),
            title: "Фикс Bluetooth-аудио (A2DP / HFP: OnePlus Buds и наушники)".into(),
            category: "Bluetooth и Аудио".into(),
            description: "Восстанавливает persist.sys.bluetooth.wearcheck_support=true — чинит баг ColorOS 17 без активного A2DP/HFP аудио.".into(),
            requires_root: true,
            recommended: true,
        },
        TweakDef {
            id: "fix_external_desktop_safe".into(),
            title: "Безопасный режим внешнего монитора (Desktop Mode для ColorOS 17)".into(),
            category: "Внешний дисплей".into(),
            description: "Включает расширенный рабочий стол только на внешнем USB-C / HDMI дисплее (mirror=0, freeform) и блокирует AOSP Multi-Desk на экране телефона.".into(),
            requires_root: false,
            recommended: false,
        },
    ]
}

pub fn china_to_global_pairs() -> Vec<ChinaGlobalPair> {
    vec![
        ChinaGlobalPair { id: "assistant".into(), title: "Ассистент: Breeno → Google / Gemini (или Oplus Assistant Hook)".into(), cn_pkg: "com.heytap.speechassist".into(), global_pkg: "com.google.android.apps.googleassistant".into(), hint: "Укажите APK Google Assistant / Gemini или Oplus+Assistant+Hook.apk".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "feed".into(), title: "Боковой экран: Breeno Feed → Global OnePlus Shelf / Google App".into(), cn_pkg: "com.coloros.assistantscreen".into(), global_pkg: "com.oneplus.opshelf".into(), hint: "Укажите Global OnePlus Shelf APK или Google App APK".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "contacts".into(), title: "Контакты: ColorOS CN → Google Контакты (ручная сортировка избранного)".into(), cn_pkg: "com.android.contacts".into(), global_pkg: "com.google.android.contacts".into(), hint: "Укажите Google Contacts APK".into(), safe_keep_cn: true },
        ChinaGlobalPair { id: "dialer".into(), title: "Звонилка: ColorOS CN → Google Телефон".into(), cn_pkg: "com.android.contacts".into(), global_pkg: "com.google.android.dialer".into(), hint: "Укажите Google Phone APK (автоматически назначится ролью DIALER)".into(), safe_keep_cn: true },
        ChinaGlobalPair { id: "messages".into(), title: "Сообщения: ColorOS CN → Google Сообщения".into(), cn_pkg: "com.android.mms".into(), global_pkg: "com.google.android.apps.messaging".into(), hint: "Укажите Google Messages APK (автоматически назначится ролью SMS)".into(), safe_keep_cn: true },
        ChinaGlobalPair { id: "browser".into(), title: "Браузер: HeyTap CN → Chrome / Global Browser".into(), cn_pkg: "com.heytap.browser".into(), global_pkg: "com.android.chrome".into(), hint: "Отключит HeyTap Browser и установит глобальный браузер".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "link_windows".into(), title: "Связь с ПК: HeySynergy CN → Microsoft Link to Windows (Global)".into(), cn_pkg: "com.oplus.heysynergy".into(), global_pkg: "com.microsoft.appmanager".into(), hint: "Укажите глобальный APK Link to Windows".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "android_auto".into(), title: "Авто: Car Connect CN → Android Auto (Global)".into(), cn_pkg: "com.oplus.ocar".into(), global_pkg: "com.google.android.projection.gearhead".into(), hint: "Укажите Android Auto APK".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "calendar".into(), title: "Календарь: ColorOS CN → Google Календарь".into(), cn_pkg: "com.coloros.calendar".into(), global_pkg: "com.google.android.calendar".into(), hint: "Отключит китайский календарь и поставит Google Календарь".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "keyboard".into(), title: "Клавиатура: Baidu/Sogou CN → Gboard (Global)".into(), cn_pkg: "com.baidu.input_oppo".into(), global_pkg: "com.google.android.inputmethod.latin".into(), hint: "Укажите Gboard APK".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "wellbeing".into(), title: "Цифровое благополучие (Global Wellbeing)".into(), cn_pkg: "com.oplus.childrenspace".into(), global_pkg: "com.google.android.apps.wellbeing".into(), hint: "Устанавливает глобальный Digital Wellbeing".into(), safe_keep_cn: false },
        ChinaGlobalPair { id: "custom".into(), title: "Своя замена (любой Global APK из файла)".into(), cn_pkg: "".into(), global_pkg: "".into(), hint: "Выберите любой .apk с компьютера — имя пакета определится автоматически".into(), safe_keep_cn: false },
    ]
}

pub fn bundled_target(filename: &str) -> Option<(&'static str, &'static str)> {
    BUNDLED_TARGETS
        .iter()
        .find(|(f, _, _, _)| *f == filename)
        .map(|(_, kind, target, _)| (*kind, *target))
}

pub fn is_protected(pkg: &str) -> Option<&'static str> {
    KEEP_PROTECTED
        .iter()
        .find(|(p, _)| *p == pkg)
        .map(|(_, reason)| *reason)
}

pub fn is_important_app(pkg: &str) -> bool {
    IMPORTANT_APPS.contains(&pkg)
}

pub fn is_cn_preload(pkg: &str) -> bool {
    CN_PRELOADS.iter().any(|(p, _, _)| *p == pkg)
}

/// Читает package name напрямую из бинарного AndroidManifest.xml (AXML) внутри APK.
pub fn manifest_package_id(raw: &[u8]) -> Result<String, String> {
    let u16_at = |i: usize| -> Result<u16, String> {
        raw.get(i..i + 2)
            .map(|b| u16::from_le_bytes([b[0], b[1]]))
            .ok_or_else(|| "Неожиданный конец AXML".to_string())
    };
    let u32_at = |i: usize| -> Result<u32, String> {
        raw.get(i..i + 4)
            .map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]))
            .ok_or_else(|| "Неожиданный конец AXML".to_string())
    };
    if raw.len() < 8 || u16_at(0)? != 3 {
        return Err("Неверный формат AndroidManifest.xml".into());
    }
    let mut p = u16_at(2)? as usize;
    let mut strings: HashMap<usize, String> = HashMap::new();
    let mut str_pool: Option<(usize, usize, bool, usize)> = None;

    let read_str = |idx: usize, pool: (usize, usize, bool, usize)| -> Option<String> {
        let (offsets, base, utf8, count) = pool;
        if idx >= count {
            return None;
        }
        let off = u32_at(offsets + idx * 4).ok()? as usize;
        let mut pos = base + off;
        if utf8 {
            let b0 = *raw.get(pos)?;
            pos += 1 + usize::from((b0 & 0x80) != 0);
            let mut n = *raw.get(pos)? as usize;
            pos += 1;
            if (n & 0x80) != 0 {
                let b2 = *raw.get(pos)? as usize;
                pos += 1;
                n = ((n & 0x7F) << 8) + b2;
            }
            let slice = raw.get(pos..pos + n)?;
            Some(String::from_utf8_lossy(slice).into_owned())
        } else {
            let mut n = u16_at(pos).ok()? as usize;
            pos += 2;
            if (n & 0x8000) != 0 {
                let lo = u16_at(pos).ok()? as usize;
                pos += 2;
                n = ((n & 0x7FFF) << 16) + lo;
            }
            let slice = raw.get(pos..pos + n * 2)?;
            let u16s: Vec<u16> = slice
                .chunks_exact(2)
                .map(|c| u16::from_le_bytes([c[0], c[1]]))
                .collect();
            Some(String::from_utf16_lossy(&u16s))
        }
    };

    while p + 8 <= raw.len() {
        let kind = u16_at(p)?;
        let header = u16_at(p + 2)? as usize;
        let size = u32_at(p + 4)? as usize;
        if header < 8 || size < header || p + size > raw.len() {
            break;
        }
        if kind == 1 && p + 28 <= raw.len() {
            let count = u32_at(p + 8)? as usize;
            let flags = u32_at(p + 16)?;
            let str_start = u32_at(p + 20)? as usize;
            str_pool = Some((p + header, p + str_start, (flags & 256) != 0, count));
        } else if kind == 0x0102 {
            if let Some(pool) = str_pool {
                let tag_idx = u32_at(p + 20)? as usize;
                let tag = strings
                    .entry(tag_idx)
                    .or_insert_with(|| read_str(tag_idx, pool).unwrap_or_default())
                    .clone();
                if tag == "manifest" {
                    let attr_start = p + header + u16_at(p + 24)? as usize;
                    let attr_size = u16_at(p + 26)? as usize;
                    let attr_cnt = u16_at(p + 28)? as usize;
                    for i in 0..attr_cnt {
                        let a = attr_start + i * attr_size;
                        if a + 20 > p + size {
                            break;
                        }
                        let name_idx = u32_at(a + 4)? as usize;
                        let name = read_str(name_idx, pool).unwrap_or_default();
                        if name == "package" {
                            let val_idx = u32_at(a + 8)? as usize;
                            if let Some(pkg) = read_str(val_idx, pool) {
                                if !pkg.is_empty() {
                                    return Ok(pkg);
                                }
                            }
                        }
                    }
                }
            }
        }
        p += size;
    }
    Err("Не удалось найти package в AndroidManifest.xml".into())
}
