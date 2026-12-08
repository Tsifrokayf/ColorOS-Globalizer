"""Генератор Magisk / KernelSU-Next / APatch ZIP-модулей глобализации и экстрактор Global APK из OTA/папок."""
from __future__ import annotations

import io
import zipfile
from pathlib import Path
from typing import Any

from . import catalog

BASE_DIR = Path(__file__).resolve().parent.parent
BUNDLED_DIR = BASE_DIR / "bundled_apks"
OUT_MODULES_DIR = BASE_DIR / "generated_modules"
APK_CACHE_DIR = BASE_DIR / "apk_cache"
GLOBAL_APKS_DIR = BASE_DIR / "global_apks"
GLOBAL_CONFIGS_DIR = BASE_DIR / "global_configs"

RECOMMENDED_GLOBAL_PACK_PKGS = [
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
]

XML_GMS_FEATURES = '''<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <feature name="com.google.android.feature.GOOGLE_BUILD" />
    <feature name="com.google.android.feature.GOOGLE_EXPERIENCE" />
    <feature name="com.google.android.feature.EXCHANGE_6_2" />
    <feature name="com.google.android.paid.chrome" />
    <feature name="com.google.android.paid.gms" />
    <feature name="com.google.android.feature.TURBO_PRELOAD" />
    <feature name="com.google.android.feature.WELLBEING" />
</permissions>
'''

XML_EMPTY_PERMS = '''<?xml version="1.0" encoding="utf-8"?>
<permissions>
</permissions>
'''

XML_CONTROL_CN_GMS = '''<oplus-config>
    <oplus-feature name="oplus.software.display_extended_mode" />
</oplus-config>
'''

XML_GMS_WHITELIST = '''<?xml version="1.0" encoding="utf-8"?>
<config>
    <version>20260515</version>
    <core_app pkg="com.google.android.gms" />
    <enable_component pkg="com.google.android.gms.accountsettings.mg.ui.main.MainActivity" />
    <switch value="enable" />
</config>
'''


