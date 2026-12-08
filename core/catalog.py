"""Каталог китайских пакетов, твиков глобализации и замен China -> Global для ColorOS 15/16/17."""
from __future__ import annotations
import re
import struct

# Действия
ACT_DISABLE = "disable"
ACT_REMOVE = "remove"
ACT_RESTORE = "restore"
ACT_NOTIFY = "notify"
ACT_MUTE = "mute"
ACT_BATTERY = "battery"
ACT_TWEAK = "tweak"
ACT_REPLACE_APK = "replace_apk"

# Заводские китайские предустановки (безопасно удалять / отключать)
CN_PRELOADS: dict[str, tuple[str, str]] = {
    "com.qiyi.video": ("iQIYI · видео", "Китайский видеосервис"),
    "com.baidu.searchbox": ("Baidu · поиск", "Китайский поисковик"),
    "com.baidu.BaiduMap": ("Baidu Maps", "Китайские карты"),
    "com.baidu.netdisk": ("Baidu Netdisk", "Китайское облако"),
    "tv.danmaku.bili": ("Bilibili · видео", "Китайский видеохостинг"),
    "com.sdu.didi.psnger": ("DiDi · такси", "Китайский сервис такси"),
    "com.larus.nova": ("Doubao · ИИ", "Китайский ИИ-помощник"),
    "com.ss.android.ugc.aweme": ("Douyin", "Китайский TikTok"),
    "com.xs.fm": ("Fanqie Audio", "Китайские аудиокниги"),
    "com.dragon.read": ("Fanqie Books", "Китайские книги"),
    "com.phoenix.read": ("Hongguo", "Китайские сериалы"),
    "com.jingdong.app.mall": ("JD.com", "Китайский маркетплейс"),
    "com.ss.android.article.news": ("Toutiao", "Китайские новости"),
    "com.smile.gifmaker": ("Kuaishou", "Китайские короткие видео"),
    "com.quark.browser": ("Quark Browser", "Китайский браузер"),
    "com.sankuai.meituan": ("Meituan", "Китайская доставка"),
    "com.xunmeng.pinduoduo": ("Pinduoduo", "Китайский маркетплейс"),
    "com.aliyun.tongyi": ("Qianwen · ИИ", "Китайский ИИ-помощник"),
    "com.tencent.mtt": ("QQ Browser", "Китайский браузер"),
    "com.taobao.taobao": ("Taobao", "Китайский маркетплейс"),
    "com.tencent.qqlive": ("Tencent Video", "Китайский видеосервис"),
    "com.tongcheng.android": ("Tongcheng", "Китайские путешествия"),
    "com.taobao.idlefish": ("Xianyu", "Китайская барахолка"),
    "com.xingin.xhs": ("Rednote (Xiaohongshu)", "Китайская соцсеть"),
    "com.sina.weibo": ("Weibo", "Китайская соцсеть"),
    "com.eg.android.AlipayGphone": ("Alipay", "Китайские платежи"),
    "com.heytap.book": ("HeyTap Books", "Китайский книжный магазин"),
    "com.nearme.gamecenter": ("Game Center CN", "Китайский игровой магазин"),
    "com.oneplus.bbs": ("Сообщество OnePlus CN", "Китайский форум OnePlus"),
    "com.oppo.store": ("OPPO Store CN", "Китайский магазин OPPO"),
    "com.oplus.play": ("Быстрые игры ColorOS", "Китайские мини-игры"),
}

