use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::fs;
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

use crate::catalog::{APP_VERSION_CODE, APP_VERSION_NAME, MANIFEST_URLS};
use crate::http_dl::http_get_string;

#[derive(Debug, Clone, Deserialize)]
pub struct RemoteManifest {
    #[serde(default)]
    pub updated_at: String,
    pub app: Option<RemoteApp>,
    pub root_patch: Option<RemoteRootPatch>,
    #[serde(default)]
    pub patches: Vec<RemotePatch>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct RemoteApp {
    #[serde(rename = "versionName", default)]
    pub version_name: String,
    #[serde(rename = "versionCode", default)]
    pub version_code: i32,
    #[serde(default)]
    pub apk_name: String,
    #[serde(default)]
    pub apk_url: String,
    #[serde(default)]
    pub release_url: String,
    #[serde(default)]
    pub changelog: Vec<String>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct RemoteRootPatch {
    #[serde(default)]
    pub id: String,
    #[serde(default)]
    pub name: String,
    #[serde(default)]
    pub version: String,
    #[serde(rename = "versionCode", default)]
    pub version_code: i32,
    #[serde(default)]
    pub zip_name: String,
    #[serde(default)]
    pub zip_url: String,
    #[serde(default)]
    pub changelog: String,
}

#[derive(Debug, Clone, Deserialize)]
pub struct RemotePatch {
    #[serde(default)]
    pub file: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub kind: String,
    #[serde(default)]
    pub target: String,
    #[serde(default)]
    pub version: String,
    #[serde(rename = "versionCode", default)]
    pub version_code: i32,
    #[serde(default)]
    pub url: String,
    #[serde(default)]
    pub changelog: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct AppUpdateResult {
    pub pc_version: String,
    pub pc_code: i32,
    pub pc_has_update: bool,
    pub phone_installed: bool,
    pub phone_version: String,
    pub phone_code: i32,
    pub phone_has_update: bool,
    pub has_update: bool,
    pub remote_version: String,
    pub remote_code: i32,
    pub apk_name: String,
    pub apk_url: String,
    pub release_url: String,
    pub changelog: Vec<String>,
}

#[derive(Debug, Clone, Serialize)]
pub struct PatchUpdateResult {
    pub title: String,
    pub file: String,
    pub kind: String,
    pub target: String,
    pub installed: bool,
    pub installed_version: String,
    pub installed_code: i32,
    pub remote_version: String,
    pub remote_code: i32,
    pub has_update: bool,
    pub url: String,
    pub changelog: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct UpdateCheckResult {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<String>,
    pub source: String,
    pub updated_at: String,
    pub total_updates: usize,
    pub app: Option<AppUpdateResult>,
    pub root_patch: Option<PatchUpdateResult>,
    pub patch_updates: Vec<PatchUpdateResult>,
    pub all_patches: Vec<PatchUpdateResult>,
}

pub fn is_newer(inst_code: i32, inst_ver: &str, rem_code: i32, rem_ver: &str) -> bool {
    if rem_code > 0 && inst_code > 0 {
        return rem_code > inst_code;
    }
    if rem_code > 0 && inst_code <= 0 {
        return true;
    }
    let a = inst_ver.trim().trim_start_matches(['v', 'V']);
    let b = rem_ver.trim().trim_start_matches(['v', 'V']);
    !a.is_empty() && !b.is_empty() && a != b
}

pub fn fetch_manifest(local_fallback: Option<&Path>) -> Result<(RemoteManifest, String), String> {
    let bust = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_secs() / 60)
        .unwrap_or(0);
    let mut last_err = String::new();
    for base in MANIFEST_URLS {
        let url = format!("{base}?t={bust}");
        match http_get_string(&url, 12) {
            Ok(txt) => match serde_json::from_str::<RemoteManifest>(&txt) {
                Ok(m) => return Ok((m, (*base).to_string())),
                Err(e) => last_err = format!("JSON parse error: {e}"),
            },
            Err(e) => last_err = e,
        }
    }
    if let Some(p) = local_fallback {
        if p.is_file() {
            let txt = fs::read_to_string(p).map_err(|e| format!("read local manifest: {e}"))?;
            let m = serde_json::from_str::<RemoteManifest>(&txt)
                .map_err(|e| format!("parse local manifest: {e}"))?;
            return Ok((m, "local-fallback".into()));
        }
    }
    Err(format!("Не удалось загрузить updates.json ({last_err})"))
}

pub fn evaluate_updates(
    manifest: RemoteManifest,
    source: String,
    local_app_ver: &str,
    local_app_code: i32,
    apk_vers: &HashMap<String, (String, i32)>,
    mod_vers: &HashMap<String, (String, i32)>,
) -> UpdateCheckResult {
    let app_res = manifest.app.map(|a| {
        let phone_app = apk_vers.get("com.kostubet.globalizer");
        let pc_has = is_newer(local_app_code, local_app_ver, a.version_code, &a.version_name);
        let ph_has = phone_app
            .map(|(v, c)| is_newer(*c, v, a.version_code, &a.version_name))
            .unwrap_or(false);
        AppUpdateResult {
            pc_version: local_app_ver.to_string(),
            pc_code: local_app_code,
            pc_has_update: pc_has,
            phone_installed: phone_app.is_some(),
            phone_version: phone_app.map(|(v, _)| v.clone()).unwrap_or_default(),
            phone_code: phone_app.map(|(_, c)| *c).unwrap_or(0),
            phone_has_update: ph_has,
            has_update: pc_has || ph_has,
            remote_version: a.version_name.clone(),
            remote_code: a.version_code,
            apk_name: if a.apk_name.is_empty() {
                format!("ColorOS-Globalizer-{}.apk", a.version_name)
            } else {
                a.apk_name
            },
            apk_url: a.apk_url,
            release_url: a.release_url,
            changelog: a.changelog,
        }
    });

    let rp_res = manifest.root_patch.map(|rp| {
        let id = if rp.id.is_empty() {
            "coloros_globalizer_patch".to_string()
        } else {
            rp.id
        };
        let inst = mod_vers.get(&id);
        let has_upd = inst
            .map(|(v, c)| is_newer(*c, v, rp.version_code, &rp.version))
            .unwrap_or(false);
        PatchUpdateResult {
            title: if rp.name.is_empty() { "ColorOS Globalizer Root Patch".into() } else { rp.name },
            file: if rp.zip_name.is_empty() { "ColorOS-Globalizer-RootPatch.zip".into() } else { rp.zip_name },
            kind: "zip".into(),
            target: id,
            installed: inst.is_some(),
            installed_version: inst.map(|(v, _)| v.clone()).unwrap_or_default(),
            installed_code: inst.map(|(_, c)| *c).unwrap_or(0),
            remote_version: rp.version,
            remote_code: rp.version_code,
            has_update: has_upd,
            url: rp.zip_url,
            changelog: rp.changelog,
        }
    });

    let mut all_patches = Vec::new();
    let mut patch_updates = Vec::new();
    for p in manifest.patches {
        let inst = if p.kind == "zip" {
            mod_vers.get(&p.target)
        } else {
            apk_vers.get(&p.target)
        };
        let has_upd = inst
            .map(|(v, c)| is_newer(*c, v, p.version_code, &p.version))
            .unwrap_or(false);
        let entry = PatchUpdateResult {
            title: if p.title.is_empty() { p.file.clone() } else { p.title },
            file: p.file,
            kind: if p.kind.is_empty() { "apk".into() } else { p.kind },
            target: p.target,
            installed: inst.is_some(),
            installed_version: inst.map(|(v, _)| v.clone()).unwrap_or_default(),
            installed_code: inst.map(|(_, c)| *c).unwrap_or(0),
            remote_version: p.version,
            remote_code: p.version_code,
            has_update: has_upd,
            url: p.url,
            changelog: p.changelog,
        };
        if has_upd {
            patch_updates.push(entry.clone());
        }
        all_patches.push(entry);
    }

    let total = usize::from(app_res.as_ref().map(|a| a.has_update).unwrap_or(false))
        + usize::from(rp_res.as_ref().map(|r| r.has_update).unwrap_or(false))
        + patch_updates.len();

    UpdateCheckResult {
        ok: true,
        error: None,
        source,
        updated_at: manifest.updated_at,
        total_updates: total,
        app: app_res,
        root_patch: rp_res,
        patch_updates,
        all_patches,
    }
}

pub fn check_updates_with_versions(
    local_fallback: Option<&Path>,
    local_app_ver: Option<&str>,
    local_app_code: Option<i32>,
    apk_vers: &HashMap<String, (String, i32)>,
    mod_vers: &HashMap<String, (String, i32)>,
) -> UpdateCheckResult {
    match fetch_manifest(local_fallback) {
        Ok((m, src)) => evaluate_updates(
            m,
            src,
            local_app_ver.unwrap_or(APP_VERSION_NAME),
            local_app_code.unwrap_or(APP_VERSION_CODE),
            apk_vers,
            mod_vers,
        ),
        Err(e) => UpdateCheckResult {
            ok: false,
            error: Some(e),
            source: String::new(),
            updated_at: String::new(),
            total_updates: 0,
            app: None,
            root_patch: None,
            patch_updates: Vec::new(),
            all_patches: Vec::new(),
        },
    }
}

pub fn parse_modules_versions_output(raw: &str) -> HashMap<String, (String, i32)> {
    let mut map: HashMap<String, (String, i32)> = HashMap::new();
    for line in raw.lines() {
        let Some(rest) = line.trim().strip_prefix("MOD|") else {
            continue;
        };
        let parts: Vec<&str> = rest.split('|').collect();
        if parts.len() < 3 {
            continue;
        }
        let id = parts[0].trim();
        if id.is_empty() {
            continue;
        }
        let ver = parts[1].trim().to_string();
        let vc = parts[2].trim().parse::<i32>().unwrap_or(0);
        let replace = map.get(id).map(|(_, old)| vc >= *old).unwrap_or(true);
        if replace {
            map.insert(id.to_string(), (ver, vc));
        }
    }
    map
}