def build_global_root_module(
    include_gms: bool = True,
    include_discover: bool = True,
    include_desktop: bool = True,
    include_carrier: bool = False,
    include_global_doze: bool = True,
    include_global_features: bool = True,
    include_wearos: bool = True,
) -> Path:
    """Собирает готовый к прошивке в Magisk / KernelSU-Next / APatch ZIP-модуль глобализации ColorOS."""
    OUT_MODULES_DIR.mkdir(parents=True, exist_ok=True)
    out_zip = OUT_MODULES_DIR / "ColorOS-Globalizer-RootPatch.zip"

    features_desc = []
    if include_gms:
        features_desc.append("Global GMS / Assistant / Android Auto / Quick Share")
    if include_wearos:
        features_desc.append("Global Wear OS / Galaxy Watch / OnePlus Watch Fix")
    if include_discover:
        features_desc.append("Google Discover (REGION_NAME=IN)")
    if include_global_doze:
        features_desc.append("Global ColorOS 17 Doze Whitelist")
    if include_global_features:
        features_desc.append("Global ColorOS 17 App Features (ru-RU AI + 5G SA)")
    if include_desktop:
        features_desc.append("Extended Desktop Mode")
    if include_carrier:
        features_desc.append("5G/VoLTE/VoWiFi props")

    module_prop = (
        "id=coloros_globalizer_patch\n"
        "name=ColorOS Globalizer Root Patch\n"
        "version=v1.5\n"
        "versionCode=150\n"
        "author=ColorOS Globalizer\n"
        f"description={', '.join(features_desc) or 'ColorOS Global Patch'}\n"
    )

    apply_lines = [
        "#!/system/bin/sh",
        'MODDIR="${0%/*}"',
        'PATH=/data/adb/ksu/bin:/data/adb/ap/bin:/system/bin:$PATH',
        "",
        "bind_one() {",
        '  SRC="$1"',
        '  DST="$2"',
        '  [ -f "$SRC" ] && [ -f "$DST" ] || return 0',
        '  chmod 0644 "$SRC" 2>/dev/null || true',
        '  chown 0:0 "$SRC" 2>/dev/null || true',
        '  chcon u:object_r:system_file:s0 "$SRC" 2>/dev/null || true',
        '  umount -l "$DST" 2>/dev/null || umount "$DST" 2>/dev/null || true',
        '  mount --bind "$SRC" "$DST" 2>/dev/null || true',
        '  mount -o remount,bind,ro "$DST" 2>/dev/null || true',
        "}",
        "",
    ]

    if include_gms or include_wearos:
        apply_lines += [
            'bind_one "$MODDIR/files/oplus_google_cn_gms_features.xml" "/my_product/etc/permissions/oplus_google_cn_gms_features.xml"',
            'bind_one "$MODDIR/files/oplus.feature.control_cn_gms.xml" "/my_product/etc/permissions/oplus.feature.control_cn_gms.xml"',
            'bind_one "$MODDIR/files/sys_gms_download_app_whitelist.xml" "/my_product/etc/config/sys_gms_download_app_whitelist.xml"',
            'setprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true',
            'command -v resetprop >/dev/null 2>&1 && resetprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true',
        ]

    if include_wearos:
        apply_lines += [
            'for f in /product/etc/permissions/cn.google.services.xml /system/etc/permissions/cn.google.services.xml /system_ext/etc/permissions/cn.google.services.xml /my_product/etc/permissions/cn.google.services.xml; do',
            '  bind_one "$MODDIR/files/empty_permissions.xml" "$f"',
            'done',
            '# Восстанавливаем wearcheck_support=true, если ранее отключался (иначе ColorOS не активирует Bluetooth A2DP/HFP аудиоустройства)',
            '[ "$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)" = "false" ] && setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true',
            'pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableService 2>/dev/null || true',
            'pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableControlService 2>/dev/null || true',
        ]

    if include_discover or include_global_features:
        apply_lines += [
            '# Отключаем устаревший GoogleNewsOnCOS16, чтобы не затирал com.oplus.app-features.xml от ColorOS 17',
            '[ -d /data/adb/modules/GoogleNewsOnCOS16 ] && touch /data/adb/modules/GoogleNewsOnCOS16/disable 2>/dev/null || true',
            'REG_XML="/my_region/etc/extension/com.oplus.app-features.xml"',
            'TMP_XML="$MODDIR/files/patched_region_features.xml"',
            'umount -l "$REG_XML" 2>/dev/null || umount "$REG_XML" 2>/dev/null || true',
            'if [ -f "$REG_XML" ]; then',
            '  grep -v "</extend_features>" "$REG_XML" > "$TMP_XML"',
        ]
        if include_discover:
            apply_lines += [
                '  if grep -q "com.android.launcher.REGION_NAME" "$TMP_XML"; then',
                r'    sed -E "s/(com\.android\.launcher\.REGION_NAME[^>]*args=\"String:)[^\"]*(\")/\1IN\2/g" "$TMP_XML" > "$TMP_XML.1" && mv "$TMP_XML.1" "$TMP_XML"',
                '  else',
                '    printf "\t<app_feature name=\\"com.android.launcher.REGION_NAME\\" args=\\"String:IN\\"/>\\n" >> "$TMP_XML"',
                '  fi',
            ]
        if include_global_features:
            apply_lines += [
                '  if ! grep -q "enable_non_primary_sa_switch" "$TMP_XML"; then',
                '    printf "\t<app_feature name=\\"com.android.phone.simsettings.enable_non_primary_sa_switch\\" args=\\"boolean:true\\"/>\\n" >> "$TMP_XML"',
                '  fi',
                '  if ! grep -q "com.oplus.aimemory.asr_server_supported_languages" "$TMP_XML" && [ -f "$MODDIR/files/global_ai_langs.xml" ]; then',
                '    cat "$MODDIR/files/global_ai_langs.xml" >> "$TMP_XML"',
                '  fi',
            ]
        apply_lines += [
            '  printf "</extend_features>\\n" >> "$TMP_XML"',
            '  bind_one "$TMP_XML" "$REG_XML"',
            'fi',
        ]

    if include_global_doze:
        apply_lines += [
            'bind_one "$MODDIR/files/sys_deviceidle_whitelist.xml" "/my_region/etc/battery/sys_deviceidle_whitelist.xml"',
        ]

    if include_desktop:
        apply_lines += [
            'setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true',
            'setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true',
            'command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true',
            'command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true',
        ]

    if include_carrier:
        apply_lines += [
            'for p in persist.dbg.ims_volte_enable persist.dbg.volte_avail_ovr persist.dbg.vt_avail_ovr persist.dbg.wfc_avail_ovr; do',
            '  setprop "$p" 1 2>/dev/null || true',
            '  command -v resetprop >/dev/null 2>&1 && resetprop "$p" 1 2>/dev/null || true',
            'done',
        ]

    apply_sh = "\n".join(apply_lines) + "\n"
    hook_sh = '#!/system/bin/sh\nsh "${0%/*}/apply.sh"\n'
    boot_sh = '#!/system/bin/sh\nsleep 5\nsh "${0%/*}/apply.sh"\n'
    uninstall_sh = (
        "#!/system/bin/sh\n"
        "umount /my_product/etc/permissions/oplus_google_cn_gms_features.xml 2>/dev/null || true\n"
        "umount /my_product/etc/permissions/oplus.feature.control_cn_gms.xml 2>/dev/null || true\n"
        "umount /my_product/etc/config/sys_gms_download_app_whitelist.xml 2>/dev/null || true\n"
        "umount /my_region/etc/extension/com.oplus.app-features.xml 2>/dev/null || true\n"
        "umount /my_region/etc/battery/sys_deviceidle_whitelist.xml 2>/dev/null || true\n"
    )
    customize_sh = (
        "#!/system/bin/sh\n"
        "ui_print '- Installing ColorOS Globalizer Root Patch...'\n"
        "chmod 0755 $MODPATH/apply.sh $MODPATH/post-fs-data.sh $MODPATH/service.sh $MODPATH/boot-completed.sh $MODPATH/uninstall.sh\n"
        "ui_print '- Done! Reboot or run apply.sh.'\n"
    )

    with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("module.prop", module_prop)
        zf.writestr("customize.sh", customize_sh)
        zf.writestr("apply.sh", apply_sh)
        zf.writestr("post-fs-data.sh", hook_sh)
        zf.writestr("service.sh", hook_sh)
        zf.writestr("boot-completed.sh", boot_sh)
        zf.writestr("uninstall.sh", uninstall_sh)
        zf.writestr("skip_mount", "")
        zf.writestr("files/oplus_google_cn_gms_features.xml", XML_GMS_FEATURES)
        zf.writestr("files/oplus.feature.control_cn_gms.xml", XML_CONTROL_CN_GMS)
        zf.writestr("files/sys_gms_download_app_whitelist.xml", XML_GMS_WHITELIST)
        zf.writestr("files/empty_permissions.xml", XML_EMPTY_PERMS)

        doze_src = GLOBAL_CONFIGS_DIR / "global_deviceidle_whitelist.xml"
        if doze_src.is_file():
            doze_xml = doze_src.read_text(encoding="utf-8")
            extra_wl = "\n".join(
                f"    <wl>{p}</wl>"
                for p in (
                    "org.telegram.messenger",
                    "org.telegram.messenger.web",
                    "com.google.android.gm",
                    "com.microsoft.appmanager",
                    "com.discord",
                    "com.google.android.wearable.app",
                    "com.google.android.apps.wear.companion",
                    "com.samsung.android.app.watchmanager",
                    "com.samsung.android.geargplugin",
                    "com.samsung.android.waterplugin",
                    "com.heytap.health.international",
                )
                if p not in doze_xml
            )
            if extra_wl:
                doze_xml = doze_xml.replace("</filter-conf>", extra_wl + "\n</filter-conf>")
            zf.writestr("files/sys_deviceidle_whitelist.xml", doze_xml)

        zf.writestr(
            "files/global_ai_langs.xml",
            '\t<app_feature name="com.oplus.aimemory.asr_server_supported_languages">\n'
            '\t\t<StringList args="en-US"/>\n\t\t<StringList args="en-GB"/>\n'
            '\t\t<StringList args="ru-RU"/>\n\t\t<StringList args="de-DE"/>\n'
            '\t\t<StringList args="fr-FR"/>\n\t\t<StringList args="es-ES"/>\n'
            '\t\t<StringList args="zh-CN"/>\n'
            '\t</app_feature>\n',
        )

    return out_zip