# Системные китайские сервисы (можно отключить для максимальной глобализации)
CN_SYSTEM_BLOAT: dict[str, tuple[str, str, bool]] = {
    # pkg: (title, description, recommended_by_default)
    "com.coloros.assistantscreen": ("Breeno Feed (левый экран)", "Китайская лента при свайпе вправо на рабочем столе", True),
    "com.heytap.speechassist": ("Breeno Voice (ассистент)", "Китайский голосовой помощник Breeno", True),
    "com.oplus.ovoicemanager.wakeup": ("Голосовая активация Breeno", "Пробуждение Breeno голосом и в авто", True),
    "com.coloros.karaoke": ("Караоке ColorOS", "Китайские системные эффекты караоке", True),
    "com.oplus.ocar": ("Car Connect CN", "Китайский автоинтерфейс (не Android Auto)", True),
    "com.heytap.opluscarlink": ("CarLink CN", "Китайский CarLink для авто", True),
    "com.oplus.cardigitalkey": ("Цифровой автоключ CN", "Китайский сервис цифровых ключей авто", True),
    "com.heytap.browser": ("Браузер HeyTap CN", "Китайский системный браузер с рекламой", True),
    "com.heytap.yoli": ("Видео HeyTap CN", "Китайский онлайн-видеоплеер", True),
    "com.heytap.music": ("Музыка HeyTap CN", "Китайский музыкальный сервис", True),
    "com.oplus.appdetail": ("Проверяльщик APK (AppDetail)", "Навязчивая китайская проверка при установке APK", True),
    "com.oplus.stdsp": ("StdCore / Защита установки CN", "Компонент китайской проверки установки приложений", False),
    "com.heytap.pictorial": ("Журнал обоев (Pictorial)", "Смена обоев блокировки с китайскими карточками", False),
    "com.oplus.statistics.rom": ("Телеметрия ColorOS", "Сбор и отправка статистики на китайские серверы", True),
    "com.oplus.logkit": ("LogKit CN", "Отправка системных логов в Китай", True),
    "com.oplus.crashbox": ("CrashBox CN", "Отправка отчётов о сбоях в Китай", True),
    "com.oplus.commercial": ("Рекламная служба ColorOS", "Рекомендации и рекламные баннеры в системе", True),
    "com.heytap.themestore": ("Магазин тем CN", "Китайский магазин тем (отключать только если не нужен)", False),
    "com.finshell.wallet": ("FinShell Wallet CN", "Китайский кошелёк (может мешать Mir Pay / T-Pay по NFC)", False),
    "com.unionpay.tsmservice": ("UnionPay TSM", "Платёжный компонент UnionPay (может мешать NFC в РФ)", False),
    "com.oplus.heysynergy": ("HeySynergy / PC Connect CN", "Китайский перехватчик связи с ПК (мешает Link to Windows)", False),
    "com.coloros.smartdrive": ("Режим вождения CN", "Китайский режим вождения", True),
    "com.redteamobile.roaming": ("ORoaming CN", "Китайский виртуальный роуминг", True),
    "com.oplus.childrenspace": ("Детский режим CN", "Китайский детский контроль", False),
}

# Критические пакеты — защищены от случайного удаления
KEEP_PROTECTED: dict[str, str] = {
    "com.android.launcher": "Рабочий стол и индикатор страниц.",
    "com.heytap.quicksearchbox": "Нужен для глобального поиска по точкам.",
    "com.heytap.vip": "Служба аккаунтов OPPO/OnePlus.",
    "com.heytap.cloud": "Синхронизация и бэкапы OPPO.",
    "com.heytap.market": "Может открывать ссылки на системные обновления.",
    "com.oplus.account": "Аккаунт производителя.",
    "com.coloros.alarmclock": "Будильники и таймеры.",
    "com.coloros.backuprestore": "Резервное копирование и перенос данных.",
    "com.coloros.filemanager": "Штатный файловый менеджер.",
    "com.oplus.consumerIRApp": "ИК-пульт для бытовой техники.",
    "com.oplus.phonemanagerlite": "Системное управление устройством.",
}

# Пакеты, необходимые для регистрации аккаунта HeyTap/OPPO и запроса разблокировки загрузчика (Deep Testing)
UNLOCK_ACCOUNT_SERVICES: list[tuple[str, str]] = [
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
]

