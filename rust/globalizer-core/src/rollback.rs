use chrono::Local;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::HashMap;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SnapshotAction {
    #[serde(default)]
    pub time: String,
    pub kind: String,
    pub target: String,
    #[serde(default)]
    pub before: Value,
    #[serde(default)]
    pub after: Value,
    #[serde(default)]
    pub note: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Snapshot {
    pub id: String,
    pub created_at: String,
    #[serde(default)]
    pub serial: String,
    #[serde(default)]
    pub model: String,
    #[serde(default)]
    pub build_id: String,
    #[serde(default = "default_pc_source")]
    pub source: String,
    #[serde(default)]
    pub actions: Vec<SnapshotAction>,
}

fn default_pc_source() -> String {
    "pc".into()
}

#[derive(Debug, Clone, Serialize)]
pub struct SnapshotSummary {
    pub id: String,
    pub created_at: String,
    pub model: String,
    pub serial: String,
    pub build_id: String,
    pub count: usize,
    pub actions_count: usize,
    pub source: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChangedParam {
    pub kind: String,
    pub target: String,
    pub before: Value,
    pub after: Value,
    pub note: String,
    pub snapshot_id: String,
    pub created_at: String,
    pub source: String,
}

pub fn create_snapshot(serial: &str, model: &str, build_id: &str) -> Snapshot {
    let now = Local::now();
    let ts = now.format("%Y%m%d_%H%M%S");
    let clean_model: String = model
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '_' || c == '-' { c } else { '_' })
        .collect();
    let m = if clean_model.is_empty() { "ColorOS".to_string() } else { clean_model };
    Snapshot {
        id: format!("snap_{m}_{ts}"),
        created_at: now.format("%Y-%m-%d %H:%M:%S").to_string(),
        serial: serial.to_string(),
        model: m,
        build_id: build_id.to_string(),
        source: "pc".into(),
        actions: Vec::new(),
    }
}

pub fn save_snapshot(snap_dir: &Path, snap: &Snapshot) -> Result<PathBuf, String> {
    fs::create_dir_all(snap_dir).map_err(|e| format!("mkdir snapshots: {e}"))?;
    let path = snap_dir.join(format!("{}.json", snap.id));
    let tmp = snap_dir.join(format!("{}.tmp", snap.id));
    let txt = serde_json::to_string_pretty(snap).map_err(|e| format!("json snapshot: {e}"))?;
    fs::write(&tmp, txt).map_err(|e| format!("write tmp snapshot: {e}"))?;
    fs::rename(&tmp, &path).map_err(|e| format!("rename snapshot: {e}"))?;
    Ok(path)
}

pub fn record_action(
    snap_dir: &Path,
    snap: &mut Snapshot,
    kind: &str,
    target: &str,
    before: Value,
    after: Value,
    note: &str,
) {
    snap.actions.push(SnapshotAction {
        time: Local::now().format("%Y-%m-%dT%H:%M:%S").to_string(),
        kind: kind.to_string(),
        target: target.to_string(),
        before,
        after,
        note: note.to_string(),
    });
    let _ = save_snapshot(snap_dir, snap);
}

pub fn list_snapshots(snap_dir: &Path) -> Vec<SnapshotSummary> {
    let _ = fs::create_dir_all(snap_dir);
    let mut files: Vec<PathBuf> = fs::read_dir(snap_dir)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.extension().and_then(|s| s.to_str()) == Some("json")
                && p.file_name().and_then(|s| s.to_str()) != Some("sync_state.json")
        })
        .collect();
    files.sort();
    files.reverse();

    let mut out = Vec::new();
    for p in files {
        if let Ok(txt) = fs::read_to_string(&p) {
            if let Ok(d) = serde_json::from_str::<Snapshot>(&txt) {
                let cnt = d.actions.len();
                out.push(SnapshotSummary {
                    id: d.id,
                    created_at: d.created_at,
                    model: d.model,
                    serial: d.serial,
                    build_id: d.build_id,
                    count: cnt,
                    actions_count: cnt,
                    source: d.source,
                });
            }
        }
    }
    out
}

pub fn load_snapshot(snap_dir: &Path, snap_id: &str) -> Result<Snapshot, String> {
    let safe = Path::new(snap_id)
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or(snap_id);
    let path = snap_dir.join(format!("{safe}.json"));
    let txt = fs::read_to_string(&path).map_err(|_| format!("Снимок {snap_id} не найден"))?;
    serde_json::from_str(&txt).map_err(|e| format!("Ошибка чтения снимка {snap_id}: {e}"))
}

pub fn collect_changed_parameters(snap_dir: &Path) -> Vec<ChangedParam> {
    let _ = fs::create_dir_all(snap_dir);
    let mut files: Vec<PathBuf> = fs::read_dir(snap_dir)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.file_name()
                .and_then(|s| s.to_str())
                .map(|n| n.starts_with("snap_") && n.ends_with(".json"))
                .unwrap_or(false)
        })
        .collect();
    files.sort();

    let mut latest: HashMap<(String, String), ChangedParam> = HashMap::new();
    for p in files {
        let Ok(txt) = fs::read_to_string(&p) else { continue };
        let Ok(d) = serde_json::from_str::<Snapshot>(&txt) else { continue };
        for act in d.actions {
            if act.target.is_empty() {
                continue;
            }
            latest.insert(
                (act.kind.clone(), act.target.clone()),
                ChangedParam {
                    kind: act.kind,
                    target: act.target,
                    before: act.before,
                    after: act.after,
                    note: act.note,
                    snapshot_id: d.id.clone(),
                    created_at: d.created_at.clone(),
                    source: d.source.clone(),
                },
            );
        }
    }
    let mut items: Vec<ChangedParam> = latest.into_values().collect();
    items.sort_by(|a, b| {
        b.created_at
            .cmp(&a.created_at)
            .then_with(|| b.kind.cmp(&a.kind))
            .then_with(|| b.target.cmp(&a.target))
    });
    items
}