def scan_global_apk_folder(folder_path: str) -> list[dict[str, Any]]:
    """Сканирует локальную папку или ZIP (например, распакованную Global ColorOS 17 / OxygenOS 17) и находит все Global APK."""
    p = Path(folder_path).expanduser()
    if not p.exists():
        raise FileNotFoundError(f"Путь не найден: {folder_path}")

    APK_CACHE_DIR.mkdir(parents=True, exist_ok=True)
    found: list[dict[str, Any]] = []

    # Сопоставление глобальных пакетов из каталога
    known_global = {pair["global_pkg"]: pair for pair in catalog.CHINA_TO_GLOBAL_PAIRS if pair.get("global_pkg")}

    def handle_apk_bytes(name: str, data: bytes) -> None:
        try:
            with zipfile.ZipFile(io.BytesIO(data), "r") as apk_zip:
                raw_manifest = apk_zip.read("AndroidManifest.xml")
            pkg = catalog.manifest_package_id(raw_manifest)
        except Exception:
            return
        matched_pair = known_global.get(pkg)
        dest = APK_CACHE_DIR / Path(name).name
        if matched_pair or any(k in pkg for k in ("google", "oneplus", "oplus", "microsoft", "chrome")):
            dest.write_bytes(data)
            found.append({
                "name": dest.name,
                "package": pkg,
                "size_mb": round(len(data) / (1024 * 1024), 2),
                "pair_id": matched_pair["id"] if matched_pair else "custom",
                "cn_pkg": matched_pair["cn_pkg"] if matched_pair else "",
                "title": matched_pair["title"] if matched_pair else pkg,
            })

    if p.is_dir():
        for apk in p.rglob("*.apk"):
            if apk.is_file() and apk.stat().st_size < 450 * 1024 * 1024:
                handle_apk_bytes(apk.name, apk.read_bytes())
    elif p.is_file() and p.suffix.lower() == ".zip":
        with zipfile.ZipFile(p, "r") as zf:
            for member in zf.namelist():
                if member.lower().endswith(".apk"):
                    info = zf.getinfo(member)
                    if info.file_size < 450 * 1024 * 1024:
                        handle_apk_bytes(Path(member).name, zf.read(member))
    else:
        raise ValueError("Укажите папку с APK или .zip архив (Global ColorOS/OxygenOS)")

    return found


