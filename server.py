#!/usr/bin/env python3
"""ColorOS Globalizer — локальный веб-интерфейс для максимальной глобализации китайской ColorOS (OnePlus / OPPO / Realme)."""
from __future__ import annotations

import json
import os
import re
import socket
import sys
import threading
import urllib.parse
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(BASE_DIR))

from core import adb, catalog, efs_unlock, rollback, root_module, sync as sync_mod, updater  # noqa: E402

WEB_DIR = BASE_DIR / "web"
APK_CACHE = BASE_DIR / "apk_cache"
BUNDLED_DIR = BASE_DIR / "bundled_apks"
APK_CACHE.mkdir(parents=True, exist_ok=True)
BUNDLED_DIR.mkdir(parents=True, exist_ok=True)

STATE = {
    "serial": None,
}


def get_client() -> adb.AdbClient:
    client = adb.AdbClient(serial=STATE["serial"])
    if not STATE["serial"]:
        try:
            devs = [d for d in client.list_devices() if d["state"] == "device"]
            if devs:
                STATE["serial"] = devs[0]["serial"]
                client.serial = STATE["serial"]
        except Exception:
            pass
    return client


def make_snapshot(client: adb.AdbClient) -> dict:
    info = client.get_device_info()
    return rollback.create_snapshot(
        serial=info.get("serial") or "unknown",
        model=re.sub(r"[^A-Za-z0-9_-]+", "_", info.get("model") or "ColorOS"),
        build_id=info.get("build_id") or "",
    )


