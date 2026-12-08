"""ADB-движок для ColorOS Globalizer: деблоат, твики глобализации, массовые уведомления/батарея, замена APK и откат."""
from __future__ import annotations

import os
import re
import shutil
import subprocess
import time
import zipfile
from pathlib import Path
from typing import Any

from . import catalog, rollback

BASE_DIR = Path(__file__).resolve().parent.parent
APK_CACHE_DIR = BASE_DIR / "apk_cache"


def find_adb() -> str:
    """Ищет бинарник adb в системе или рядом с программой."""
    candidates = [
        os.environ.get("ADB_PATH", ""),
        str(BASE_DIR / "platform-tools" / "adb"),
        str(BASE_DIR / "platform-tools" / "adb.exe"),
        shutil.which("adb") or "",
        "/opt/homebrew/bin/adb",
        "/usr/local/bin/adb",
        str(Path.home() / "Library/Android/sdk/platform-tools/adb"),
        str(Path.home() / "Android/Sdk/platform-tools/adb"),
    ]
    for c in candidates:
        if c and Path(c).is_file():
            return c
    return "adb"


class AdbError(RuntimeError):
    pass


class AdbClient:
    def __init__(self, serial: str | None = None):
        self.adb_bin = find_adb()
        self.serial = serial

    def _cmd(self, *args: str, timeout: int = 30) -> subprocess.CompletedProcess:
        cmd = [self.adb_bin]
        if self.serial:
            cmd += ["-s", self.serial]
        cmd += list(args)
        try:
            return subprocess.run(
                cmd,
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=timeout,
            )
        except FileNotFoundError as exc:
            raise AdbError(
                "Не найден adb. Установите Android Platform Tools (brew install android-platform-tools) или положите adb в папку platform-tools."
            ) from exc
        except subprocess.TimeoutExpired as exc:
            raise AdbError(f"Таймаут команды ADB: {' '.join(args[:4])}") from exc

    def list_devices(self) -> list[dict[str, str]]:
        cp = self._cmd("devices", "-l")
        devices: list[dict[str, str]] = []
        for line in cp.stdout.splitlines()[1:]:
            line = line.strip()
            if not line:
                continue
            parts = line.split()
            if len(parts) < 2:
                continue
            serial, state = parts[0], parts[1]
            model = ""
            for token in parts[2:]:
                if token.startswith("model:"):
                    model = token.split(":", 1)[1]
            devices.append({"serial": serial, "state": state, "model": model})
        return devices

    def shell(self, *args: str, timeout: int = 30) -> str:
        cp = self._cmd("shell", *args, timeout=timeout)
        out = (cp.stdout or "").strip()
        err = (cp.stderr or "").strip()
        if cp.returncode != 0 and not out and err:
            return err
        return out

    def shell_rc(self, *args: str, timeout: int = 30) -> tuple[int, str]:
        cp = self._cmd("shell", *args, timeout=timeout)
        out = ((cp.stdout or "") + "\n" + (cp.stderr or "")).strip()
        return cp.returncode, out

    def su_shell(self, command: str, timeout: int = 30) -> tuple[int, str]:
        import shlex
        return self.shell_rc(f"su -c {shlex.quote(command)}", timeout=timeout)

    def has_root(self) -> bool:
        rc, out = self.su_shell("id", timeout=8)
        return rc == 0 and "uid=0" in out

    def get_device_info(self) -> dict[str, Any]:
        props = {
            "model": self.shell("getprop", "ro.product.model"),
            "market_name": self.shell("getprop", "ro.vendor.oplus.market.name")
            or self.shell("getprop", "ro.product.marketname")
            or self.shell("getprop", "ro.product.model"),
            "brand": self.shell("getprop", "ro.product.brand"),
            "android_ver": self.shell("getprop", "ro.build.version.release"),
            "sdk": self.shell("getprop", "ro.build.version.sdk"),
            "coloros_ver": self.shell("getprop", "ro.build.version.oplusrom.display")
            or self.shell("getprop", "ro.build.version.oplusrom")
            or self.shell("getprop", "ro.build.display.id"),
            "build_id": self.shell("getprop", "ro.build.display.id"),
            "region": self.shell("getprop", "persist.sys.oplus.region")
            or self.shell("getprop", "ro.oplus.pipeline.region")
            or "CN",
            "serial": self.serial or "",
            "has_root": self.has_root(),
        }
        return props

    # ------------------------------------------------------------------ # 
    #  Сбор состояния пакетов
    # ------------------------------------------------------------------ #
    def list_packages_state(self) -> dict[str, Any]:
        all_u = self._parse_pkg_list(self.shell("pm", "list", "packages", "-u", "--user", "0"))
        installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
        disabled = self._parse_pkg_list(self.shell("pm", "list", "packages", "-d", "--user", "0"))
        third_party = self._parse_pkg_list(self.shell("pm", "list", "packages", "-3", "--user", "0"))
        doze_wl = self._get_doze_whitelist()

        def pkg_status(pkg: str) -> str:
            if pkg not in installed:
                return "removed" if pkg in all_u else "absent"
            if pkg in disabled:
                return "disabled"
            return "enabled"

        preloads = []
        for pkg, (title, desc) in catalog.CN_PRELOADS.items():
            st = pkg_status(pkg)
            if st == "absent":
                continue
            preloads.append({
                "pkg": pkg,
                "title": title,
                "description": desc,
                "status": st,
                "recommended": True,
                "protected": pkg in catalog.KEEP_PROTECTED,
            })

        system_bloat = []
        for pkg, (title, desc, rec) in catalog.CN_SYSTEM_BLOAT.items():
            st = pkg_status(pkg)
            if st == "absent":
                continue
            system_bloat.append({
                "pkg": pkg,
                "title": title,
                "description": desc,
                "status": st,
                "recommended": rec,
                "protected": pkg in catalog.KEEP_PROTECTED,
            })

        # Пользовательские приложения для массовой настройки уведомлений и батареи
        user_apps = []
        for pkg in sorted(
            third_party,
            key=lambda p: (0 if p in catalog.IMPORTANT_APPS else 1, p.lower()),
        ):
            if pkg in catalog.CN_PRELOADS:
                continue
            user_apps.append({
                "pkg": pkg,
                "important": pkg in catalog.IMPORTANT_APPS,
                "disabled": pkg in disabled,
                "doze_whitelisted": pkg in doze_wl,
            })

        return {
            "preloads": preloads,
            "system_bloat": system_bloat,
            "user_apps": user_apps,
            "counts": {
                "installed": len(installed),
                "disabled": len(disabled),
                "third_party": len(third_party),
                "preloads_active": sum(1 for x in preloads if x["status"] == "enabled"),
                "bloat_active": sum(1 for x in system_bloat if x["status"] == "enabled"),
            },
        }

    @staticmethod
    def _parse_pkg_list(raw: str) -> set[str]:
        out = set()
        for line in raw.splitlines():
            line = line.strip()
            if line.startswith("package:"):
                out.add(line.split(":", 1)[1].strip())
        return out

    def _get_doze_whitelist(self) -> set[str]:
        raw = self.shell("dumpsys", "deviceidle", "whitelist")
        pkgs = set()
        for line in raw.splitlines():
            parts = line.strip().split(",")
            if len(parts) >= 2:
                pkgs.add(parts[1].strip())
        return pkgs

    # ------------------------------------------------------------------ #
    #  Безопасные примитивы с записью в Snapshot для отката
    # ------------------------------------------------------------------ #
    def get_setting(self, namespace: str, key: str) -> str:
        val = self.shell("settings", "get", namespace, key)
        return val.strip()

    def set_setting(self, namespace: str, key: str, value: str, snap: dict | None, note: str = "") -> str:
        before = self.get_setting(namespace, key)
        self.shell("settings", "put", namespace, key, value)
        if snap is not None:
            rollback.record_action(
                snap,
                kind="setting",
                target=f"{namespace}:{key}",
                before={"value": before},
                after={"value": value},
                note=note or f"settings put {namespace} {key} {value}",
            )
        return f"{namespace}/{key}: {before} -> {value}"

    def disable_package(self, pkg: str, snap: dict | None) -> tuple[bool, str]:
        if pkg in catalog.KEEP_PROTECTED:
            return False, f"Пакет {pkg} защищён ({catalog.KEEP_PROTECTED[pkg]})"
        rc, out = self.shell_rc("pm", "disable-user", "--user", "0", pkg)
        ok = rc == 0 or "disabled" in out.lower()
        if ok and snap is not None:
            rollback.record_action(
                snap,
                kind="pkg_disable",
                target=pkg,
                before={"status": "enabled"},
                after={"status": "disabled"},
                note=f"Отключён {pkg}",
            )
        return ok, out or ("Отключён" if ok else "Ошибка отключения")

    def remove_package(self, pkg: str, snap: dict | None) -> tuple[bool, str]:
        if pkg in catalog.KEEP_PROTECTED:
            return False, f"Пакет {pkg} защищён ({catalog.KEEP_PROTECTED[pkg]})"
        rc, out = self.shell_rc("pm", "uninstall", "--user", "0", pkg)
        ok = rc == 0 and "success" in out.lower()
        if ok and snap is not None:
            rollback.record_action(
                snap,
                kind="pkg_remove",
                target=pkg,
                before={"status": "enabled"},
                after={"status": "removed"},
                note=f"Убран из профиля {pkg}",
            )
        return ok, out or ("Убран из профиля" if ok else "Ошибка удаления")

    def restore_package(self, pkg: str) -> tuple[bool, str]:
        self.shell_rc("cmd", "package", "install-existing", "--user", "0", pkg)
        rc, out = self.shell_rc("pm", "enable", pkg)
        ok = rc == 0 or "enabled" in out.lower()
        return ok, out or ("Восстановлен" if ok else "Ошибка восстановления")

    # ------------------------------------------------------------------ #
    #  Массовые уведомления и батарея (без ручного тыканья 250 приложений)
    # ------------------------------------------------------------------ #
    def enable_notifications_batch(self, packages: list[str], snap: dict | None) -> list[dict[str, Any]]:
        results = []
        for pkg in packages:
            # 1. Android 13+ runtime permission POST_NOTIFICATIONS
            self.shell_rc("pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS")
            # 2. AppOps POST_NOTIFICATION + SYSTEM_ALERT_WINDOW (опционально) + VIBRATE
            self.shell_rc("appops", "set", pkg, "POST_NOTIFICATION", "allow")
            self.shell_rc("appops", "set", pkg, "WAKE_LOCK", "allow")
            # 3. Разрешаем каналы уведомлений через cmd notification (если поддерживается прошивкой)
            self.shell_rc("cmd", "notification", "set_dnd", "off")
            if snap is not None:
                rollback.record_action(
                    snap,
                    kind="notify",
                    target=pkg,
                    before={"notify": "default"},
                    after={"notify": "allow"},
                    note=f"Включены уведомления для {pkg}",
                )
            results.append({"pkg": pkg, "ok": True, "msg": "Уведомления разрешены"})
        return results

    def disable_notifications_batch(self, packages: list[str], snap: dict | None) -> list[dict[str, Any]]:
        results = []
        for pkg in packages:
            self.shell_rc("appops", "set", pkg, "POST_NOTIFICATION", "ignore")
            self.shell_rc("pm", "revoke", pkg, "android.permission.POST_NOTIFICATIONS")
            if snap is not None:
                rollback.record_action(
                    snap,
                    kind="notify",
                    target=pkg,
                    before={"notify": "allow"},
                    after={"notify": "ignore"},
                    note=f"Выключены уведомления для {pkg}",
                )
            results.append({"pkg": pkg, "ok": True, "msg": "Уведомления отключены"})
        return results

    def unrestrict_battery_batch(self, packages: list[str], snap: dict | None) -> list[dict[str, Any]]:
        results = []
        for pkg in packages:
            self.shell_rc("dumpsys", "deviceidle", "whitelist", f"+{pkg}")
            self.shell_rc("appops", "set", pkg, "RUN_IN_BACKGROUND", "allow")
            self.shell_rc("appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow")
            self.shell_rc("am", "set-standby-bucket", pkg, "active")
            if snap is not None:
                rollback.record_action(
                    snap,
                    kind="battery",
                    target=pkg,
                    before={"battery": "default"},
                    after={"battery": "unrestricted"},
                    note=f"Сняты ограничения батареи для {pkg}",
                )
            results.append({"pkg": pkg, "ok": True, "msg": "Батарея без ограничений + Doze whitelist"})
        return results

    # ------------------------------------------------------------------ #
    #  Твики глобализации ColorOS
    # ------------------------------------------------------------------ #
    def apply_tweak(self, tweak_id: str, snap: dict | None) -> dict[str, Any]:
        logs: list[str] = []
        if tweak_id == "disable_apk_verifier":
            logs.append(self.set_setting("global", "package_verifier_enable", "0", snap, "Отключение проверки APK"))
            logs.append(self.set_setting("global", "verifier_verify_adb_installs", "0", snap, "Отключение проверки ADB APK"))
            logs.append(self.set_setting("secure", "oplus_app_install_check", "0", snap, "Отключение проверки установки ColorOS"))
            ok, msg = self.disable_package("com.oplus.appdetail", snap)
            logs.append(f"com.oplus.appdetail: {msg}")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "global_search_dots":
            logs.append(self.set_setting("global", "supportIndicatorEntryMenu", "1", snap, "Включение поиска по точкам"))
            self.shell_rc("am", "force-stop", "com.android.launcher")
            logs.append("Лаунчер перезапущен. Нажмите на точки страниц на рабочем столе (или выберите «Глобальный поиск» в настройках рабочего стола).")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "disable_power_breeno":
            logs.append(self.set_setting("secure", "speech_assist_power_wakeup", "0", snap, "Отключение Breeno на кнопке питания"))
            logs.append(self.set_setting("global", "power_button_long_press", "1", snap, "Кнопка питания -> меню выключения"))
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "side_swipe_disable_cn_feed":
            ok, msg = self.disable_package("com.coloros.assistantscreen", snap)
            logs.append(f"Breeno Feed (com.coloros.assistantscreen): {msg}")
            self.shell_rc("am", "force-stop", "com.android.launcher")
            return {"id": tweak_id, "ok": ok, "logs": logs}

        if tweak_id == "side_swipe_google_discover_root":
            if not self.has_root():
                return {
                    "id": tweak_id,
                    "ok": False,
                    "logs": ["Требуется Root (su). Без Root используйте твик отключения Breeno Feed или установите Global Shelf."],
                }
            target_xml = "/my_region/etc/extension/com.oplus.app-features.xml"
            tmp_xml = "/data/local/tmp/cg_google_discover_features.xml"
            rc, content = self.su_shell(f"cat {target_xml}")
            if rc != 0 or "<extend_features>" not in content:
                return {"id": tweak_id, "ok": False, "logs": [f"Не удалось прочитать {target_xml}: {content}"]}
            if "com.android.launcher.REGION_NAME" in content:
                patched = re.sub(
                    r'(<app_feature\s+name="com\.android\.launcher\.REGION_NAME"[^>]*args="String:)[^"]*(")',
                    r'\1IN\2',
                    content,
                )
            else:
                insert = '\t<app_feature name="com.android.launcher.REGION_NAME" args="String:IN"/>\n'
                patched = content.replace("</extend_features>", insert + "</extend_features>")
            # Записываем патченный XML во временный файл через base64
            import base64
            b64 = base64.b64encode(patched.encode("utf-8")).decode("ascii")
            self.su_shell(f"echo '{b64}' | base64 -d > {tmp_xml} && chmod 644 {tmp_xml}")
            rc_m, out_m = self.su_shell(f"mount --bind {tmp_xml} {target_xml}")
            if rc_m != 0:
                return {"id": tweak_id, "ok": False, "logs": [f"Ошибка bind-mount: {out_m}"]}
            self.shell_rc("am", "force-stop", "com.android.launcher")
            if snap is not None:
                rollback.record_action(
                    snap,
                    kind="root_mount",
                    target=target_xml,
                    before={"mounted": False},
                    after={"mounted": True, "source": tmp_xml},
                    note="Bind-mount Google Discover (REGION_NAME=IN)",
                )
            logs.append("Bind-mount применён (REGION_NAME=IN). Лаунчер перезапущен — в настройках рабочего стола появится Google Discover.")
            logs.append("Внимание: bind-mount действует до перезагрузки. Для постоянного эффекта используйте Magisk-модуль AddOn-GoogleNews.zip.")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "fix_gms_and_aa":
            logs.append(self.set_setting("secure", "oplus_gms_enable", "1", snap, "Включение GMS"))
            gms_pkgs = [
                "com.google.android.gms",
                "com.google.android.gsf",
                "com.android.vending",
                "com.google.android.projection.gearhead",
            ]
            installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
            present = [p for p in gms_pkgs if p in installed]
            self.unrestrict_battery_batch(present, snap)
            logs.append(f"Добавлены в белый список Doze и фона: {', '.join(present) or 'не найдены'}")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "fix_link_to_windows":
            ok, msg = self.disable_package("com.oplus.heysynergy", snap)
            logs.append(f"com.oplus.heysynergy: {msg}")
            installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
            if "com.microsoft.appmanager" in installed:
                self.unrestrict_battery_batch(["com.microsoft.appmanager"], snap)
                self.enable_notifications_batch(["com.microsoft.appmanager"], snap)
                logs.append("Microsoft Link to Windows: уведомления и фон без ограничений включены.")
            else:
                logs.append("Microsoft Link to Windows (com.microsoft.appmanager) пока не установлен — установите его во вкладке «Замена APK» или из Play Store.")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "fix_nfc_mirpay":
            logs.append(self.set_setting("secure", "nfc_payment_foreground", "1", snap, "Приоритет активного платёжного приложения NFC"))
            for p in ("com.finshell.wallet", "com.unionpay.tsmservice"):
                _, msg = self.disable_package(p, snap)
                logs.append(f"{p}: {msg}")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "disable_cn_telemetry_ads":
            logs.append(self.set_setting("system", "oplus_customize_ad_switch", "0", snap, "Отключение системной рекламы ColorOS"))
            logs.append(self.set_setting("secure", "ad_switch", "0", snap, "Отключение рекламных рекомендаций"))
            for p in ("com.oplus.statistics.rom", "com.oplus.logkit", "com.oplus.crashbox", "com.oplus.commercial"):
                _, msg = self.disable_package(p, snap)
                logs.append(f"{p}: {msg}")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "fix_contacts_google_role":
            installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
            changed = False
            if "com.google.android.dialer" in installed:
                prev = self.shell("cmd", "role", "get-role-holders", "android.app.role.DIALER")
                self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.DIALER", "com.google.android.dialer")
                if snap is not None:
                    rollback.record_action(snap, "role", "android.app.role.DIALER", {"holder": prev}, {"holder": "com.google.android.dialer"}, "Google Телефон по умолчанию")
                logs.append("Google Телефон назначен звонилкой по умолчанию.")
                changed = True
            if "com.google.android.apps.messaging" in installed:
                prev = self.shell("cmd", "role", "get-role-holders", "android.app.role.SMS")
                self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.SMS", "com.google.android.apps.messaging")
                if snap is not None:
                    rollback.record_action(snap, "role", "android.app.role.SMS", {"holder": prev}, {"holder": "com.google.android.apps.messaging"}, "Google Сообщения по умолчанию")
                logs.append("Google Сообщения назначены SMS по умолчанию.")
                changed = True
            if not changed:
                logs.append("Google Телефон / Сообщения не установлены на устройстве.")
            return {"id": tweak_id, "ok": changed, "logs": logs}

        if tweak_id == "fix_global_wearos_watch":
            _, msg = self.disable_package("com.heytap.health", snap)
            logs.append(f"HeyTap Health CN (com.heytap.health): {msg}")
            wear_pkgs = [
                "com.google.android.gms",
                "com.google.android.wearable.app",
                "com.google.android.apps.wear.companion",
                "com.samsung.android.app.watchmanager",
                "com.samsung.android.app.watchmanagerstub",
                "com.samsung.android.geargplugin",
                "com.samsung.android.waterplugin",
                "com.samsung.android.watch6manager",
                "com.samsung.android.watch7manager",
                "com.heytap.health.international",
            ]
            installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
            present = [p for p in wear_pkgs if p in installed]
            if present:
                self.unrestrict_battery_batch(present, snap)
                self.enable_notifications_batch(present, snap)
                logs.append(f"Doze + уведомления включены для часов: {', '.join(present)}")
            self.shell_rc("pm", "enable", "com.google.android.gms/com.google.android.gms.wearable.service.WearableService")
            self.shell_rc("pm", "enable", "com.google.android.gms/com.google.android.gms.wearable.service.WearableControlService")
            if self.has_root():
                self.su_shell('[ "$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)" = "false" ] && setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true')
                logs.append("GMS WearableService включён (для полного снятия services_updater/cn.google.services установите Root-патч с галочкой Global-часы и перезагрузите телефон).")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "fix_bt_a2dp_wearcheck":
            if not self.has_root():
                return {"id": tweak_id, "ok": False, "logs": ["Для записи persist.sys.bluetooth.wearcheck_support требуется Root (su)."]}
            prev = self.shell("getprop", "persist.sys.bluetooth.wearcheck_support")
            self.su_shell(
                "setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true; "
                "command -v resetprop >/dev/null 2>&1 && resetprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true"
            )
            now = self.shell("getprop", "persist.sys.bluetooth.wearcheck_support")
            if snap is not None:
                rollback.record_action(snap, "prop", "persist.sys.bluetooth.wearcheck_support", {"value": prev}, {"value": now or "true"}, "Фикс Bluetooth A2DP/HFP wearcheck_support=true")
            logs.append(f"persist.sys.bluetooth.wearcheck_support: {prev or '(empty)'} → {now or 'true'} (переподключите наушники или выполните мягкий ребут).")
            return {"id": tweak_id, "ok": True, "logs": logs}

        if tweak_id == "fix_external_desktop_safe":
            logs.append(self.set_setting("global", "development_override_desktop_experience_features", "0", snap, "Защита лаунчера ColorOS: отключение AOSP Multi-Desk на экране телефона"))
            logs.append(self.set_setting("global", "force_desktop_mode_on_external_displays", "1", snap, "Режим рабочего стола на внешнем дисплее"))
            logs.append(self.set_setting("global", "enable_freeform_support", "1", snap, "Поддержка оконного режима (freeform)"))
            logs.append(self.set_setting("global", "enable_non_resizable_multi_window", "1", snap, "Оконный режим для любых приложений"))
            logs.append(self.set_setting("global", "force_resizable_activities", "1", snap, "Изменение размера окон"))
            logs.append(self.set_setting("secure", "mirror_built_in_display", "0", snap, "Внешний монитор в режиме расширения (не зеркало)"))
            if self.has_root():
                self.su_shell(
                    "setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true; "
                    "setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true; "
                    "command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true; "
                    "command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true"
                )
                logs.append("Root props Extended Display выставлены с защитой внутреннего экрана (desktop_mode_enforce_device_restrictions=true).")
            logs.append("Для полного вступления в силу enable_freeform_support выполните мягкий ребут.")
            return {"id": tweak_id, "ok": True, "logs": logs}

        return {"id": tweak_id, "ok": False, "logs": [f"Неизвестный твик: {tweak_id}"]}

    # ------------------------------------------------------------------ #
    #  Замена China APK -> Global APK
    # ------------------------------------------------------------------ #
    def inspect_apk(self, apk_path: Path) -> dict[str, Any]:
        with zipfile.ZipFile(apk_path, "r") as zf:
            raw = zf.read("AndroidManifest.xml")
        pkg = catalog.manifest_package_id(raw)
        return {"package": pkg, "size_mb": round(apk_path.stat().st_size / (1024 * 1024), 2), "name": apk_path.name}

    def replace_china_apk(
        self,
        apk_path: Path,
        cn_pkg: str,
        disable_cn: bool,
        snap: dict | None,
    ) -> dict[str, Any]:
        logs: list[str] = []
        info = self.inspect_apk(apk_path)
        global_pkg = info["package"]
        logs.append(f"APK: {info['name']} ({global_pkg}, {info['size_mb']} MB)")

        installed_before = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
        was_installed = global_pkg in installed_before

        cp = self._cmd("install", "-r", "-g", "-d", str(apk_path), timeout=180)
        out = ((cp.stdout or "") + "\n" + (cp.stderr or "")).strip()
        if cp.returncode != 0 or "success" not in out.lower():
            return {"ok": False, "package": global_pkg, "logs": logs + [f"Ошибка установки APK: {out}"]}
        logs.append(f"Установлен {global_pkg}")

        if snap is not None and not was_installed:
            rollback.record_action(
                snap,
                kind="pkg_install",
                target=global_pkg,
                before={"installed": False},
                after={"installed": True, "apk": apk_path.name},
                note=f"Установлен Global APK {global_pkg}",
            )

        if disable_cn and cn_pkg and cn_pkg != global_pkg:
            if cn_pkg in ("com.android.contacts", "com.android.mms"):
                logs.append(f"Китайский пакет {cn_pkg} оставлен активным для безопасности системы (используйте ярлык и роль по умолчанию).")
            else:
                ok, msg = self.disable_package(cn_pkg, snap)
                logs.append(f"Отключение CN ({cn_pkg}): {msg}")

        # Автоматически назначаем роли, если это звонилка/SMS/браузер
        if global_pkg == "com.google.android.dialer":
            self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.DIALER", global_pkg)
            logs.append("Назначен звонилкой по умолчанию.")
        elif global_pkg == "com.google.android.apps.messaging":
            self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.SMS", global_pkg)
            logs.append("Назначен SMS по умолчанию.")
        elif global_pkg == "com.android.chrome":
            self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.BROWSER", global_pkg)
            logs.append("Назначен браузером по умолчанию.")

        return {"ok": True, "package": global_pkg, "logs": logs}

    def replace_china_apk_from_device(
        self,
        device_apk_path: str,
        global_pkg: str,
        cn_pkg: str,
        disable_cn: bool,
        snap: dict | None,
    ) -> dict[str, Any]:
        logs: list[str] = [f"APK на телефоне: {device_apk_path} ({global_pkg})"]
        installed_before = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
        was_installed = global_pkg in installed_before

        tmp_apk = "/data/local/tmp/cg_global_inst.apk"
        rc, out = self.shell_rc(
            f'cp -f "{device_apk_path}" "{tmp_apk}" && pm install -r -g -d "{tmp_apk}"; RC=$?; rm -f "{tmp_apk}"; exit $RC',
            timeout=180,
        )
        if (rc != 0 or "success" not in out.lower()) and "INSTALL_FAILED_CONFLICTING_PROVIDER" in out and cn_pkg and disable_cn:
            logs.append(f"Конфликт провайдера с {cn_pkg} — удаляю CN-версию для user 0 (обратимо через откат) и повторяю установку...")
            self.remove_package_for_user(cn_pkg, snap)
            rc, out = self.shell_rc(
                f'cp -f "{device_apk_path}" "{tmp_apk}" && pm install -r -g -d "{tmp_apk}"; RC=$?; rm -f "{tmp_apk}"; exit $RC',
                timeout=180,
            )
        if rc != 0 or "success" not in out.lower():
            return {"ok": False, "package": global_pkg, "logs": logs + [f"Ошибка установки APK: {out}"]}
        logs.append(f"Установлен {global_pkg}")

        if snap is not None and not was_installed:
            rollback.record_action(
                snap,
                kind="pkg_install",
                target=global_pkg,
                before={"installed": False},
                after={"installed": True, "apk": Path(device_apk_path).name},
                note=f"Установлен Global APK {global_pkg}",
            )

        if disable_cn and cn_pkg and cn_pkg != global_pkg:
            if cn_pkg in ("com.android.contacts", "com.android.mms"):
                logs.append(f"Китайский пакет {cn_pkg} оставлен активным для безопасности системы.")
            else:
                _, msg = self.disable_package(cn_pkg, snap)
                logs.append(f"Отключение CN ({cn_pkg}): {msg}")

        if global_pkg == "com.google.android.dialer":
            self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.DIALER", global_pkg)
            logs.append("Назначен звонилкой по умолчанию.")
        elif global_pkg == "com.google.android.apps.messaging":
            self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.SMS", global_pkg)
            logs.append("Назначен SMS по умолчанию.")
        elif global_pkg == "com.android.chrome":
            self.shell_rc("cmd", "role", "add-role-holder", "android.app.role.BROWSER", global_pkg)
            logs.append("Назначен браузером по умолчанию.")

        return {"ok": True, "package": global_pkg, "logs": logs}

    # ------------------------------------------------------------------ #
    #  Полный откат снимка (Rollback)
    # ------------------------------------------------------------------ #
    def rollback_snapshot(self, snap_id: str) -> dict[str, Any]:
        snap = rollback.load_snapshot(snap_id)
        actions = list(reversed(snap.get("actions", [])))
        logs: list[str] = []
        reverted = 0

        for act in actions:
            kind = act.get("kind")
            target = act.get("target", "")
            before = act.get("before", {})

            if kind in ("pkg_disable", "pkg_remove"):
                ok, msg = self.restore_package(target)
                logs.append(f"[Восстановление пакета] {target}: {'OK' if ok else msg}")
                reverted += 1
            elif kind == "pkg_install":
                rc, out = self.shell_rc("pm", "uninstall", "--user", "0", target)
                logs.append(f"[Удаление установленного APK] {target}: {out or 'OK'}")
                reverted += 1
            elif kind == "setting":
                ns, key = target.split(":", 1)
                old_val = before.get("value", "null")
                if not old_val or old_val == "null":
                    self.shell_rc("settings", "delete", ns, key)
                    logs.append(f"[Настройка] удалена {ns}/{key}")
                else:
                    self.shell_rc("settings", "put", ns, key, old_val)
                    logs.append(f"[Настройка] {ns}/{key} <- {old_val}")
                reverted += 1
            elif kind == "notify":
                self.shell_rc("appops", "set", target, "POST_NOTIFICATION", "default")
                logs.append(f"[Уведомления] {target} -> default")
                reverted += 1
            elif kind == "battery":
                self.shell_rc("dumpsys", "deviceidle", "whitelist", f"-{target}")
                self.shell_rc("appops", "set", target, "RUN_IN_BACKGROUND", "default")
                self.shell_rc("appops", "set", target, "RUN_ANY_IN_BACKGROUND", "default")
                logs.append(f"[Батарея] {target} -> default")
                reverted += 1
            elif kind == "role":
                holder = (before.get("holder") or "").strip()
                if holder:
                    self.shell_rc("cmd", "role", "add-role-holder", target, holder.splitlines()[0].strip())
                    logs.append(f"[Роль] {target} <- {holder}")
                reverted += 1
            elif kind == "root_mount":
                rc, out = self.su_shell(f"umount {target}")
                self.shell_rc("am", "force-stop", "com.android.launcher")
                logs.append(f"[Root mount] umount {target}: {'OK' if rc == 0 else out}")
                reverted += 1

        return {"ok": True, "snap_id": snap_id, "reverted": reverted, "logs": logs}

    # ------------------------------------------------------------------ #
    #  Пресет: подготовка к разблокировке загрузчика (Deep Testing + аккаунт)
    # ------------------------------------------------------------------ #
    def prepare_bootloader_unlock(self, snap: dict | None) -> dict[str, Any]:
        logs: list[str] = []
        restored = 0
        for pkg, title in catalog.UNLOCK_ACCOUNT_SERVICES:
            if pkg == "com.coloros.deeptesting":
                continue
            ok, msg = self.restore_package(pkg)
            if ok:
                restored += 1
            logs.append(f"[Сервис аккаунта/OTA] {title} ({pkg}): {'Восстановлен/Активен' if ok else msg}")

        # Ставим встроенный DeepTesting.apk (вытянут с OnePlus 16)
        bundled_dt = BASE_DIR / "bundled_apks" / "DeepTesting.apk"
        if bundled_dt.is_file():
            cp = self._cmd("install", "-r", "-g", str(bundled_dt), timeout=120)
            out = ((cp.stdout or "") + "\n" + (cp.stderr or "")).strip()
            if cp.returncode == 0 or "success" in out.lower():
                logs.append("Deep Testing (com.coloros.deeptesting) установлен из встроенного пакета!")
                if snap is not None:
                    rollback.record_action(snap, "pkg_install", "com.coloros.deeptesting", {"installed": False}, {"installed": True}, "Установка Deep Testing")
            else:
                logs.append(f"Установка Deep Testing: {out}")
        else:
            logs.append("Встроенный DeepTesting.apk не найден в bundled_apks/.")

        # Снимаем ограничения батареи и включаем уведомления для Deep Testing и аккаунта
        key_pkgs = ["com.coloros.deeptesting", "com.oplus.account", "com.heytap.vip", "com.heytap.mcs"]
        installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
        present = [p for p in key_pkgs if p in installed]
        if present:
            self.enable_notifications_batch(present, snap)
            self.unrestrict_battery_batch(present, snap)
            logs.append(f"Уведомления и фон без ограничений включены для: {', '.join(present)}")

        logs.append("Готово! Откройте «Настройки → Вход в аккаунт HeyTap/OnePlus», затем запустите Deep Testing и подайте заявку.")
        return {"ok": True, "restored": restored, "logs": logs}

    # ------------------------------------------------------------------ #
    #  Root-модули: установка Magisk / KernelSU-Next / APatch ZIP
    # ------------------------------------------------------------------ #
    def install_root_module(self, zip_path: Path) -> dict[str, Any]:
        logs: list[str] = []
        if not zip_path.is_file():
            return {"ok": False, "logs": [f"Файл не найден: {zip_path}"]}
        remote_dl = f"/sdcard/Download/{zip_path.name}"
        cp_push = self._cmd("push", str(zip_path), remote_dl, timeout=120)
        if cp_push.returncode != 0:
            return {"ok": False, "logs": [f"Ошибка копирования на телефон: {cp_push.stderr or cp_push.stdout}"]}
        logs.append(f"Файл скопирован в {remote_dl}")

        if not self.has_root():
            logs.append("Root (su) сейчас не активен — откройте KernelSU-Next / Magisk и установите ZIP вручную из папки Download.")
            return {"ok": True, "installed_directly": False, "logs": logs}

        # Пробуем установить напрямую через ksud / apd / magisk
        for cmd_tpl, label in [
            (f"/data/adb/ksud module install '{remote_dl}'", "KernelSU-Next (ksud)"),
            (f"/data/adb/ksu/bin/ksud module install '{remote_dl}'", "KernelSU (ksud)"),
            (f"/data/adb/apd module install '{remote_dl}'", "APatch (apd)"),
            (f"magisk --install-module '{remote_dl}'", "Magisk"),
        ]:
            rc, out = self.su_shell(cmd_tpl, timeout=90)
            if rc == 0 and "not found" not in out.lower():
                logs.append(f"Модуль успешно установлен через {label}!")
                if out:
                    logs.append(out[:600])
                # Если это наш модуль ColorOS Globalizer — сразу применяем apply.sh без перезагрузки!
                if "ColorOS-Globalizer" in zip_path.name:
                    mod_id = "coloros_global_apks_overlay" if "GlobalApps" in zip_path.name else "coloros_globalizer_patch"
                    self.su_shell(
                        f"if [ -f /data/adb/modules_update/{mod_id}/apply.sh ]; then "
                        f"sh /data/adb/modules_update/{mod_id}/apply.sh; "
                        f"elif [ -f /data/adb/modules/{mod_id}/apply.sh ]; then "
                        f"sh /data/adb/modules/{mod_id}/apply.sh; fi"
                    )
                    self.shell_rc("am", "force-stop", "com.android.launcher")
                    logs.append("apply.sh выполнен сразу на лету + лаунчер перезапущен.")
                return {"ok": True, "installed_directly": True, "logs": logs}

        logs.append("CLI-установщик KSU/Magisk не найден — установите ZIP из /sdcard/Download/ через менеджер KernelSU-Next / Magisk.")
        return {"ok": True, "installed_directly": False, "logs": logs}

    BUNDLED_TARGETS: dict[str, tuple[str, str]] = {
        "AddOn-GoogleNews.zip": ("zip", "GoogleNewsOnCOS16"),
        "LSPosed-v2.0.2-7668-release.zip": ("zip", "zygisk_lsposed"),
        "ColorOS-Globalizer-RootPatch.zip": ("zip", "coloros_globalizer_patch"),
        "ColorOS-Globalizer-GlobalApps.zip": ("zip", "coloros_global_apks_overlay"),
        "bindhosts.zip": ("zip", "bindhosts"),
        "ASB-V32.zip": ("zip", "AutoSystemBoost"),
        "volumealert_bypass.zip": ("zip", "volumealert_bypass"),
        "devname.zip": ("zip", "changename15"),
        "BootAnimation_glitch.zip": ("zip", "BootAnimation"),
        "HapticControlV1.1.zip": ("zip", "HapticControl"),
        "DeepTesting.apk": ("apk", "com.coloros.deeptesting"),
        "Lsposed-manager.apk": ("apk", "org.lsposed.manager"),
        "LuckyTool_v1.3.4.20950.apk": ("apk", "com.luckyzyx.luckytool"),
        "Oplus+Assistant+Hook.apk": ("apk", "com.xdreamllc.oplus"),
        "ColorOS+AOD+Hook.apk": ("apk", "com.laker.colorosaodhook"),
        "OP16HzUnlock-2.5.apk": ("apk", "com.op16.hzunlock"),
        "UfoHzTest-1.2.apk": ("apk", "com.op16.ufohztest"),
        "Emula-Phone-1.0.53-build73.apk": ("apk", "dev.dunno.emula"),
        "OP16DesktopMode-1.1.apk": ("apk", "com.op16.desktopmode"),
        "OP16WirelessAdb-1.1.apk": ("apk", "com.op16.wirelessadb"),
        "ColorOS-Globalizer-1.1.0.apk": ("apk", "com.kostubet.globalizer"),
        "ColorOS-Globalizer-1.0.0.apk": ("apk", "com.kostubet.globalizer"),
    }

    def reboot_device(self, mode: str = "soft") -> dict[str, Any]:
        if mode == "soft":
            if not self.has_root():
                return {"ok": False, "logs": ["Для мягкой перезагрузки (Soft Reboot) требуется Root (su)."]}
            # Безопасный KernelSU soft-reboot: сохраняет Zygisk Next / Vector и убивает старые дубли encored/COPG до рестарта
            soft_cmd = (
                "for p in $(ps -A -o PID,ARGS 2>/dev/null | grep -E 'encored|copg_proxy\\.sh|/modules/COPG/controller' | grep -v grep | awk '{print $1}'); do "
                "  kill -9 \"$p\" 2>/dev/null || true; "
                "done; "
                "if [ -x /data/adb/ksud ]; then /data/adb/ksud soft-reboot; "
                "elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud soft-reboot; "
                "else setprop ctl.restart zygote; fi"
            )
            self.su_shell(soft_cmd, timeout=15)
            return {"ok": True, "logs": ["⚡ Выполняется безопасная мягкая перезагрузка (ksud soft-reboot с сохранением Zygisk Next + зачисткой дублей демонов)..."]}
        if mode == "userspace":
            if self.has_root():
                self.su_shell("svc power reboot userspace || setprop ctl.restart zygote", timeout=10)
            else:
                self.shell_rc("svc", "power", "reboot", "userspace", timeout=10)
            return {"ok": True, "logs": ["Выполняется перезагрузка Userspace..."]}
        self._cmd("reboot", timeout=15)
        return {"ok": True, "logs": ["🔁 Выполняется полная перезагрузка смартфона..."]}

    def uninstall_root_module(self, module_id: str) -> dict[str, Any]:
        logs: list[str] = []
        if not self.has_root():
            return {"ok": False, "logs": ["Требуется Root (su) для удаления модуля."]}
        safe_id = re.sub(r"[^A-Za-z0-9._-]+", "", module_id)
        if not safe_id:
            return {"ok": False, "logs": ["Неверный ID модуля"]}
        cmd = (
            f"for d in /data/adb/modules/{safe_id} /data/adb/modules_update/{safe_id}; do "
            f"  [ -f \"$d/uninstall.sh\" ] && sh \"$d/uninstall.sh\" 2>/dev/null || true; "
            f"done; "
            f"if [ -x /data/adb/ksud ]; then /data/adb/ksud module uninstall '{safe_id}' 2>/dev/null || true; "
            f"elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud module uninstall '{safe_id}' 2>/dev/null || true; "
            f"elif [ -x /data/adb/apd ]; then /data/adb/apd module uninstall '{safe_id}' 2>/dev/null || true; fi; "
            f"[ -d /data/adb/modules/{safe_id} ] && touch /data/adb/modules/{safe_id}/remove; "
            f"rm -rf /data/adb/modules_update/{safe_id} 2>/dev/null || true; "
            f"echo REMOVED_OK"
        )
        rc, out = self.su_shell(cmd, timeout=30)
        if safe_id == "coloros_globalizer_patch":
            self.su_shell(
                "for p in /my_product/etc/permissions/oplus_google_cn_gms_features.xml "
                "/my_product/etc/permissions/oplus.feature.control_cn_gms.xml "
                "/my_product/etc/config/sys_gms_download_app_whitelist.xml "
                "/my_region/etc/extension/com.oplus.app-features.xml "
                "/my_region/etc/battery/sys_deviceidle_whitelist.xml; do umount -l \"$p\" 2>/dev/null || true; done"
            )
            self.shell_rc("am", "force-stop", "com.android.launcher")
        logs.append(f"Модуль {safe_id} удалён / помечен на удаление (перезагрузите смартфон для полной очистки).")
        if out:
            logs.append(out[:300])
        return {"ok": rc == 0 or "REMOVED_OK" in out, "logs": logs}

    def uninstall_bundled_file(self, filename: str) -> dict[str, Any]:
        safe = Path(filename).name
        target = self.BUNDLED_TARGETS.get(safe)
        if not target:
            return {"ok": False, "logs": [f"Неизвестный пакет/модуль для {safe}"]}
        kind, ident = target
        if kind == "zip":
            return self.uninstall_root_module(ident)
        rc, out = self.shell_rc("pm", "uninstall", ident)
        if rc != 0:
            rc, out = self.shell_rc("pm", "uninstall", "--user", "0", ident)
        ok = rc == 0 or "success" in out.lower()
        return {"ok": ok, "logs": [f"Удаление {safe} ({ident}): {out or ('OK' if ok else 'Ошибка')}"]}

    def install_bundled_file(self, filename: str, snap: dict | None) -> dict[str, Any]:
        from . import root_module
        path = root_module.ensure_bundled_file(filename)
        if not path or not path.is_file():
            return {"ok": False, "logs": [f"Файл {filename} не найден локально и не удалось скачать с GitHub Releases"]}
        if path.suffix.lower() == ".zip":
            return self.install_root_module(path)
        res = self.replace_china_apk(path, cn_pkg="", disable_cn=False, snap=snap)
        if res.get("ok") and res.get("package") == "dev.dunno.emula":
            grant_cmd = (
                "pm grant --user 0 dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || "
                "pm grant dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
                "pm grant --user 0 dev.dunno.emula android.permission.POST_NOTIFICATIONS 2>/dev/null || true; "
                "pm grant --user 0 dev.dunno.emula android.permission.BLUETOOTH_CONNECT 2>/dev/null || true; "
                "dumpsys deviceidle whitelist +dev.dunno.emula 2>/dev/null || true"
            )
            if self.has_root():
                self.su_shell(grant_cmd, timeout=15)
            else:
                self.shell_rc(grant_cmd, timeout=15)
            res.setdefault("logs", []).append("Emula настроена автоматически: выданы WRITE_SECURE_SETTINGS, POST_NOTIFICATIONS, BLUETOOTH_CONNECT и добавлена в Doze whitelist.")
        return res

    def pull_global_apks_from_device(self) -> dict[str, Any]:
        """Вытягивает установленные Global Google/OnePlus APK с текущего телефона в apk_cache/."""
        APK_CACHE_DIR.mkdir(parents=True, exist_ok=True)
        targets = [pair["global_pkg"] for pair in catalog.CHINA_TO_GLOBAL_PAIRS if pair.get("global_pkg")]
        installed = self._parse_pkg_list(self.shell("pm", "list", "packages", "--user", "0"))
        pulled = []
        logs = []
        for pkg in targets:
            if pkg not in installed:
                continue
            raw_path = self.shell("pm", "path", pkg).splitlines()
            base = next((l.split(":", 1)[1].strip() for l in raw_path if "base.apk" in l), "")
            if not base and raw_path and ":" in raw_path[0]:
                base = raw_path[0].split(":", 1)[1].strip()
            if not base:
                continue
            dest = APK_CACHE_DIR / f"{pkg}.apk"
            cp = self._cmd("pull", base, str(dest), timeout=120)
            if cp.returncode == 0 and dest.is_file():
                pulled.append({"pkg": pkg, "name": dest.name, "size_mb": round(dest.stat().st_size / (1024 * 1024), 2)})
                logs.append(f"Сохранён Global APK: {pkg} ({dest.name})")
        if not pulled:
            logs.append("На устройстве не найдено установленных Global-пакетов из каталога.")
        return {"ok": True, "pulled": pulled, "logs": logs}

    # ------------------------------------------------------------------ #
    #  Живая перепроверка статуса всех твиков, APK и Root-патчей
    # ------------------------------------------------------------------ #
    def inspect_live_status(self) -> dict[str, Any]:
        script = " && ".join([
            'echo "PV=$(settings get global package_verifier_enable 2>/dev/null)"',
            'echo "OIC=$(settings get secure oplus_app_install_check 2>/dev/null)"',
            'echo "DOTS=$(settings get global supportIndicatorEntryMenu 2>/dev/null)"',
            'echo "BRN=$(settings get secure speech_assist_power_wakeup 2>/dev/null)"',
            'echo "GMS=$(settings get secure oplus_gms_enable 2>/dev/null)"',
            'echo "NFC=$(settings get secure nfc_payment_foreground 2>/dev/null)"',
            'echo "AD1=$(settings get system oplus_customize_ad_switch 2>/dev/null)"',
            'echo "AD2=$(settings get secure ad_switch 2>/dev/null)"',
            'echo "DIALER=$(cmd role get-role-holders android.app.role.DIALER 2>/dev/null | tr "\n" " ")"',
            'echo "SMS=$(cmd role get-role-holders android.app.role.SMS 2>/dev/null | tr "\n" " ")"',
            'echo "P_GMS=$(getprop persist.sys.oplus.gservicesRestricted 2>/dev/null)"',
            'echo "P_DESK=$(getprop persist.wm.debug.enforce_display_extended_mode 2>/dev/null)"',
            'echo "P_DESK_RES=$(getprop persist.wm.debug.desktop_mode_enforce_device_restrictions 2>/dev/null)"',
            'echo "DEV_DESK=$(settings get global development_override_desktop_experience_features 2>/dev/null)"',
            'echo "EXT_DESK=$(settings get global force_desktop_mode_on_external_displays 2>/dev/null)"',
            'echo "MIRROR=$(settings get secure mirror_built_in_display 2>/dev/null)"',
            'echo "P_VOLTE=$(getprop persist.dbg.ims_volte_enable 2>/dev/null)"',
            'echo "P_WEAR=$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)"',
            r'echo "FEAT_CN=$(pm list features 2>/dev/null | grep -E "cn\.google\.services|services_updater" | tr "\n" ",")"',
            'echo "---ENABLED---"', 'pm list packages -e --user 0 2>/dev/null',
            'echo "---DISABLED---"', 'pm list packages -d --user 0 2>/dev/null',
            'echo "---DOZE---"', 'dumpsys deviceidle whitelist 2>/dev/null',
        ])
        raw = self.shell(script, timeout=25)
        kv: dict[str, str] = {}
        enabled: set[str] = set()
        disabled: set[str] = set()
        doze_wl: set[str] = set()
        section = "kv"
        for line in raw.splitlines():
            s = line.strip()
            if s == "---ENABLED---":
                section = "enabled"; continue
            if s == "---DISABLED---":
                section = "disabled"; continue
            if s == "---DOZE---":
                section = "doze"; continue
            if section == "kv" and "=" in s:
                k, v = s.split("=", 1)
                kv[k] = v.strip()
            elif section == "enabled" and s.startswith("package:"):
                enabled.add(s.split("package:", 1)[1].strip())
            elif section == "disabled" and s.startswith("package:"):
                disabled.add(s.split("package:", 1)[1].strip())
            elif section == "doze" and "," in s:
                parts = s.split(",")
                if len(parts) >= 2:
                    doze_wl.add(parts[1].strip())

        has_root = self.has_root()
        mounts_txt = ""
        reg_xml = ""
        gms_xml = ""
        active_mods: set[str] = set()
        if has_root:
            _, r_out = self.su_shell(
                'cat /proc/1/mounts 2>/dev/null | grep -E "oplus|my_region|my_stock|my_product|product|system_ext" || true; '
                'echo "---REG---"; grep -E "REGION_NAME|enable_non_primary_sa_switch" /my_region/etc/extension/com.oplus.app-features.xml 2>/dev/null || true; '
                'echo "---GMSXML---"; cat /my_product/etc/permissions/oplus_google_cn_gms_features.xml 2>/dev/null || true; '
                'echo "---MODS---"; '
                'for d in /data/adb/modules/* /data/adb/modules_update/*; do '
                '  [ -d "$d" ] && [ ! -f "$d/remove" ] && [ ! -f "$d/disable" ] && basename "$d"; '
                'done 2>/dev/null || true',
                timeout=15,
            )
            if "---REG---" in r_out:
                mounts_txt, rest = r_out.split("---REG---", 1)
                if "---GMSXML---" in rest:
                    reg_xml, rest2 = rest.split("---GMSXML---", 1)
                    if "---MODS---" in rest2:
                        gms_xml, mods_txt = rest2.split("---MODS---", 1)
                        active_mods = {m.strip() for m in mods_txt.splitlines() if m.strip()}
        mod_patch = "coloros_globalizer_patch" in active_mods
        mod_overlay = "coloros_global_apks_overlay" in active_mods

        def is_off(pkg: str) -> bool:
            return pkg in disabled or pkg not in enabled

        discover_active = ("String:IN" in reg_xml) or ("com.oplus.app-features.xml" in mounts_txt)
        tweaks_status = {
            "disable_apk_verifier": {
                "applied": kv.get("PV") == "0" and kv.get("OIC") == "0" and is_off("com.oplus.appdetail"),
                "detail": f"verifier={kv.get('PV','?')}, check={kv.get('OIC','?')}, appdetail={'выкл' if is_off('com.oplus.appdetail') else 'вкл'}",
            },
            "global_search_dots": {
                "applied": kv.get("DOTS") == "1",
                "detail": f"supportIndicatorEntryMenu={kv.get('DOTS','?')}",
            },
            "disable_power_breeno": {
                "applied": kv.get("BRN") == "0",
                "detail": f"speech_assist_power_wakeup={kv.get('BRN','?')}",
            },
            "side_swipe_disable_cn_feed": {
                "applied": is_off("com.coloros.assistantscreen"),
                "detail": "Breeno Feed отключён" if is_off("com.coloros.assistantscreen") else "Breeno Feed активен",
            },
            "side_swipe_google_discover_root": {
                "applied": discover_active,
                "detail": "REGION_NAME=IN активен" if discover_active else "Не активно",
            },
            "fix_gms_and_aa": {
                "applied": kv.get("GMS") == "1" and "com.google.android.gms" in doze_wl,
                "detail": f"GMS={kv.get('GMS','?')}, Doze={'OK' if 'com.google.android.gms' in doze_wl else 'нет'}",
            },
            "fix_link_to_windows": {
                "applied": is_off("com.oplus.heysynergy"),
                "detail": "HeySynergy отключён" if is_off("com.oplus.heysynergy") else "HeySynergy активен",
            },
            "fix_nfc_mirpay": {
                "applied": kv.get("NFC") == "1" and is_off("com.finshell.wallet"),
                "detail": f"nfc_fg={kv.get('NFC','?')}, FinShell={'выкл' if is_off('com.finshell.wallet') else 'вкл'}",
            },
            "disable_cn_telemetry_ads": {
                "applied": kv.get("AD1") == "0" and is_off("com.oplus.statistics.rom"),
                "detail": f"ad_switch={kv.get('AD1','?')}, telemetry={'выкл' if is_off('com.oplus.statistics.rom') else 'вкл'}",
            },
            "fix_contacts_google_role": {
                "applied": ("com.google.android.dialer" in kv.get("DIALER", "")) or ("com.google.android.apps.messaging" in kv.get("SMS", "")),
                "detail": f"DIALER={kv.get('DIALER','') or '-'}, SMS={kv.get('SMS','') or '-'}",
            },
            "fix_global_wearos_watch": {
                "applied": is_off("com.heytap.health") and "com.google.android.gms" in doze_wl,
                "detail": f"HeyTapHealthCN={'выкл' if is_off('com.heytap.health') else 'вкл'}, cn_feat={kv.get('FEAT_CN') or 'нет'}",
            },
            "fix_bt_a2dp_wearcheck": {
                "applied": kv.get("P_WEAR") != "false",
                "detail": f"wearcheck_support={kv.get('P_WEAR') or 'true (default)'}",
            },
            "fix_external_desktop_safe": {
                "applied": kv.get("EXT_DESK") == "1" and kv.get("MIRROR") == "0" and kv.get("DEV_DESK") != "1",
                "detail": f"ext={kv.get('EXT_DESK','?')}, mirror={kv.get('MIRROR','?')}, internal_override={kv.get('DEV_DESK','0')}",
            },
        }

        gms_xml_clean = bool(gms_xml.strip()) and ("services_updater" not in gms_xml) and ("cn.google.services" not in gms_xml)
        wearos_clean = gms_xml_clean or not kv.get("FEAT_CN", "").strip()
        root_patch_status = {
            "module_installed": mod_patch,
            "overlay_installed": mod_overlay,
            "gms": kv.get("P_GMS") == "0" or "oplus_google_cn_gms_features.xml" in mounts_txt,
            "wearos": wearos_clean,
            "wearos_reboot_needed": wearos_clean and bool(kv.get("FEAT_CN", "").strip()),
            "discover": discover_active,
            "global_doze": "sys_deviceidle_whitelist.xml" in mounts_txt,
            "global_features": "enable_non_primary_sa_switch" in reg_xml,
            "desktop": kv.get("P_DESK") == "true",
            "carrier": kv.get("P_VOLTE") == "1",
        }

        bundled_status: dict[str, bool] = {}
        for fname, (kind, ident) in self.BUNDLED_TARGETS.items():
            bundled_status[fname] = (ident in active_mods) if kind == "zip" else (ident in enabled)

        unlock_status = {
            pkg: ("enabled" if pkg in enabled else ("disabled" if pkg in disabled else "missing"))
            for pkg, _ in catalog.UNLOCK_ACCOUNT_SERVICES
        }

        return {
            "tweaks": tweaks_status,
            "root_patch": root_patch_status,
            "bundled_status": bundled_status,
            "active_modules": sorted(active_mods),
            "installed_pkgs": sorted(enabled),
            "disabled_pkgs": sorted(disabled),
            "mounted_text": mounts_txt,
            "unlock_status": unlock_status,
        }
