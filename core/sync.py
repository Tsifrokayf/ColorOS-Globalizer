"""Двусторонняя синхронизация снимков (бэкапов) и журнала изменённых параметров между ПК и Android-приложением."""

from __future__ import annotations

import json
import time
from pathlib import Path
from typing import Any

LOCAL_SNAPS_DIR = Path(__file__).resolve().parent.parent / "snapshots"
PHONE_BASE_DIR = "/sdcard/ColorOS-Globalizer"
PHONE_SNAPS_DIR = f"{PHONE_BASE_DIR}/snapshots"
PHONE_SYNC_STATE = f"{PHONE_BASE_DIR}/sync_state.json"
LOCAL_SYNC_STATE = LOCAL_SNAPS_DIR / "sync_state.json"


def collect_changed_parameters() -> list[dict[str, Any]]:
    """Собирает актуальную сводку всех изменённых параметров и пакетов по всем сохранённым снимкам."""
    LOCAL_SNAPS_DIR.mkdir(parents=True, exist_ok=True)
    snaps = sorted(LOCAL_SNAPS_DIR.glob("snap_*.json"))
    latest_by_key: dict[tuple[str, str], dict[str, Any]] = {}

    for p in snaps:
        try:
            d = json.loads(p.read_text(encoding="utf-8"))
        except Exception:
            continue
        snap_id = d.get("id", p.stem)
        created = d.get("created_at", "")
        source = d.get("source", "pc")
        for act in d.get("actions", []):
            kind = act.get("kind", "other")
            target = act.get("target", "")
            if not target:
                continue
            latest_by_key[(kind, target)] = {
                "kind": kind,
                "target": target,
                "before": act.get("before", {}),
                "after": act.get("after", {}),
                "note": act.get("note", ""),
                "snapshot_id": snap_id,
                "created_at": created,
                "source": source,
            }

    items = list(latest_by_key.values())
    items.sort(key=lambda x: (x.get("created_at", ""), x.get("kind", ""), x.get("target", "")), reverse=True)
    return items


def read_sync_state() -> dict[str, Any]:
    if LOCAL_SYNC_STATE.is_file():
        try:
            return json.loads(LOCAL_SYNC_STATE.read_text(encoding="utf-8"))
        except Exception:
            pass
    return {
        "last_sync": None,
        "pushed": 0,
        "pulled": 0,
        "total_snapshots": len(list(LOCAL_SNAPS_DIR.glob("snap_*.json"))) if LOCAL_SNAPS_DIR.is_dir() else 0,
    }


def sync_with_phone(client: Any) -> dict[str, Any]:
    """Двусторонне синхронизирует snapshots/*.json и sync_state.json между ПК и /sdcard/ColorOS-Globalizer/."""
    LOCAL_SNAPS_DIR.mkdir(parents=True, exist_ok=True)
    client.shell_rc(f'mkdir -p "{PHONE_SNAPS_DIR}"')

    local_files = {p.name: p for p in LOCAL_SNAPS_DIR.glob("snap_*.json")}
    rc, out = client.shell_rc(f'ls -1 "{PHONE_SNAPS_DIR}" 2>/dev/null || true')
    phone_names = {line.strip() for line in (out or "").splitlines() if line.strip().startswith("snap_") and line.strip().endswith(".json")}

    pushed = 0
    pulled = 0
    logs: list[str] = []

    # 1. Тянем новые снимки, созданные в Android-версии на телефоне
    for name in sorted(phone_names - set(local_files.keys())):
        dst = LOCAL_SNAPS_DIR / name
        cp = client._cmd("pull", f"{PHONE_SNAPS_DIR}/{name}", str(dst), timeout=30)
        if cp.returncode == 0 and dst.is_file():
            pulled += 1
            logs.append(f"[Телефон → ПК] Загружен снимок {name}")

    # 2. Отправляем на телефон снимки, созданные на ПК
    for name in sorted(set(local_files.keys()) - phone_names):
        src = local_files[name]
        cp = client._cmd("push", str(src), f"{PHONE_SNAPS_DIR}/{name}", timeout=30)
        if cp.returncode == 0:
            pushed += 1
            logs.append(f"[ПК → Телефон] Отправлен снимок {name}")

    changed_params = collect_changed_parameters()
    total_snaps = len(list(LOCAL_SNAPS_DIR.glob("snap_*.json")))
    now_str = time.strftime("%Y-%m-%d %H:%M:%S")
    state = {
        "last_sync": now_str,
        "pushed": pushed,
        "pulled": pulled,
        "total_snapshots": total_snaps,
        "changed_count": len(changed_params),
        "changed_params": changed_params[:200],
    }
    LOCAL_SYNC_STATE.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    client._cmd("push", str(LOCAL_SYNC_STATE), PHONE_SYNC_STATE, timeout=20)

    if not logs:
        logs.append(f"Синхронизация завершена: все {total_snaps} снимков и {len(changed_params)} изменённых параметров актуальны.")
    else:
        logs.append(f"Итого: отправлено на телефон {pushed}, загружено с телефона {pulled}, всего снимков: {total_snaps}.")

    return {
        "ok": True,
        "pushed": pushed,
        "pulled": pulled,
        "total_snapshots": total_snaps,
        "changed_count": len(changed_params),
        "last_sync": now_str,
        "changed_params": changed_params,
        "logs": logs,
    }