GITHUB_GLOBAL_APKS_MIRROR = "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v17.0.1.203"
GITHUB_BUNDLED_MIRRORS = (
    "https://github.com/Tsifrokayf/OP16HzUnlock-144-Hz-185-Hz-Unlock-for-OnePlus-16-15-ColorOS-17-/releases/latest/download",
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.2.0",
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.1.0",
    "https://github.com/Tsifrokayf/ColorOS-Globalizer/releases/download/v1.0.0",
)
GITHUB_BUNDLED_MIRROR = GITHUB_BUNDLED_MIRRORS[0]


def _download_from_github(url: str, dest: Path) -> Path | None:
    import urllib.request
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "ColorOS-Globalizer/1.0"})
        with urllib.request.urlopen(req, timeout=90) as resp:
            if resp.status != 200:
                return None
            with open(tmp, "wb") as fh:
                while True:
                    chunk = resp.read(65536)
                    if not chunk:
                        break
                    fh.write(chunk)
        if tmp.stat().st_size > 100:
            tmp.replace(dest)
            return dest
    except Exception:
        pass
    try:
        tmp.unlink(missing_ok=True)
    except Exception:
        pass
    return None


def ensure_global_apk(filename: str) -> Path | None:
    """Возвращает локальный Global APK или автоматически скачивает его с GitHub Releases."""
    safe = Path(filename).name
    local = GLOBAL_APKS_DIR / safe
    if local.is_file() and local.stat().st_size > 1024:
        return local
    return _download_from_github(f"{GITHUB_GLOBAL_APKS_MIRROR}/{safe}", local)


def ensure_bundled_file(filename: str) -> Path | None:
    """Возвращает локальный файл из bundled_apks/ или скачивает его с GitHub Releases."""
    safe = Path(filename).name
    local = BUNDLED_DIR / safe
    if local.is_file() and local.stat().st_size > 100:
        return local
    for base in GITHUB_BUNDLED_MIRRORS:
        got = _download_from_github(f"{base}/{safe}", local)
        if got:
            return got
    return None


def list_global_pack() -> list[dict[str, Any]]:
    """Возвращает каталог всех извлечённых Global ColorOS 17 APK из global_apks/index.json."""
    import json
    idx_path = GLOBAL_APKS_DIR / "index.json"
    if not idx_path.is_file():
        return []
    try:
        return json.loads(idx_path.read_text(encoding="utf-8"))
    except Exception:
        return []