# Важные приложения (идут первыми во вкладках Уведомления и Батарея)
IMPORTANT_APPS: set[str] = {
    "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
    "com.radolyn.ayugram", "com.whatsapp", "com.vkontakte.android", "com.vk.im",
    "com.google.android.gm", "ru.mail.mailapp", "ru.yandex.mail",
    "ru.sberbankmobile", "com.idamob.tinkoff.android", "ru.alfabank.mobile.android",
    "ru.vtb24.mobilebanking.android", "ru.gazprombank.android.mobilebank.app",
    "ru.ozon.fintech.finance", "ru.nspk.mirpay", "ru.rostel", "ru.gosuslugi.goskey",
    "com.microsoft.todos", "com.microsoft.appmanager", "com.google.android.apps.messaging",
    "com.google.android.dialer", "com.google.android.contacts", "com.discord",
}

# Твики глобализации (настройки системы, обход ограничений, фиксы с 4PDA/XDA)
GLOBAL_TWEAKS: list[dict] = [
    {
        "id": "disable_apk_verifier",
        "title": "Отключить китайский проверяльщик установки APK",
        "category": "Ограничения и безопасность",
        "description": "Отключает проверку APK (package_verifier_enable=0, verifier_verify_adb_installs=0, oplus_app_install_check=0) и замораживает com.oplus.appdetail. Убирает «проверку безопасности» при каждой установке.",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "global_search_dots",
        "title": "Глобальный поиск по нажатию на точки рабочего стола",
        "category": "Рабочий стол и кнопки",
        "description": "Включает supportIndicatorEntryMenu=1 и настраивает ярлык индикатора страниц на «Глобальный поиск» (как в OnePlus-USB).",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "disable_power_breeno",
        "title": "Отключить вызов Breeno на удержании кнопки питания",
        "category": "Рабочий стол и кнопки",
        "description": "Выключает speech_assist_power_wakeup=0 — удержание кнопки питания больше не запускает китайского помощника Breeno.",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "side_swipe_disable_cn_feed",
        "title": "Боковой свайп: убрать китайский Breeno Feed (без Root)",
        "category": "Боковой экран (Лента)",
        "description": "Отключает китайский экран Breeno Feed (com.coloros.assistantscreen) при свайпе вправо. Можно сочетать с установкой Global OnePlus Shelf.",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "side_swipe_google_discover_root",
        "title": "Боковой свайп: включить Google Ленту / Discover (Root / Temp-Root)",
        "category": "Боковой экран (Лента)",
        "description": "Подменяет com.android.launcher.REGION_NAME=IN через bind-mount /my_region/etc/extension/com.oplus.app-features.xml (метод AddOn-GoogleNews) и перезапускает лаунчер для Google Discover.",
        "requires_root": True,
        "recommended": False,
    },
    {
        "id": "fix_gms_and_aa",
        "title": "Активировать Google Сервисы (GMS) + фон для Android Auto",
        "category": "Google и Сервисы",
        "description": "Включает системный переключатель GMS, добавляет Google Play Services / GSF / Android Auto в белый список Doze и снимает фоновые ограничения.",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "fix_link_to_windows",
        "title": "Link to Windows (Связь с ПК): снять китайский перехват",
        "category": "Google и Сервисы",
        "description": "Отключает китайский HeySynergy (com.oplus.heysynergy), снимает ограничения батареи и включает разрешения для глобального Microsoft Link to Windows (com.microsoft.appmanager).",
        "requires_root": False,
        "recommended": False,
    },
    {
        "id": "fix_nfc_mirpay",
        "title": "NFC-оплата (Mir Pay / Sber Pay / T-Pay): убрать конфликт с FinShell",
        "category": "Платежи и NFC",
        "description": "Включает приоритет активного платёжного приложения (nfc_payment_foreground=1) и отключает китайские FinShell Wallet / UnionPay TSM, мешающие на терминалах Сбера.",
        "requires_root": False,
        "recommended": False,
    },
    {
        "id": "disable_cn_telemetry_ads",
        "title": "Отключить китайскую рекламу и телеметрию ColorOS",
        "category": "Приватность",
        "description": "Выключает системные рекламные флаги ColorOS (oplus_customize_ad_switch=0) и отключает службы статистики/логов (statistics.rom, logkit, crashbox, commercial).",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "fix_contacts_google_role",
        "title": "Назначить Google Телефон / Сообщения по умолчанию (если установлены)",
        "category": "Контакты и Звонки",
        "description": "Переключает системные роли DIALER и SMS на Google Phone / Google Messages (решает проблему случайной сортировки избранных контактов в китайской звонилке).",
        "requires_root": False,
        "recommended": False,
    },
    {
        "id": "fix_global_wearos_watch",
        "title": "Фикс подключения Global-часов (Wear OS / Galaxy Watch / OnePlus Watch / Pixel Watch)",
        "category": "Часы и Wear OS",
        "description": "Отключает китайский перехватчик HeyTap Health CN (com.heytap.health), включает службы GMS Wearable и добавляет Wear OS / Galaxy Wearable / OHealth Global / Pixel Watch в белый список Doze и фона. Для полного снятия CN-флага Wear OS также включите опцию Wear OS в Root-патче.",
        "requires_root": False,
        "recommended": True,
    },
    {
        "id": "fix_bt_a2dp_wearcheck",
        "title": "Фикс Bluetooth-аудио (A2DP / HFP: OnePlus Buds и наушники)",
        "category": "Bluetooth и Аудио",
        "description": "Восстанавливает persist.sys.bluetooth.wearcheck_support=true (исправляет баг ColorOS 17, когда наушники подключаются без активного звука A2DP/HFP до повторного нажатия — ActiveDeviceManager: device should not be null).",
        "requires_root": True,
        "recommended": True,
    },
    {
        "id": "fix_external_desktop_safe",
        "title": "Безопасный режим внешнего монитора (Desktop Mode для ColorOS 17)",
        "category": "Внешний дисплей",
        "description": "Включает расширенный рабочий стол только на внешнем USB-C / HDMI дисплее (mirror_built_in_display=0, freeform + external desktop) и жёстко блокирует AOSP Multi-Desk на экране телефона (development_override_desktop_experience_features=0), предотвращая вылеты ColorOS Launcher и чёрный экран.",
        "requires_root": False,
        "recommended": False,
    },
]