class GlobalizerHandler(BaseHTTPRequestHandler):
    def log_message(self, fmt: str, *args) -> None:
        pass

    def _send_cors(self) -> None:
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, X-Filename")
        self.send_header("Access-Control-Allow-Private-Network", "true")

    def do_OPTIONS(self) -> None:
        self.send_response(204)
        self._send_cors()
        self.end_headers()

    def _send_json(self, data: dict | list, status: int = 200) -> None:
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self._send_cors()
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self) -> dict:
        length = int(self.headers.get("Content-Length", "0") or "0")
        if length <= 0:
            return {}
        raw = self.rfile.read(length)
        return json.loads(raw.decode("utf-8"))

    def do_GET(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path

        if path.startswith("/assets/"):
            fname = Path(path.split("/assets/", 1)[1]).name
            asset = WEB_DIR / "assets" / fname
            if asset.is_file():
                ctype = "image/jpeg" if fname.lower().endswith((".jpg", ".jpeg")) else ("image/png" if fname.lower().endswith(".png") else "application/octet-stream")
                data = asset.read_bytes()
                self.send_response(200)
                self._send_cors()
                self.send_header("Content-Type", ctype)
                self.send_header("Content-Length", str(len(data)))
                self.send_header("Cache-Control", "public, max-age=86400")
                self.end_headers()
                self.wfile.write(data)
                return

        if path == "/" or path == "/index.html":
            html = (WEB_DIR / "index.html").read_bytes()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(html)))
            self.end_headers()
            self.wfile.write(html)
            return

        if path == "/api/status":
            try:
                client = get_client()
                devices = client.list_devices()
                active = [d for d in devices if d["state"] == "device"]
                if STATE["serial"] and not any(d["serial"] == STATE["serial"] for d in active):
                    STATE["serial"] = active[0]["serial"] if active else None
                    client.serial = STATE["serial"]
                info = client.get_device_info() if STATE["serial"] else None
                self._send_json({
                    "ok": True,
                    "adb_bin": client.adb_bin,
                    "devices": devices,
                    "selected_serial": STATE["serial"],
                    "device_info": info,
                    "tweaks": catalog.GLOBAL_TWEAKS,
                    "pairs": catalog.CHINA_TO_GLOBAL_PAIRS,
                    "snapshots": (sync_mod.sync_with_phone(client) if client.serial else None) and rollback.list_snapshots() or rollback.list_snapshots(),
                    "cached_apks": sorted(p.name for p in APK_CACHE.glob("*.apk")),
                    "bundled_files": [
                        {
                            "name": name,
                            "size_mb": round((BUNDLED_DIR / name).stat().st_size / (1024 * 1024), 2) if (BUNDLED_DIR / name).is_file() else 0,
                            "kind": Path(name).suffix.lower().lstrip("."),
                            "cloud": not (BUNDLED_DIR / name).is_file(),
                        }
                        for name in sorted(
                            {p.name for p in BUNDLED_DIR.iterdir() if p.is_file() and p.suffix.lower() in (".apk", ".zip")}
                            | {k for k in adb.AdbClient.BUNDLED_TARGETS if not k.startswith("ColorOS-Globalizer-")}
                        )
                    ],
                    "efs_status": efs_unlock.get_efs_status(),
                    "unlock_services": [{"pkg": pkg, "title": title} for pkg, title in catalog.UNLOCK_ACCOUNT_SERVICES],
                    "global_pack": root_module.list_global_pack(),
                    "sync_state": sync_mod.read_sync_state(),
                    "changed_params": sync_mod.collect_changed_parameters(),
                    "live_status": client.inspect_live_status() if client.serial else {},
                })
            except Exception as exc:
                self._send_json({
                    "ok": False,
                    "error": str(exc),
                    "devices": [],
                    "tweaks": catalog.GLOBAL_TWEAKS,
                    "pairs": catalog.CHINA_TO_GLOBAL_PAIRS,
                    "snapshots": rollback.list_snapshots(),
                }, status=200)
            return

        if path == "/api/packages":
            try:
                client = get_client()
                if not client.serial:
                    self._send_json({"ok": False, "error": "Нет подключённого устройства ADB"})
                    return
                data = client.list_packages_state()
                self._send_json({"ok": True, **data})
            except Exception as exc:
                self._send_json({"ok": False, "error": str(exc)})
            return

        if path == "/api/snapshots":
            self._send_json({"ok": True, "snapshots": rollback.list_snapshots()})
            return

        if path == "/api/check_updates":
            try:
                client = get_client()
                self._send_json(updater.check_for_updates(client))
            except Exception as exc:
                self._send_json({"ok": False, "error": str(exc)})
            return

        if path.startswith("/api/snapshot/"):
            snap_id = urllib.parse.unquote(path.split("/api/snapshot/", 1)[1])
            try:
                self._send_json({"ok": True, "snapshot": rollback.load_snapshot(snap_id)})
            except Exception as exc:
                self._send_json({"ok": False, "error": str(exc)}, status=404)
            return

        self.send_error(404)

    def do_POST(self) -> None:
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path

        if path == "/api/upload_apk":
            try:
                length = int(self.headers.get("Content-Length", "0") or "0")
                if length <= 0 or length > 500 * 1024 * 1024:
                    self._send_json({"ok": False, "error": "Неверный размер APK"}, status=400)
                    return
                raw_name = urllib.parse.unquote(self.headers.get("X-Filename", "upload.apk"))
                safe_name = re.sub(r"[^A-Za-z0-9._-]+", "_", Path(raw_name).name)
                if not safe_name.lower().endswith(".apk"):
                    safe_name += ".apk"
                dest = APK_CACHE / safe_name
                dest.write_bytes(self.rfile.read(length))
                info = get_client().inspect_apk(dest)
                self._send_json({"ok": True, "apk": info})
            except Exception as exc:
                self._send_json({"ok": False, "error": str(exc)})
            return

        try:
            body = self._read_json()
        except Exception as exc:
            self._send_json({"ok": False, "error": f"Ошибка JSON: {exc}"}, status=400)
            return

        if path == "/api/select_device":
            STATE["serial"] = body.get("serial") or None
            self._send_json({"ok": True, "selected_serial": STATE["serial"]})
            return

        client = get_client()
        if not client.serial:
            self._send_json({"ok": False, "error": "Подключите смартфон по USB и разрешите отладку по USB (ADB)."})
            return

        try:
            if path == "/api/debloat":
                pkgs = body.get("packages") or []
                mode = body.get("mode", "disable")
                snap = make_snapshot(client) if mode in ("disable", "remove") and pkgs else None
                logs = []
                ok_count = 0
                for pkg in pkgs:
                    if mode == "disable":
                        ok, msg = client.disable_package(pkg, snap)
                    elif mode == "remove":
                        ok, msg = client.remove_package(pkg, snap)
                    elif mode == "restore":
                        ok, msg = client.restore_package(pkg)
                    else:
                        ok, msg = False, f"Неизвестный режим: {mode}"
                    if ok:
                        ok_count += 1
                    logs.append(f"[{mode}] {pkg}: {msg}")
                self._send_json({
                    "ok": True,
                    "processed": len(pkgs),
                    "succeeded": ok_count,
                    "snapshot_id": snap["id"] if snap and snap["actions"] else None,
                    "logs": logs,
                })
                return

            if path == "/api/tweaks":
                tweak_ids = body.get("tweak_ids") or []
                snap = make_snapshot(client) if tweak_ids else None
                logs = []
                results = []
                for tid in tweak_ids:
                    res = client.apply_tweak(tid, snap)
                    results.append(res)
                    logs.extend(res.get("logs", []))
                self._send_json({
                    "ok": True,
                    "results": results,
                    "snapshot_id": snap["id"] if snap and snap["actions"] else None,
                    "logs": logs,
                })
                return

            if path == "/api/notify_battery":
                pkgs = body.get("packages") or []
                action = body.get("action", "both")
                snap = make_snapshot(client) if pkgs else None
                logs = []
                if action in ("notify_on", "both"):
                    res = client.enable_notifications_batch(pkgs, snap)
                    logs.append(f"Уведомления включены для {len(res)} приложений.")
                if action == "notify_off":
                    res = client.disable_notifications_batch(pkgs, snap)
                    logs.append(f"Уведомления отключены для {len(res)} приложений.")
                if action in ("battery_unrestrict", "both"):
                    res = client.unrestrict_battery_batch(pkgs, snap)
                    logs.append(f"Ограничения батареи сняты (Doze + автозапуск) для {len(res)} приложений.")
                self._send_json({
                    "ok": True,
                    "count": len(pkgs),
                    "snapshot_id": snap["id"] if snap and snap["actions"] else None,
                    "logs": logs,
                })
                return

            if path == "/api/replace_apk":
                apk_name = Path(body.get("apk_name", "")).name
                apk_path = APK_CACHE / apk_name
                if not apk_path.is_file():
                    self._send_json({"ok": False, "error": f"Файл {apk_name} не найден в кэше"})
                    return
                cn_pkg = (body.get("cn_pkg") or "").strip()
                disable_cn = bool(body.get("disable_cn", True))
                snap = make_snapshot(client)
                res = client.replace_china_apk(apk_path, cn_pkg, disable_cn, snap)
                res["snapshot_id"] = snap["id"] if snap["actions"] else None
                self._send_json(res)
                return

            if path == "/api/preset":
                preset = body.get("preset", "balanced")
                snap = make_snapshot(client)
                logs: list[str] = []
                pkg_state = client.list_packages_state()

                if preset in ("balanced", "max_noroot"):
                    # 1. Отключаем китайские предустановки
                    pre_pkgs = [p["pkg"] for p in pkg_state["preloads"] if p["status"] == "enabled"]
                    for p in pre_pkgs:
                        ok, msg = client.remove_package(p, snap) if preset == "max_noroot" else client.disable_package(p, snap)
                        logs.append(f"[Предустановка] {p}: {'OK' if ok else msg}")
                    # 2. Системный китайский мусор
                    bloat_pkgs = [
                        p["pkg"] for p in pkg_state["system_bloat"]
                        if p["status"] == "enabled" and (p["recommended"] or preset == "max_noroot")
                    ]
                    for p in bloat_pkgs:
                        ok, msg = client.disable_package(p, snap)
                        logs.append(f"[CN-сервис] {p}: {'OK' if ok else msg}")
                    # 3. Базовые твики глобализации
                    tweaks_to_run = [
                        "disable_apk_verifier",
                        "global_search_dots",
                        "disable_power_breeno",
                        "side_swipe_disable_cn_feed",
                        "fix_gms_and_aa",
                        "disable_cn_telemetry_ads",
                    ]
                    if preset == "max_noroot":
                        tweaks_to_run += ["fix_link_to_windows", "fix_nfc_mirpay", "fix_contacts_google_role"]
                    for tid in tweaks_to_run:
                        r = client.apply_tweak(tid, snap)
                        logs.extend(r.get("logs", []))

                if preset == "unlock_prep":
                    res_u = client.prepare_bootloader_unlock(snap)
                    logs.extend(res_u.get("logs", []))

                if preset == "global_apps_full":
                    # 1. Чистим битый com.xiaomi.calendar, если установлен
                    if "com.xiaomi.calendar" in client._parse_pkg_list(client.shell("pm", "list", "packages", "--user", "0")):
                        client.shell_rc("pm", "uninstall", "com.xiaomi.calendar")
                        logs.append("[Очистка] Удалён несовместимый com.xiaomi.calendar")
                    # 2. Берём рекомендованный безопасный набор Global ColorOS 17 APK
                    pack_items = root_module.list_global_pack()
                    rec_set = set(root_module.RECOMMENDED_GLOBAL_PACK_PKGS)
                    chosen = [it for it in pack_items if it.get("package") in rec_set]
                    need_overlay: list[str] = []
                    for it in chosen:
                        fname = it["file"]
                        p = root_module.GLOBAL_APKS_DIR / Path(fname).name
                        if not p.is_file() and not it.get("device_path"):
                            logs.append(f"[GitHub] Скачиваю {fname} с GitHub Releases...")
                            dl = root_module.ensure_global_apk(fname)
                            if dl:
                                p = dl
                        if p.is_file():
                            r = client.replace_china_apk(p, cn_pkg=it.get("cn_pkg", ""), disable_cn=True, snap=snap)
                        elif it.get("device_path"):
                            r = client.replace_china_apk_from_device(
                                it["device_path"],
                                global_pkg=it.get("package", ""),
                                cn_pkg=it.get("cn_pkg", ""),
                                disable_cn=True,
                                snap=snap,
                            )
                        else:
                            logs.append(f"[Пропуск] {fname} не найден локально и на GitHub Releases")
                            continue
                        logs.extend(r.get("logs", []))
                        if not r.get("ok"):
                            need_overlay.append(fname)
                    if need_overlay:
                        if client.has_root():
                            logs.append(f"[Root Overlay] Для {len(need_overlay)} системных APK с конфликтом подписи собираю KernelSU/Magisk Overlay ZIP...")
                            out_zip = root_module.build_global_apps_overlay_module(need_overlay)
                            res_m = client.install_root_module(out_zip)
                            logs.extend(res_m.get("logs", []))
                            logs.append("Перезагрузите смартфон, чтобы системная замена через Overlay ZIP вступила в силу.")
                        else:
                            logs.append(f"Без Root не удалось заменить {len(need_overlay)} системных APK с другой подписью: {', '.join(need_overlay)}")

                if preset in ("balanced", "max_noroot", "notify_all"):
                    target_apps = [
                        a["pkg"] for a in pkg_state["user_apps"]
                        if not a["disabled"] and (preset != "balanced" or a["important"])
                    ]
                    if target_apps:
                        client.enable_notifications_batch(target_apps, snap)
                        client.unrestrict_battery_batch(target_apps, snap)
                        logs.append(f"[Массово] Уведомления + батарея без ограничений применены к {len(target_apps)} приложениям.")

                self._send_json({
                    "ok": True,
                    "preset": preset,
                    "snapshot_id": snap["id"] if snap["actions"] else None,
                    "logs": logs,
                })
                return

            if path == "/api/scan_global_folder":
                folder = (body.get("path") or "").strip()
                found = root_module.scan_global_apk_folder(folder)
                self._send_json({"ok": True, "found": found, "logs": [f"Найдено Global APK: {len(found)} (добавлены в кэш)"]})
                return

            if path == "/api/sync":
                res = sync_mod.sync_with_phone(client)
                self._send_json(res)
                return

            if path == "/api/pull_global_apks":
                res = client.pull_global_apks_from_device()
                self._send_json(res)
                return

            if path == "/api/root_patch_build":
                out_zip = root_module.build_global_root_module(
                    include_gms=bool(body.get("include_gms", True)),
                    include_discover=bool(body.get("include_discover", True)),
                    include_desktop=bool(body.get("include_desktop", True)),
                    include_carrier=bool(body.get("include_carrier", False)),
                    include_global_doze=bool(body.get("include_global_doze", True)),
                    include_global_features=bool(body.get("include_global_features", True)),
                    include_wearos=bool(body.get("include_wearos", True)),
                )
                logs = [f"Собран Magisk/KSU ZIP-модуль: {out_zip}"]
                if body.get("install_now", True):
                    res = client.install_root_module(out_zip)
                    logs.extend(res.get("logs", []))
                    self._send_json({"ok": res.get("ok", True), "zip_path": str(out_zip), "logs": logs})
                else:
                    self._send_json({"ok": True, "zip_path": str(out_zip), "logs": logs})
                return

            if path == "/api/install_global_pack":
                files = body.get("files") or []
                mode = body.get("mode", "adb")  # adb | root_overlay
                if not files:
                    self._send_json({"ok": False, "error": "Выберите хотя бы один Global APK"})
                    return
                if mode == "root_overlay":
                    out_zip = root_module.build_global_apps_overlay_module(files)
                    res = client.install_root_module(out_zip)
                    res["zip_path"] = str(out_zip)
                    self._send_json(res)
                    return
                snap = make_snapshot(client)
                logs = []
                ok_cnt = 0
                pack_map = {item["file"]: item for item in root_module.list_global_pack()}
                for fname in files:
                    meta = pack_map.get(fname, {})
                    p = root_module.GLOBAL_APKS_DIR / Path(fname).name
                    if not p.is_file() and not meta.get("device_path"):
                        logs.append(f"[GitHub] Скачиваю {fname} с GitHub Releases...")
                        dl = root_module.ensure_global_apk(fname)
                        if dl:
                            p = dl
                    if p.is_file():
                        r = client.replace_china_apk(p, cn_pkg=meta.get("cn_pkg", ""), disable_cn=bool(body.get("disable_cn", False)), snap=snap)
                    elif meta.get("device_path"):
                        r = client.replace_china_apk_from_device(
                            meta["device_path"],
                            global_pkg=meta.get("package", ""),
                            cn_pkg=meta.get("cn_pkg", ""),
                            disable_cn=bool(body.get("disable_cn", False)),
                            snap=snap,
                        )
                    else:
                        logs.append(f"Не найден файл {fname} (ни локально, ни на GitHub Releases)")
                        continue
                    if r.get("ok"):
                        ok_cnt += 1
                    logs.extend(r.get("logs", []))
                self._send_json({
                    "ok": True,
                    "succeeded": ok_cnt,
                    "total": len(files),
                    "snapshot_id": snap["id"] if snap["actions"] else None,
                    "logs": logs,
                })
                return

            if path == "/api/install_bundled":
                filename = body.get("filename", "")
                snap = make_snapshot(client)
                res = client.install_bundled_file(filename, snap)
                res["snapshot_id"] = snap["id"] if snap["actions"] else None
                self._send_json(res)
                return

            if path == "/api/install_remote_update":
                res = updater.install_remote_update(
                    client,
                    url=body.get("url", ""),
                    filename=body.get("file", ""),
                    kind=body.get("kind", "apk"),
                    target=body.get("target", ""),
                )
                self._send_json(res)
                return

            if path == "/api/uninstall_bundled":
                filename = body.get("filename", "")
                res = client.uninstall_bundled_file(filename)
                self._send_json(res)
                return

            if path == "/api/reboot":
                mode = body.get("mode", "soft")
                res = client.reboot_device(mode)
                self._send_json(res)
                return

            if path == "/api/uninstall_root_module":
                module_id = body.get("module_id", "coloros_globalizer_patch")
                res = client.uninstall_root_module(module_id)
                self._send_json(res)
                return

            if path == "/api/efs/unlock_bands":
                res = efs_unlock.unlock_all_bands(client)
                self._send_json(res)
                return

            if path == "/api/efs/restore_bands":
                res = efs_unlock.restore_efs_bands(client)
                self._send_json(res)
                return

            if path == "/api/rollback":
                snap_id = body.get("snap_id", "")
                res = client.rollback_snapshot(snap_id)
                self._send_json(res)
                return

        except Exception as exc:
            self._send_json({"ok": False, "error": str(exc)})
            return

        self.send_error(404)


def pick_port(preferred: int = 8765) -> int:
    for port in range(preferred, preferred + 20):
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            try:
                s.bind(("127.0.0.1", port))
                return port
            except OSError:
                continue
    return 0


def main() -> None:
    port = pick_port(8765)
    server = ThreadingHTTPServer(("127.0.0.1", port), GlobalizerHandler)
    url = f"http://127.0.0.1:{port}"
    print(f"ColorOS Globalizer запущен: {url}")
    print("Для остановки нажмите Ctrl+C")
    if "--no-browser" not in sys.argv:
        threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nОстановлено.")


if __name__ == "__main__":
    main()