def build_global_apps_overlay_module(selected_files: list[str]) -> Path:
    """Собирает Magisk / KernelSU-Next ZIP-модуль для системной подмены выбранных Global ColorOS 17 APK (обходит конфликт подписей CN vs Global)."""
    OUT_MODULES_DIR.mkdir(parents=True, exist_ok=True)
    out_zip = OUT_MODULES_DIR / "ColorOS-Globalizer-GlobalApps.zip"
    pack = {item["file"]: item for item in list_global_pack()}

    chosen = [
        pack[f]
        for f in selected_files
        if f in pack and ((GLOBAL_APKS_DIR / f).is_file() or pack[f].get("device_path"))
    ]
    if not chosen:
        raise ValueError("Не выбрано ни одного доступного Global APK из пака")

    module_prop = (
        "id=coloros_global_apks_overlay\n"
        "name=ColorOS 17 Global APKs Overlay\n"
        "version=v1.0\n"
        "versionCode=100\n"
        "author=ColorOS Globalizer\n"
        f"description=Systemless Global ColorOS 17 APKs ({len(chosen)} apps)\n"
    )

    apply_lines = [
        "#!/system/bin/sh",
        'MODDIR="${0%/*}"',
        "bind_apk() {",
        '  SRC="$1"; DST="$2"; PKG="$3"; CNPKG="$4"',
        '  [ -f "$SRC" ] || return 0',
        '  if [ ! -f "$DST" ] && [ -n "$PKG" ]; then',
        '    FOUND=$(pm path "$PKG" 2>/dev/null | head -n 1 | cut -d: -f2)',
        '    case "$FOUND" in /my_stock/*|/my_product/*|/product/*|/system_ext/*|/system/*) DST="$FOUND" ;; esac',
        '  fi',
        '  if [ ! -f "$DST" ] && [ -n "$CNPKG" ]; then',
        '    FOUND=$(pm path "$CNPKG" 2>/dev/null | head -n 1 | cut -d: -f2)',
        '    case "$FOUND" in /my_stock/*|/my_product/*|/product/*|/system_ext/*|/system/*) DST="$FOUND" ;; esac',
        '  fi',
        '  if [ -f "$DST" ]; then',
        '    chmod 0644 "$SRC" 2>/dev/null || true',
        '    chown 0:0 "$SRC" 2>/dev/null || true',
        '    chcon u:object_r:system_file:s0 "$SRC" 2>/dev/null || true',
        '    grep -q " $DST " /proc/1/mounts 2>/dev/null || mount --bind "$SRC" "$DST" 2>/dev/null || true',
        '  fi',
        "}",
    ]

    customize_lines = [
        "#!/system/bin/sh",
        "ui_print '- Installing ColorOS 17 Global APKs Overlay...'",
        "mkdir -p $MODPATH/files",
    ]

    with zipfile.ZipFile(out_zip, "w", zipfile.ZIP_STORED) as zf:
        for item in chosen:
            fname = item["file"]
            apk_path = GLOBAL_APKS_DIR / fname
            dev_path = item.get("device_path") or ""
            rel_dst = item.get("orig_rel_path") or f"my_stock/app/{Path(fname).stem}/{fname}"
            pkg = item.get("package") or ""
            cn_pkg = item.get("cn_pkg") or ""
            if apk_path.is_file():
                zf.write(apk_path, f"files/{fname}")
            elif dev_path:
                customize_lines.append(f'if [ -f "{dev_path}" ]; then cp -f "{dev_path}" "$MODPATH/files/{fname}"; ui_print "  + {fname}"; fi')
            apply_lines.append(f'bind_apk "$MODDIR/files/{fname}" "/{rel_dst}" "{pkg}" "{cn_pkg}"')

        customize_lines.append("chmod 0755 $MODPATH/apply.sh $MODPATH/post-fs-data.sh $MODPATH/service.sh")
        apply_sh = "\n".join(apply_lines) + "\n"
        hook_sh = '#!/system/bin/sh\nsh "${0%/*}/apply.sh"\n'
        customize_sh = "\n".join(customize_lines) + "\n"
        zf.writestr("module.prop", module_prop)
        zf.writestr("customize.sh", customize_sh)
        zf.writestr("apply.sh", apply_sh)
        zf.writestr("post-fs-data.sh", hook_sh)
        zf.writestr("service.sh", hook_sh)
        zf.writestr("skip_mount", "")

    return out_zip