# Карта замен китайских приложений на глобальные аналоги
CHINA_TO_GLOBAL_PAIRS: list[dict] = [
    {
        "id": "assistant",
        "title": "Ассистент: Breeno → Google / Gemini (или Oplus Assistant Hook)",
        "cn_pkg": "com.heytap.speechassist",
        "global_pkg": "com.google.android.apps.googleassistant",
        "hint": "Укажите APK Google Assistant / Gemini или Oplus+Assistant+Hook.apk",
    },
    {
        "id": "feed",
        "title": "Боковой экран: Breeno Feed → Global OnePlus Shelf / Google App",
        "cn_pkg": "com.coloros.assistantscreen",
        "global_pkg": "com.oneplus.opshelf",
        "hint": "Укажите Global OnePlus Shelf APK или Google App APK",
    },
    {
        "id": "contacts",
        "title": "Контакты: ColorOS CN → Google Контакты (ручная сортировка избранного)",
        "cn_pkg": "com.android.contacts",
        "global_pkg": "com.google.android.contacts",
        "hint": "Укажите Google Contacts APK (китайские контакты лучше НЕ удалять, а просто скрыть/заменить ярлык)",
        "safe_keep_cn": True,
    },
    {
        "id": "dialer",
        "title": "Звонилка: ColorOS CN → Google Телефон",
        "cn_pkg": "com.android.contacts",
        "global_pkg": "com.google.android.dialer",
        "hint": "Укажите Google Phone APK (автоматически назначится ролью DIALER)",
        "safe_keep_cn": True,
    },
    {
        "id": "messages",
        "title": "Сообщения: ColorOS CN → Google Сообщения",
        "cn_pkg": "com.android.mms",
        "global_pkg": "com.google.android.apps.messaging",
        "hint": "Укажите Google Messages APK (автоматически назначится ролью SMS)",
        "safe_keep_cn": True,
    },
    {
        "id": "browser",
        "title": "Браузер: HeyTap CN → Chrome / Global Browser",
        "cn_pkg": "com.heytap.browser",
        "global_pkg": "com.android.chrome",
        "hint": "Отключит HeyTap Browser и установит выбранный глобальный браузер",
    },
    {
        "id": "link_windows",
        "title": "Связь с ПК: HeySynergy CN → Microsoft Link to Windows (Global)",
        "cn_pkg": "com.oplus.heysynergy",
        "global_pkg": "com.microsoft.appmanager",
        "hint": "Укажите глобальный APK Link to Windows (com.microsoft.appmanager)",
    },
    {
        "id": "android_auto",
        "title": "Авто: Car Connect CN → Android Auto (Global)",
        "cn_pkg": "com.oplus.ocar",
        "global_pkg": "com.google.android.projection.gearhead",
        "hint": "Укажите Android Auto APK (Global ColorOS/OxygenOS 17) — отключит китайский Car Connect",
    },
    {
        "id": "calendar",
        "title": "Календарь: ColorOS CN → Google Календарь",
        "cn_pkg": "com.coloros.calendar",
        "global_pkg": "com.google.android.calendar",
        "hint": "Отключит китайский календарь с праздниками КНР и поставит Google Календарь",
    },
    {
        "id": "keyboard",
        "title": "Клавиатура: Baidu/Sogou CN → Gboard (Global)",
        "cn_pkg": "com.baidu.input_oppo",
        "global_pkg": "com.google.android.inputmethod.latin",
        "hint": "Укажите Gboard APK — отключит китайскую клавиатуру Baidu IME",
    },
    {
        "id": "wellbeing",
        "title": "Цифровое благополучие (Global Wellbeing)",
        "cn_pkg": "com.oplus.childrenspace",
        "global_pkg": "com.google.android.apps.wellbeing",
        "hint": "Устанавливает глобальный Digital Wellbeing (для полной работы нужен Root-патч GMS)",
    },
    {
        "id": "custom",
        "title": "Своя замена (любой Global APK из файла)",
        "cn_pkg": "",
        "global_pkg": "",
        "hint": "Выберите любой .apk с компьютера — имя пакета определится автоматически",
    },
]


