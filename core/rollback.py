"""Система снимков состояния (Snapshots) и полного отката (Rollback) для ColorOS Globalizer."""
from __future__ import annotations
import datetime
import json
from pathlib import Path

BASE_DIR = Path(__file__).resolve().parent.parent
SNAP_DIR = BASE_DIR / "snapshots"


def ensure_dir() -> Path:
    SNAP_DIR.mkdir(parents=True, exist_ok=True)
    return SNAP_DIR


def create_snapshot(serial: str, model: str, build_id: str) -> dict:
    ensure_dir()
    ts = datetime.datetime.now().strftime("%Y%m%d_%H%M%S")
    snap_id = f"{model}_{ts}"
    return {
        "id": snap_id,
        "created_at": datetime.datetime.now().isoformat(timespec="seconds"),
        "serial": serial,
        "model": model,
        "build_id": build_id,
        "actions": [],  # список обратимых операций в порядке выполнения
    }


def record_action(snapshot: dict, kind: str, target: str, before: dict, after: dict, note: str = "") -> None:
    snapshot["actions"].append({
        "time": datetime.datetime.now().isoformat(timespec="seconds"),
        "kind": kind,       # pkg_disable, pkg_remove, pkg_install, setting, role, root_mount
        "target": target,
        "before": before,
        "after": after,
        "note": note,
    })
    save_snapshot(snapshot)


def save_snapshot(snapshot: dict) -> Path:
    ensure_dir()
    path = SNAP_DIR / f"{snapshot['id']}.json"
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(snapshot, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(path)
    return path


def list_snapshots() -> list[dict]:
    ensure_dir()
    out = []
    for p in sorted(SNAP_DIR.glob("*.json"), reverse=True):
        try:
            data = json.loads(p.read_text(encoding="utf-8"))
            out.append({
                "id": data.get("id", p.stem),
                "created_at": data.get("created_at", ""),
                "model": data.get("model", ""),
                "serial": data.get("serial", ""),
                "build_id": data.get("build_id", ""),
                "count": len(data.get("actions", [])),
            })
        except Exception:
            continue
    return out


def load_snapshot(snap_id: str) -> dict:
    path = SNAP_DIR / f"{snap_id}.json"
    if not path.exists():
        raise FileNotFoundError(f"Снимок {snap_id} не найден")
    return json.loads(path.read_text(encoding="utf-8"))
