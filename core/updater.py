"""Проверка обновлений ColorOS Globalizer, RootPatch и встроенных патчей/APK по манифесту updates.json."""
from __future__ import annotations

import json
import re
import tempfile
import time
import urllib.request
from pathlib import Path
from typing import Any

from . import adb

APP_VERSION_NAME = "1.1.0"
APP_VERSION_CODE = 110

BASE_DIR = Path(__file__).resolve().parent.parent
LOCAL_MANIFEST = BASE_DIR / "docs" / "updates.json"

MANIFEST_URLS = [
    "https://tsifrokayf.github.io/ColorOS-Globalizer/updates.json",
    "https://raw.githubusercontent.com/Tsifrokayf/ColorOS-Globalizer/main/docs/updates.json",
]


def _fetch_manifest() -> tuple[dict[str, Any], str]:
    bust = int(time.time() // 60)
    last_err = ""
    for base in MANIFEST_URLS:
        try:
            req = urllib.request.Request(
                f"{base}?t={bust}",
                headers={"User-Agent": f"ColorOS-Globalizer/{APP_VERSION_NAME}", "Cache-Control": "no-cache"},
            )
            with urllib.request.urlopen(req, timeout=10) as resp:
                if 200 <= resp.status < 300:
                    return json.loads(resp.read().decode("utf-8")), base
        except Exception as exc:
            last_err = str(exc)
    if LOCAL_MANIFEST.is_file():
        return json.loads(LOCAL_MANIFEST.read_text(encoding="utf-8")), "local-fallback"
    raise RuntimeError(f"Не удалось загрузить updates.json ({last_err})")


def _is_newer(inst_code: int, inst_ver: str, rem_code: int, rem_ver: str) -> bool:
    if rem_code > 0 and inst_code > 0:
        return rem_code > inst_code
    if rem_code > 0 and inst_code <= 0:
        return True
    iv = (inst_ver or "").strip().lstrip("vV")
    rv = (rem_ver or "").strip().lstrip("vV")
    return bool(iv and rv and iv != rv)


def _read_phone_versions(client: adb.AdbClient | None) -> tuple[dict[str, tuple[str, int]], dict[str, tuple[str, int]]]:
    """Возвращает (apk_versions, module_versions) с подключённого устройства."""
    apk_vers: dict[str, tuple[str, int]] = {}
    mod_vers: dict[str, tuple[str, int]] = {}
    if not client or not client.serial:
        return apk_vers, mod_vers

    pkgs = sorted({
        ident for kind, ident in adb.AdbClient.BUNDLED_TARGETS.values() if kind == "apk"
    } | {"com.kostubet.globalizer"})
    pkg_script = "; ".join(
        f'OUT=$(dumpsys package "{p}" 2>/dev/null | grep -m2 -E "versionCode=|versionName=" | tr "\\n" " "); '
        f'[ -n "$OUT" ] && echo "APK|{p}|$OUT"'
        for p in pkgs
    )
    raw = client.shell(pkg_script, timeout=20)
    for line in raw.splitlines():
        if not line.startswith("APK|"):
            continue
        parts = line.split("|", 2)
        if len(parts) < 3:
            continue
        pkg, blob = parts[1].strip(), parts[2]
        mc = re.search(r"versionCode=(\d+)", blob)
        mv = re.search(r"versionName=([^\s]+)", blob)
        vc = int(mc.group(1)) if mc else 0
        vn = mv.group(1).strip() if mv else ""
        if vc > 0 or vn:
            apk_vers[pkg] = (vn, vc)

    if client.has_root():
        _, m_out = client.su_shell(
            'for d in /data/adb/modules/* /data/adb/modules_update/*; do '
            '  [ -d "$d" ] || continue; [ -f "$d/remove" ] && continue; [ -f "$d/disable" ] && continue; '
            '  [ -f "$d/module.prop" ] || continue; '
            '  ID=$(basename "$d"); '
            '  VER=$(grep "^version=" "$d/module.prop" 2>/dev/null | head -n1 | cut -d= -f2-); '
            '  VC=$(grep "^versionCode=" "$d/module.prop" 2>/dev/null | head -n1 | cut -d= -f2-); '
            '  echo "MOD|$ID|$VER|$VC"; '
            'done 2>/dev/null || true',
            timeout=12,
        )
        for line in m_out.splitlines():
            if not line.startswith("MOD|"):
                continue
            parts = line.split("|")
            if len(parts) < 4:
                continue
            mid, ver = parts[1].strip(), parts[2].strip()
            try:
                vc = int(parts[3].strip())
            except ValueError:
                vc = 0
            prev = mod_vers.get(mid)
            if prev is None or vc >= prev[1]:
                mod_vers[mid] = (ver, vc)

    return apk_vers, mod_vers


def check_for_updates(client: adb.AdbClient | None) -> dict[str, Any]:
    try:
        manifest, source = _fetch_manifest()
    except Exception as exc:
        return {"ok": False, "error": str(exc)}

    apk_vers, mod_vers = _read_phone_versions(client)
    app_m = manifest.get("app") or {}
    rem_app_code = int(app_m.get("versionCode") or 0)
    rem_app_ver = str(app_m.get("versionName") or "")

    phone_app = apk_vers.get("com.kostubet.globalizer")
    pc_has_update = _is_newer(APP_VERSION_CODE, APP_VERSION_NAME, rem_app_code, rem_app_ver)
    phone_app_has_update = bool(phone_app and _is_newer(phone_app[1], phone_app[0], rem_app_code, rem_app_ver))

    app_info = {
        "pc_version": APP_VERSION_NAME,
        "pc_code": APP_VERSION_CODE,
        "pc_has_update": pc_has_update,
        "phone_installed": phone_app is not None,
        "phone_version": phone_app[0] if phone_app else "",
        "phone_code": phone_app[1] if phone_app else 0,
        "phone_has_update": phone_app_has_update,
        "has_update": pc_has_update or phone_app_has_update,
        "remote_version": rem_app_ver,
        "remote_code": rem_app_code,
        "apk_name": app_m.get("apk_name") or f"ColorOS-Globalizer-{rem_app_ver}.apk",
        "apk_url": app_m.get("apk_url") or "",
        "release_url": app_m.get("release_url") or "",
        "changelog": app_m.get("changelog") or [],
    }

    rp_m = manifest.get("root_patch") or {}
    rp_id = rp_m.get("id") or "coloros_globalizer_patch"
    rp_inst = mod_vers.get(rp_id)
    rp_rem_code = int(rp_m.get("versionCode") or 0)
    rp_rem_ver = str(rp_m.get("version") or "")
    root_patch_info = {
        "title": rp_m.get("name") or "ColorOS Globalizer Root Patch",
        "file": rp_m.get("zip_name") or "ColorOS-Globalizer-RootPatch.zip",
        "kind": "zip",
        "target": rp_id,
        "installed": rp_inst is not None,
        "installed_version": rp_inst[0] if rp_inst else "",
        "installed_code": rp_inst[1] if rp_inst else 0,
        "remote_version": rp_rem_ver,
        "remote_code": rp_rem_code,
        "has_update": bool(rp_inst and _is_newer(rp_inst[1], rp_inst[0], rp_rem_code, rp_rem_ver)),
        "url": rp_m.get("zip_url") or "",
        "changelog": rp_m.get("changelog") or "",
    }

    patch_updates: list[dict[str, Any]] = []
    all_patches: list[dict[str, Any]] = []
    for p in manifest.get("patches") or []:
        kind = p.get("kind") or "apk"
        target = p.get("target") or ""
        rem_ver = str(p.get("version") or "")
        rem_code = int(p.get("versionCode") or 0)
        inst = mod_vers.get(target) if kind == "zip" else apk_vers.get(target)
        has_upd = bool(inst and _is_newer(inst[1], inst[0], rem_code, rem_ver))
        entry = {
            "title": p.get("title") or p.get("file") or target,
            "file": p.get("file") or "",
            "kind": kind,
            "target": target,
            "installed": inst is not None,
            "installed_version": inst[0] if inst else "",
            "installed_code": inst[1] if inst else 0,
            "remote_version": rem_ver,
            "remote_code": rem_code,
            "has_update": has_upd,
            "url": p.get("url") or "",
            "changelog": p.get("changelog") or "",
        }
        all_patches.append(entry)
        if has_upd:
            patch_updates.append(entry)

    total = (1 if app_info["has_update"] else 0) + (1 if root_patch_info["has_update"] else 0) + len(patch_updates)
    return {
        "ok": True,
        "source": source,
        "updated_at": manifest.get("updated_at") or "",
        "total_updates": total,
        "app": app_info,
        "root_patch": root_patch_info,
        "patch_updates": patch_updates,
        "all_patches": all_patches,
    }


def install_remote_update(client: adb.AdbClient, url: str, filename: str, kind: str, target: str = "") -> dict[str, Any]:
    if not url or not url.startswith("https://"):
        return {"ok": False, "logs": ["Некорректный URL обновления"]}
    safe = Path(filename or ("update.zip" if kind == "zip" else "update.apk")).name
    suffix = ".zip" if kind == "zip" else ".apk"
    logs: list[str] = [f"Скачиваю {safe} с {url}..."]
    tmp_path = Path(tempfile.mkstemp(prefix="cg_upd_", suffix=suffix)[1])
    try:
        req = urllib.request.Request(url, headers={"User-Agent": f"ColorOS-Globalizer/{APP_VERSION_NAME}"})
        with urllib.request.urlopen(req, timeout=120) as resp:
            if not (200 <= resp.status < 300):
                return {"ok": False, "logs": logs + [f"Ошибка скачивания: HTTP {resp.status}"]}
            tmp_path.write_bytes(resp.read())
        dest_dir = BASE_DIR / "bundled_apks"
        dest_dir.mkdir(parents=True, exist_ok=True)
        cached = dest_dir / safe
        if not safe.startswith("ColorOS-Globalizer-"):
            cached.write_bytes(tmp_path.read_bytes())
        if kind == "zip":
            res = client.install_root_module(tmp_path)
            res["logs"] = logs + res.get("logs", [])
            return res
        res = client.replace_china_apk(tmp_path, cn_pkg="", disable_cn=False, snap=None)
        if res.get("ok") and (target == "dev.dunno.emula" or res.get("package") == "dev.dunno.emula"):
            grant_cmd = (
                "pm grant --user 0 dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || "
                "pm grant dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; "
                "pm grant --user 0 dev.dunno.emula android.permission.POST_NOTIFICATIONS 2>/dev/null || true; "
                "pm grant --user 0 dev.dunno.emula android.permission.BLUETOOTH_CONNECT 2>/dev/null || true; "
                "dumpsys deviceidle whitelist +dev.dunno.emula 2>/dev/null || true"
            )
            if client.has_root():
                client.su_shell(grant_cmd, timeout=15)
            else:
                client.shell_rc(grant_cmd, timeout=15)
            res.setdefault("logs", []).append("✓ Emula настроена: WRITE_SECURE_SETTINGS, уведомления и Doze whitelist.")
        res["logs"] = logs + res.get("logs", [])
        return res
    except Exception as exc:
        return {"ok": False, "logs": logs + [f"Ошибка обновления: {exc}"]}
    finally:
        tmp_path.unlink(missing_ok=True)