def manifest_package_id(raw: bytes) -> str:
    """Читает package name напрямую из бинарного AndroidManifest.xml внутри APK."""
    def u16(i: int) -> int:
        return struct.unpack_from("<H", raw, i)[0]

    def u32(i: int) -> int:
        return struct.unpack_from("<I", raw, i)[0]

    if len(raw) < 8 or u16(0) != 3:
        raise ValueError("Неверный формат AndroidManifest.xml")
    p = u16(2)
    strings_fn = None
    while p + 8 <= len(raw):
        kind, header, size = struct.unpack_from("<HHI", raw, p)
        if header < 8 or size < header or p + size > len(raw):
            break
        if kind == 1:
            offsets = p + header
            base = p + u32(p + 20)
            utf8 = u32(p + 16) & 256

            def _get_str(index: int, _off=offsets, _base=base, _utf8=utf8) -> str:
                pos = _base + u32(_off + index * 4)
                if _utf8:
                    pos += 1 + bool(raw[pos] & 128)
                    n = raw[pos]
                    pos += 1
                    if n & 128:
                        n = ((n & 127) << 8) + raw[pos]
                        pos += 1
                    return raw[pos : pos + n].decode("utf-8", "replace")
                n = u16(pos)
                pos += 2
                if n & 32768:
                    n = ((n & 32767) << 16) + u16(pos)
                    pos += 2
                return raw[pos : pos + 2 * n].decode("utf-16-le", "replace")

            strings_fn = _get_str
        if kind == 0x102 and strings_fn and strings_fn(u32(p + 20)) == "manifest":
            a = p + 16 + u16(p + 24)
            for _ in range(u16(p + 28)):
                if strings_fn(u32(a + 4)) == "package" and raw[a + 15] == 3:
                    pkg = strings_fn(u32(a + 16))
                    if re.fullmatch(r"[A-Za-z][\w]*(?:\.[\w]+)+", pkg):
                        return pkg
                a += u16(p + 26)
        p += size
    raise ValueError("В APK не найдено имя пакета")
