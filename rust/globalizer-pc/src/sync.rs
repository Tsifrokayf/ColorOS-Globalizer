use chrono::Local;
use globalizer_core::rollback::collect_changed_parameters;
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::Path;

use crate::adb::AdbClient;

const PHONE_BASE_DIR: &str = "/sdcard/ColorOS-Globalizer";
const PHONE_SNAPS_DIR: &str = "/sdcard/ColorOS-Globalizer/snapshots";
const PHONE_SYNC_STATE: &str = "/sdcard/ColorOS-Globalizer/sync_state.json";

pub fn read_sync_state(snap_dir: &Path) -> Value {
    let p = snap_dir.join("sync_state.json");
    if let Ok(txt) = fs::read_to_string(&p) {
        if let Ok(v) = serde_json::from_str::<Value>(&txt) {
            return v;
        }
    }
    let cnt = fs::read_dir(snap_dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter(|e| {
            let n = e.file_name().to_string_lossy().into_owned();
            n.starts_with("snap_") && n.ends_with(".json")
        })
        .count();
    json!({"last_sync": null, "pushed": 0, "pulled": 0, "total_snapshots": cnt})
}

pub fn sync_with_phone(client: &AdbClient) -> Value {
    let snap_dir = client.snap_dir();
    let _ = fs::create_dir_all(&snap_dir);
    let _ = client.shell_rc(&[&format!("mkdir -p \"{PHONE_SNAPS_DIR}\"")]);

    let mut local_files = BTreeMap::new();
    for e in fs::read_dir(&snap_dir).into_iter().flatten().flatten() {
        let n = e.file_name().to_string_lossy().into_owned();
        if n.starts_with("snap_") && n.ends_with(".json") {
            local_files.insert(n, e.path());
        }
    }
    let (_, out) = client.shell_rc(&[&format!("ls -1 \"{PHONE_SNAPS_DIR}\" 2>/dev/null || true")]);
    let phone_names: BTreeSet<String> = out
        .lines()
        .map(|l| l.trim().to_string())
        .filter(|n| n.starts_with("snap_") && n.ends_with(".json"))
        .collect();

    let mut pushed = 0usize;
    let mut pulled = 0usize;
    let mut logs = Vec::new();

    for name in &phone_names {
        if !local_files.contains_key(name) {
            let dst = snap_dir.join(name);
            let src = format!("{PHONE_SNAPS_DIR}/{name}");
            let dst_s = dst.to_string_lossy().into_owned();
            if let Ok((0, _, _)) = client.cmd(&["pull", &src, &dst_s]) {
                pulled += 1;
                logs.push(format!("[Телефон → ПК] Загружен снимок {name}"));
            }
        }
    }
    for (name, path) in &local_files {
        if !phone_names.contains(name) {
            let src_s = path.to_string_lossy().into_owned();
            let dst = format!("{PHONE_SNAPS_DIR}/{name}");
            if let Ok((0, _, _)) = client.cmd(&["push", &src_s, &dst]) {
                pushed += 1;
                logs.push(format!("[ПК → Телефон] Отправлен снимок {name}"));
            }
        }
    }

    let changed = collect_changed_parameters(&snap_dir);
    let total_snaps = fs::read_dir(&snap_dir)
        .into_iter()
        .flatten()
        .flatten()
        .filter(|e| {
            let n = e.file_name().to_string_lossy().into_owned();
            n.starts_with("snap_") && n.ends_with(".json")
        })
        .count();
    let now_str = Local::now().format("%Y-%m-%d %H:%M:%S").to_string();
    let state = json!({
        "last_sync": now_str,
        "pushed": pushed,
        "pulled": pulled,
        "total_snapshots": total_snaps,
        "changed_count": changed.len(),
        "changed_params": changed.iter().take(200).collect::<Vec<_>>(),
    });
    let local_sync = snap_dir.join("sync_state.json");
    if let Ok(txt) = serde_json::to_string_pretty(&state) {
        let _ = fs::write(&local_sync, txt);
        let ls = local_sync.to_string_lossy().into_owned();
        let _ = client.shell_rc(&[&format!("mkdir -p \"{PHONE_BASE_DIR}\"")]);
        let _ = client.cmd(&["push", &ls, PHONE_SYNC_STATE]);
    }
    if logs.is_empty() {
        logs.push(format!("Синхронизация завершена: все {total_snaps} снимков и {} изменённых параметров актуальны.", changed.len()));
    } else {
        logs.push(format!("Итого: отправлено {pushed}, загружено {pulled}, всего снимков: {total_snaps}."));
    }
    json!({
        "ok": true,
        "pushed": pushed,
        "pulled": pulled,
        "total_snapshots": total_snaps,
        "changed_count": changed.len(),
        "last_sync": now_str,
        "changed_params": changed,
        "logs": logs,
    })
}
