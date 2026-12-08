mod adb;
mod efs_unlock;
mod sync;

use adb::AdbClient;
use globalizer_core::catalog::{
    china_to_global_pairs, global_tweaks, APP_VERSION_NAME, BUNDLED_TARGETS,
    RECOMMENDED_GLOBAL_PACK_PKGS, UNLOCK_ACCOUNT_SERVICES,
};
use globalizer_core::rollback::{self, collect_changed_parameters};
use globalizer_core::root_module::{
    self, build_global_apps_overlay_module, build_global_root_module, ensure_global_apk,
    inspect_apk_package, list_global_pack, scan_global_apk_folder, RootPatchOptions,
};
use serde_json::{json, Value};
use std::collections::BTreeSet;
use std::env;
use std::fs;
use std::net::TcpListener;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::Duration;
use tiny_http::{Header, Method, Request, Response, Server, StatusCode};

const EMBEDDED_INDEX_HTML: &[u8] = include_bytes!("../../../web/index.html");
const EMBEDDED_BANNER_JPG: &[u8] = include_bytes!("../../../web/assets/banner.jpg");
const EMBEDDED_ICON_PNG: &[u8] = include_bytes!("../../../web/assets/icon.png");

struct AppState {
    base_dir: PathBuf,
    serial: Mutex<Option<String>>,
}

impl AppState {
    fn client(&self) -> AdbClient {
        let mut ser = self.serial.lock().unwrap();
        let mut client = AdbClient::new(self.base_dir.clone(), ser.clone());
        if ser.is_none() {
            if let Ok(devs) = client.list_devices() {
                if let Some(d) = devs.into_iter().find(|d| d.state == "device") {
                    *ser = Some(d.serial.clone());
                    client.serial = Some(d.serial);
                }
            }
        }
        client
    }
}

fn detect_base_dir() -> PathBuf {
    if let Ok(v) = env::var("COLOROS_GLOBALIZER_DIR") {
        let p = PathBuf::from(v);
        if p.is_dir() {
            return p;
        }
    }
    if let Ok(cwd) = env::current_dir() {
        if cwd.join("bundled_apks").is_dir() || cwd.join("web").is_dir() {
            return cwd;
        }
        if let Some(parent) = cwd.parent() {
            if parent.join("bundled_apks").is_dir() {
                return parent.to_path_buf();
            }
        }
    }
    if let Ok(exe) = env::current_exe() {
        for anc in exe.ancestors().skip(1) {
            if anc.join("bundled_apks").is_dir() || anc.join("global_apks").is_dir() {
                return anc.to_path_buf();
            }
        }
        if let Some(p) = exe.parent() {
            return p.to_path_buf();
        }
    }
    env::current_dir().unwrap_or_else(|_| PathBuf::from("."))
}

fn cors_headers() -> Vec<Header> {
    vec![
        Header::from_bytes("Access-Control-Allow-Origin", "*").unwrap(),
        Header::from_bytes("Access-Control-Allow-Methods", "GET, POST, OPTIONS").unwrap(),
        Header::from_bytes("Access-Control-Allow-Headers", "Content-Type, X-Filename").unwrap(),
        Header::from_bytes("Access-Control-Allow-Private-Network", "true").unwrap(),
    ]
}

fn respond_json(req: Request, val: Value, status: u16) {
    let body = serde_json::to_vec(&val).unwrap_or_else(|_| b"{}".to_vec());
    let mut resp = Response::from_data(body)
        .with_status_code(StatusCode(status))
        .with_header(Header::from_bytes("Content-Type", "application/json; charset=utf-8").unwrap())
        .with_header(Header::from_bytes("Cache-Control", "no-store").unwrap());
    for h in cors_headers() {
        resp.add_header(h);
    }
    let _ = req.respond(resp);
}

fn respond_bytes(req: Request, data: Vec<u8>, ctype: &str) {
    let mut resp = Response::from_data(data)
        .with_status_code(StatusCode(200))
        .with_header(Header::from_bytes("Content-Type", ctype).unwrap());
    for h in cors_headers() {
        resp.add_header(h);
    }
    let _ = req.respond(resp);
}

fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(s) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(v) = u8::from_str_radix(s, 16) {
                    out.push(v);
                    i += 3;
                    continue;
                }
            }
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).into_owned()
}

fn make_snapshot(client: &AdbClient) -> rollback::Snapshot {
    let info = client.get_device_info();
    let serial = info.get("serial").and_then(|v| v.as_str()).unwrap_or("unknown");
    let model = info.get("model").and_then(|v| v.as_str()).unwrap_or("ColorOS");
    let build_id = info.get("build_id").and_then(|v| v.as_str()).unwrap_or("");
    rollback::create_snapshot(serial, model, build_id)
}

fn handle_request(mut req: Request, state: Arc<AppState>) {
    let method = req.method().clone();
    let raw_url = req.url().to_string();
    let path = raw_url.split('?').next().unwrap_or("/").to_string();

    if method == Method::Options {
        let mut resp = Response::empty(StatusCode(204));
        for h in cors_headers() {
            resp.add_header(h);
        }
        let _ = req.respond(resp);
        return;
    }

    if method == Method::Get {
        if path == "/" || path == "/index.html" {
            let disk = state.base_dir.join("web/index.html");
            let data = fs::read(disk).unwrap_or_else(|_| EMBEDDED_INDEX_HTML.to_vec());
            respond_bytes(req, data, "text/html; charset=utf-8");
            return;
        }
        if let Some(rest) = path.strip_prefix("/assets/") {
            let fname = Path::new(rest).file_name().and_then(|s| s.to_str()).unwrap_or("");
            let disk = state.base_dir.join("web/assets").join(fname);
            let data_opt = fs::read(disk).ok().or_else(|| match fname {
                "banner.jpg" => Some(EMBEDDED_BANNER_JPG.to_vec()),
                "icon.png" => Some(EMBEDDED_ICON_PNG.to_vec()),
                _ => None,
            });
            if let Some(data) = data_opt {
                let ctype = if fname.ends_with(".jpg") || fname.ends_with(".jpeg") {
                    "image/jpeg"
                } else if fname.ends_with(".png") {
                    "image/png"
                } else {
                    "application/octet-stream"
                };
                respond_bytes(req, data, ctype);
                return;
            }
            let _ = req.respond(Response::empty(StatusCode(404)));
            return;
        }
        if path == "/api/status" {
            let mut client = state.client();
            let devices = match client.list_devices() {
                Ok(d) => d,
                Err(e) => {
                    respond_json(
                        req,
                        json!({
                            "ok": false, "error": e, "devices": [],
                            "tweaks": global_tweaks(), "pairs": china_to_global_pairs(),
                            "snapshots": rollback::list_snapshots(&state.base_dir.join("snapshots")),
                        }),
                        200,
                    );
                    return;
                }
            };
            {
                let mut ser = state.serial.lock().unwrap();
                let active: Vec<_> = devices.iter().filter(|d| d.state == "device").collect();
                if let Some(ref s) = *ser {
                    if !active.iter().any(|d| d.serial == *s) {
                        *ser = active.first().map(|d| d.serial.clone());
                        client.serial = ser.clone();
                    }
                }
            }
            let info = if client.serial.is_some() { Some(client.get_device_info()) } else { None };
            if client.serial.is_some() {
                let _ = sync::sync_with_phone(&client);
            }
            let bdir = state.base_dir.join("bundled_apks");
            let mut names: BTreeSet<String> = BUNDLED_TARGETS
                .iter()
                .map(|(f, _, _, _)| (*f).to_string())
                .filter(|f| !f.starts_with("ColorOS-Globalizer-"))
                .collect();
            for ent in fs::read_dir(&bdir).into_iter().flatten().flatten() {
                let p = ent.path();
                if p.is_file() {
                    if let Some(ext) = p.extension().and_then(|s| s.to_str()) {
                        if ext.eq_ignore_ascii_case("apk") || ext.eq_ignore_ascii_case("zip") {
                            if let Some(n) = p.file_name().and_then(|s| s.to_str()) {
                                names.insert(n.to_string());
                            }
                        }
                    }
                }
            }
            let bundled_files: Vec<Value> = names
                .into_iter()
                .map(|name| {
                    let p = bdir.join(&name);
                    let is_local = p.is_file();
                    let sz = if is_local {
                        (fs::metadata(&p).map(|m| m.len()).unwrap_or(0) as f64 / (1024.0 * 1024.0) * 100.0).round() / 100.0
                    } else {
                        0.0
                    };
                    let kind = Path::new(&name).extension().and_then(|s| s.to_str()).unwrap_or("").to_lowercase();
                    json!({"name": name, "size_mb": sz, "kind": kind, "cloud": !is_local})
                })
                .collect();

            let cached_apks: Vec<String> = fs::read_dir(state.base_dir.join("apk_cache"))
                .into_iter()
                .flatten()
                .flatten()
                .filter_map(|e| {
                    let n = e.file_name().to_string_lossy().into_owned();
                    if n.ends_with(".apk") { Some(n) } else { None }
                })
                .collect();

            let snap_dir = state.base_dir.join("snapshots");
            let live_status = if client.serial.is_some() {
                serde_json::to_value(client.inspect_live_status()).unwrap_or(json!({}))
            } else {
                json!({})
            };
            respond_json(
                req,
                json!({
                    "ok": true,
                    "engine": format!("rust/{APP_VERSION_NAME}"),
                    "adb_bin": client.adb_bin,
                    "devices": devices,
                    "selected_serial": client.serial,
                    "device_info": info,
                    "tweaks": global_tweaks(),
                    "pairs": china_to_global_pairs(),
                    "snapshots": rollback::list_snapshots(&snap_dir),
                    "cached_apks": cached_apks,
                    "bundled_files": bundled_files,
                    "efs_status": efs_unlock::get_efs_status(&state.base_dir),
                    "unlock_services": UNLOCK_ACCOUNT_SERVICES.iter().map(|(p, t)| json!({"pkg": p, "title": t})).collect::<Vec<_>>(),
                    "global_pack": list_global_pack(&state.base_dir.join("global_apks")),
                    "sync_state": sync::read_sync_state(&snap_dir),
                    "changed_params": collect_changed_parameters(&snap_dir),
                    "live_status": live_status,
                }),
                200,
            );
            return;
        }
        if path == "/api/packages" {
            let client = state.client();
            if client.serial.is_none() {
                respond_json(req, json!({"ok": false, "error": "Нет подключённого устройства ADB"}), 200);
                return;
            }
            let mut v = client.list_packages_state();
            if let Some(obj) = v.as_object_mut() {
                obj.insert("ok".into(), json!(true));
            }
            respond_json(req, v, 200);
            return;
        }
        if path == "/api/snapshots" {
            respond_json(req, json!({"ok": true, "snapshots": rollback::list_snapshots(&state.base_dir.join("snapshots"))}), 200);
            return;
        }
        if path == "/api/check_updates" {
            let client = state.client();
            respond_json(req, client.check_updates(), 200);
            return;
        }
        if let Some(id_enc) = path.strip_prefix("/api/snapshot/") {
            let snap_id = percent_decode(id_enc);
            match rollback::load_snapshot(&state.base_dir.join("snapshots"), &snap_id) {
                Ok(s) => respond_json(req, json!({"ok": true, "snapshot": s}), 200),
                Err(e) => respond_json(req, json!({"ok": false, "error": e}), 404),
            }
            return;
        }
        let _ = req.respond(Response::empty(StatusCode(404)));
        return;
    }

    if method == Method::Post {
        if path == "/api/upload_apk" {
            let raw_name = req
                .headers()
                .iter()
                .find(|h| h.field.equiv("X-Filename"))
                .map(|h| percent_decode(h.value.as_str()))
                .unwrap_or_else(|| "upload.apk".into());
            let base = Path::new(&raw_name).file_name().and_then(|s| s.to_str()).unwrap_or("upload.apk");
            let mut safe: String = base
                .chars()
                .map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') { c } else { '_' })
                .collect();
            if !safe.to_lowercase().ends_with(".apk") {
                safe.push_str(".apk");
            }
            let mut buf = Vec::new();
            if let Err(e) = req.as_reader().read_to_end(&mut buf) {
                respond_json(req, json!({"ok": false, "error": e.to_string()}), 400);
                return;
            }
            let cache = state.base_dir.join("apk_cache");
            let _ = fs::create_dir_all(&cache);
            let dest = cache.join(&safe);
            if let Err(e) = fs::write(&dest, &buf) {
                respond_json(req, json!({"ok": false, "error": e.to_string()}), 200);
                return;
            }
            match inspect_apk_package(&dest) {
                Ok((pkg, size_mb)) => respond_json(req, json!({"ok": true, "apk": {"package": pkg, "size_mb": size_mb, "name": safe}}), 200),
                Err(e) => respond_json(req, json!({"ok": false, "error": e}), 200),
            }
            return;
        }

        let mut body_str = String::new();
        let _ = req.as_reader().read_to_string(&mut body_str);
        let body: Value = if body_str.trim().is_empty() {
            json!({})
        } else {
            match serde_json::from_str(&body_str) {
                Ok(v) => v,
                Err(e) => {
                    respond_json(req, json!({"ok": false, "error": format!("Ошибка JSON: {e}")}), 400);
                    return;
                }
            }
        };

        if path == "/api/select_device" {
            let s = body.get("serial").and_then(|v| v.as_str()).filter(|s| !s.is_empty()).map(|s| s.to_string());
            *state.serial.lock().unwrap() = s.clone();
            respond_json(req, json!({"ok": true, "selected_serial": s}), 200);
            return;
        }

        let client = state.client();
        if client.serial.is_none() {
            respond_json(req, json!({"ok": false, "error": "Подключите смартфон по USB и разрешите отладку по USB (ADB)."}), 200);
            return;
        }

        match path.as_str() {
            "/api/debloat" => {
                let pkgs: Vec<String> = body.get("packages").and_then(|v| v.as_array()).map(|a| a.iter().filter_map(|x| x.as_str().map(String::from)).collect()).unwrap_or_default();
                let mode = body.get("mode").and_then(|v| v.as_str()).unwrap_or("disable");
                let mut snap = if (mode == "disable" || mode == "remove") && !pkgs.is_empty() { Some(make_snapshot(&client)) } else { None };
                let mut logs = Vec::new();
                let mut ok_cnt = 0usize;
                for pkg in &pkgs {
                    let (ok, msg) = match mode {
                        "disable" => client.disable_package(pkg, snap.as_mut()),
                        "remove" => client.remove_package(pkg, snap.as_mut()),
                        "restore" => client.restore_package(pkg),
                        _ => (false, format!("Неизвестный режим: {mode}")),
                    };
                    if ok { ok_cnt += 1; }
                    logs.push(format!("[{mode}] {pkg}: {msg}"));
                }
                let sid = snap.filter(|s| !s.actions.is_empty()).map(|s| s.id);
                respond_json(req, json!({"ok": true, "processed": pkgs.len(), "succeeded": ok_cnt, "snapshot_id": sid, "logs": logs}), 200);
            }
            "/api/tweaks" => {
                let ids: Vec<String> = body.get("tweak_ids").and_then(|v| v.as_array()).map(|a| a.iter().filter_map(|x| x.as_str().map(String::from)).collect()).unwrap_or_default();
                let mut snap = if !ids.is_empty() { Some(make_snapshot(&client)) } else { None };
                let mut logs = Vec::new();
                let mut results = Vec::new();
                for id in &ids {
                    let r = client.apply_tweak(id, snap.as_mut());
                    if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                        for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                    }
                    results.push(r);
                }
                let sid = snap.filter(|s| !s.actions.is_empty()).map(|s| s.id);
                respond_json(req, json!({"ok": true, "results": results, "snapshot_id": sid, "logs": logs}), 200);
            }
            "/api/notify_battery" => {
                let pkgs: Vec<String> = body.get("packages").and_then(|v| v.as_array()).map(|a| a.iter().filter_map(|x| x.as_str().map(String::from)).collect()).unwrap_or_default();
                let action = body.get("action").and_then(|v| v.as_str()).unwrap_or("both");
                let mut snap = if !pkgs.is_empty() { Some(make_snapshot(&client)) } else { None };
                let mut logs = Vec::new();
                if action == "notify_on" || action == "both" {
                    let n = client.enable_notifications_batch(&pkgs, snap.as_mut());
                    logs.push(format!("Уведомления включены для {n} приложений."));
                }
                if action == "notify_off" {
                    let n = client.disable_notifications_batch(&pkgs, snap.as_mut());
                    logs.push(format!("Уведомления отключены для {n} приложений."));
                }
                if action == "battery_unrestrict" || action == "both" {
                    let n = client.unrestrict_battery_batch(&pkgs, snap.as_mut());
                    logs.push(format!("Ограничения батареи сняты (Doze + автозапуск) для {n} приложений."));
                }
                let sid = snap.filter(|s| !s.actions.is_empty()).map(|s| s.id);
                respond_json(req, json!({"ok": true, "count": pkgs.len(), "snapshot_id": sid, "logs": logs}), 200);
            }
            "/api/replace_apk" => {
                let apk_name = Path::new(body.get("apk_name").and_then(|v| v.as_str()).unwrap_or("")).file_name().and_then(|s| s.to_str()).unwrap_or("");
                let apk_path = state.base_dir.join("apk_cache").join(apk_name);
                if !apk_path.is_file() {
                    respond_json(req, json!({"ok": false, "error": format!("Файл {apk_name} не найден в кэше")}), 200);
                    return;
                }
                let cn_pkg = body.get("cn_pkg").and_then(|v| v.as_str()).unwrap_or("").trim();
                let disable_cn = body.get("disable_cn").and_then(|v| v.as_bool()).unwrap_or(true);
                let mut snap = make_snapshot(&client);
                let mut res = client.replace_china_apk(&apk_path, cn_pkg, disable_cn, Some(&mut snap));
                if let Some(obj) = res.as_object_mut() {
                    obj.insert("snapshot_id".into(), if snap.actions.is_empty() { Value::Null } else { json!(snap.id) });
                }
                respond_json(req, res, 200);
            }
            "/api/preset" => {
                let preset = body.get("preset").and_then(|v| v.as_str()).unwrap_or("balanced");
                let mut snap = make_snapshot(&client);
                let mut logs = Vec::new();
                let pkg_state = client.list_packages_state();
                if preset == "balanced" || preset == "max_noroot" {
                    if let Some(arr) = pkg_state.get("preloads").and_then(|v| v.as_array()) {
                        for p in arr {
                            if p.get("status").and_then(|v| v.as_str()) == Some("enabled") {
                                if let Some(pkg) = p.get("pkg").and_then(|v| v.as_str()) {
                                    let (ok, msg) = if preset == "max_noroot" { client.remove_package(pkg, Some(&mut snap)) } else { client.disable_package(pkg, Some(&mut snap)) };
                                    logs.push(format!("[Предустановка] {pkg}: {}", if ok { "OK" } else { &msg }));
                                }
                            }
                        }
                    }
                    if let Some(arr) = pkg_state.get("system_bloat").and_then(|v| v.as_array()) {
                        for p in arr {
                            if p.get("status").and_then(|v| v.as_str()) == Some("enabled")
                                && (preset == "max_noroot" || p.get("recommended").and_then(|v| v.as_bool()).unwrap_or(false))
                            {
                                if let Some(pkg) = p.get("pkg").and_then(|v| v.as_str()) {
                                    let (ok, msg) = client.disable_package(pkg, Some(&mut snap));
                                    logs.push(format!("[CN-сервис] {pkg}: {}", if ok { "OK" } else { &msg }));
                                }
                            }
                        }
                    }
                    let mut tw = vec!["disable_apk_verifier", "global_search_dots", "disable_power_breeno", "side_swipe_disable_cn_feed", "fix_gms_and_aa", "disable_cn_telemetry_ads"];
                    if preset == "max_noroot" {
                        tw.extend(["fix_link_to_windows", "fix_nfc_mirpay", "fix_contacts_google_role"]);
                    }
                    for tid in tw {
                        let r = client.apply_tweak(tid, Some(&mut snap));
                        if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                            for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                        }
                    }
                }
                if preset == "unlock_prep" {
                    let r = client.prepare_bootloader_unlock(Some(&mut snap));
                    if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                        for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                    }
                }
                if preset == "global_apps_full" {
                    let _ = client.shell_rc(&["pm", "uninstall", "com.xiaomi.calendar"]);
                    let gdir = state.base_dir.join("global_apks");
                    let pack = list_global_pack(&gdir);
                    let mut need_overlay = Vec::new();
                    for it in pack.into_iter().filter(|x| RECOMMENDED_GLOBAL_PACK_PKGS.contains(&x.package.as_str())) {
                        let local = gdir.join(&it.file);
                        let p = if local.is_file() {
                            Some(local)
                        } else if it.device_path.is_empty() {
                            logs.push(format!("[GitHub] Скачиваю {}...", it.file));
                            ensure_global_apk(&gdir, &it.file)
                        } else {
                            None
                        };
                        let r = if let Some(fp) = p {
                            client.replace_china_apk(&fp, &it.cn_pkg, true, Some(&mut snap))
                        } else if !it.device_path.is_empty() {
                            client.replace_china_apk_from_device(&it.device_path, &it.package, &it.cn_pkg, true, Some(&mut snap))
                        } else {
                            logs.push(format!("[Пропуск] {} не найден", it.file));
                            continue;
                        };
                        if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                            for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                        }
                        if !r.get("ok").and_then(|v| v.as_bool()).unwrap_or(false) {
                            need_overlay.push(it);
                        }
                    }
                    if !need_overlay.is_empty() && client.has_root() {
                        let out_zip = state.base_dir.join("generated_modules/ColorOS-Globalizer-GlobalApps.zip");
                        if build_global_apps_overlay_module(&out_zip, &need_overlay, Some(&gdir)).is_ok() {
                            let rm = client.install_root_module(&out_zip);
                            if let Some(arr) = rm.get("logs").and_then(|v| v.as_array()) {
                                for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                            }
                        }
                    }
                }
                if preset == "balanced" || preset == "max_noroot" || preset == "notify_all" {
                    let targets: Vec<String> = pkg_state
                        .get("user_apps")
                        .and_then(|v| v.as_array())
                        .map(|arr| {
                            arr.iter()
                                .filter(|a| !a.get("disabled").and_then(|v| v.as_bool()).unwrap_or(false))
                                .filter(|a| preset != "balanced" || a.get("important").and_then(|v| v.as_bool()).unwrap_or(false))
                                .filter_map(|a| a.get("pkg").and_then(|v| v.as_str()).map(String::from))
                                .collect()
                        })
                        .unwrap_or_default();
                    if !targets.is_empty() {
                        client.enable_notifications_batch(&targets, Some(&mut snap));
                        client.unrestrict_battery_batch(&targets, Some(&mut snap));
                        logs.push(format!("[Массово] Уведомления + Doze применены к {} приложениям.", targets.len()));
                    }
                }
                let sid = if snap.actions.is_empty() { Value::Null } else { json!(snap.id) };
                respond_json(req, json!({"ok": true, "preset": preset, "snapshot_id": sid, "logs": logs}), 200);
            }
            "/api/scan_global_folder" => {
                let folder = body.get("path").and_then(|v| v.as_str()).unwrap_or("").trim();
                match scan_global_apk_folder(Path::new(folder), &state.base_dir.join("apk_cache")) {
                    Ok(found) => respond_json(req, json!({"ok": true, "found": found, "logs": [format!("Найдено Global APK: {}", found.len())]}), 200),
                    Err(e) => respond_json(req, json!({"ok": false, "error": e}), 200),
                }
            }
            "/api/sync" => respond_json(req, sync::sync_with_phone(&client), 200),
            "/api/pull_global_apks" => respond_json(req, client.pull_global_apks_from_device(), 200),
            "/api/root_patch_build" => {
                let opts = RootPatchOptions {
                    include_gms: body.get("include_gms").and_then(|v| v.as_bool()).unwrap_or(true),
                    include_wearos: body.get("include_wearos").and_then(|v| v.as_bool()).unwrap_or(true),
                    include_discover: body.get("include_discover").and_then(|v| v.as_bool()).unwrap_or(true),
                    include_global_doze: body.get("include_global_doze").and_then(|v| v.as_bool()).unwrap_or(true),
                    include_global_features: body.get("include_global_features").and_then(|v| v.as_bool()).unwrap_or(true),
                    include_desktop: body.get("include_desktop").and_then(|v| v.as_bool()).unwrap_or(true),
                    include_carrier: body.get("include_carrier").and_then(|v| v.as_bool()).unwrap_or(false),
                };
                let out_zip = state.base_dir.join("generated_modules/ColorOS-Globalizer-RootPatch.zip");
                let override_doze = fs::read_to_string(state.base_dir.join("global_configs/global_deviceidle_whitelist.xml")).ok();
                match build_global_root_module(&out_zip, &opts, override_doze.as_deref()) {
                    Ok(p) => {
                        let mut logs = vec![format!("Собран Magisk/KSU ZIP-модуль (Rust Core v1.5): {}", p.display())];
                        if body.get("install_now").and_then(|v| v.as_bool()).unwrap_or(true) {
                            let r = client.install_root_module(&p);
                            if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                                for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                            }
                            respond_json(req, json!({"ok": r.get("ok").and_then(|v| v.as_bool()).unwrap_or(true), "zip_path": p.to_string_lossy(), "logs": logs}), 200);
                        } else {
                            respond_json(req, json!({"ok": true, "zip_path": p.to_string_lossy(), "logs": logs}), 200);
                        }
                    }
                    Err(e) => respond_json(req, json!({"ok": false, "error": e}), 200),
                }
            }
            "/api/install_global_pack" => {
                let files: Vec<String> = body.get("files").and_then(|v| v.as_array()).map(|a| a.iter().filter_map(|x| x.as_str().map(String::from)).collect()).unwrap_or_default();
                let mode = body.get("mode").and_then(|v| v.as_str()).unwrap_or("adb");
                if files.is_empty() {
                    respond_json(req, json!({"ok": false, "error": "Выберите хотя бы один Global APK"}), 200);
                    return;
                }
                let gdir = state.base_dir.join("global_apks");
                let pack = list_global_pack(&gdir);
                if mode == "root_overlay" {
                    let chosen: Vec<_> = pack.into_iter().filter(|it| files.contains(&it.file)).collect();
                    let out_zip = state.base_dir.join("generated_modules/ColorOS-Globalizer-GlobalApps.zip");
                    match build_global_apps_overlay_module(&out_zip, &chosen, Some(&gdir)) {
                        Ok(zp) => {
                            let mut r = client.install_root_module(&zp);
                            if let Some(o) = r.as_object_mut() { o.insert("zip_path".into(), json!(zp.to_string_lossy())); }
                            respond_json(req, r, 200);
                        }
                        Err(e) => respond_json(req, json!({"ok": false, "error": e}), 200),
                    }
                    return;
                }
                let disable_cn = body.get("disable_cn").and_then(|v| v.as_bool()).unwrap_or(false);
                let mut snap = make_snapshot(&client);
                let mut logs = Vec::new();
                let mut ok_cnt = 0usize;
                for fname in &files {
                    let meta = pack.iter().find(|it| it.file == *fname);
                    let local = gdir.join(fname);
                    let fp = if local.is_file() {
                        Some(local)
                    } else if meta.map(|m| m.device_path.is_empty()).unwrap_or(true) {
                        logs.push(format!("[GitHub] Скачиваю {fname}..."));
                        ensure_global_apk(&gdir, fname)
                    } else {
                        None
                    };
                    let r = if let Some(p) = fp {
                        client.replace_china_apk(&p, meta.map(|m| m.cn_pkg.as_str()).unwrap_or(""), disable_cn, Some(&mut snap))
                    } else if let Some(m) = meta.filter(|m| !m.device_path.is_empty()) {
                        client.replace_china_apk_from_device(&m.device_path, &m.package, &m.cn_pkg, disable_cn, Some(&mut snap))
                    } else {
                        logs.push(format!("Файл {fname} не найден"));
                        continue;
                    };
                    if r.get("ok").and_then(|v| v.as_bool()).unwrap_or(false) { ok_cnt += 1; }
                    if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                        for l in arr { if let Some(s) = l.as_str() { logs.push(s.to_string()); } }
                    }
                }
                let sid = if snap.actions.is_empty() { Value::Null } else { json!(snap.id) };
                respond_json(req, json!({"ok": true, "succeeded": ok_cnt, "total": files.len(), "snapshot_id": sid, "logs": logs}), 200);
            }
            "/api/install_bundled" => {
                let filename = body.get("filename").and_then(|v| v.as_str()).unwrap_or("");
                let mut snap = make_snapshot(&client);
                let mut res = client.install_bundled_file(filename, Some(&mut snap));
                if let Some(obj) = res.as_object_mut() {
                    obj.insert("snapshot_id".into(), if snap.actions.is_empty() { Value::Null } else { json!(snap.id) });
                }
                respond_json(req, res, 200);
            }
            "/api/install_remote_update" => {
                let url = body.get("url").and_then(|v| v.as_str()).unwrap_or("");
                let file = body.get("file").and_then(|v| v.as_str()).unwrap_or("");
                let kind = body.get("kind").and_then(|v| v.as_str()).unwrap_or("apk");
                let target = body.get("target").and_then(|v| v.as_str()).unwrap_or("");
                respond_json(req, client.install_remote_update(url, file, kind, target), 200);
            }
            "/api/uninstall_bundled" => {
                let filename = body.get("filename").and_then(|v| v.as_str()).unwrap_or("");
                respond_json(req, client.uninstall_bundled_file(filename), 200);
            }
            "/api/reboot" => {
                let mode = body.get("mode").and_then(|v| v.as_str()).unwrap_or("soft");
                respond_json(req, client.reboot_device(mode), 200);
            }
            "/api/uninstall_root_module" => {
                let mid = body.get("module_id").and_then(|v| v.as_str()).unwrap_or("coloros_globalizer_patch");
                respond_json(req, client.uninstall_root_module(mid), 200);
            }
            "/api/efs/unlock_bands" => respond_json(req, efs_unlock::unlock_all_bands(&client), 200),
            "/api/efs/restore_bands" => respond_json(req, efs_unlock::restore_efs_bands(&client), 200),
            "/api/rollback" => {
                let sid = body
                    .get("snap_id")
                    .or_else(|| body.get("snapshot_id"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                respond_json(req, client.rollback_snapshot(sid), 200);
            }
            _ => {
                let _ = req.respond(Response::empty(StatusCode(404)));
            }
        }
        return;
    }

    let _ = req.respond(Response::empty(StatusCode(405)));
}

fn pick_port(preferred: u16) -> u16 {
    for p in preferred..preferred.saturating_add(20) {
        if TcpListener::bind(("127.0.0.1", p)).is_ok() {
            return p;
        }
    }
    0
}

fn open_browser(url: &str) {
    #[cfg(target_os = "macos")]
    let _ = Command::new("open").arg(url).spawn();
    #[cfg(target_os = "linux")]
    let _ = Command::new("xdg-open").arg(url).spawn();
    #[cfg(target_os = "windows")]
    let _ = Command::new("cmd").args(["/C", "start", "", url]).spawn();
}

fn main() {
    let args: Vec<String> = env::args().collect();
    if args.iter().any(|a| a == "--version" || a == "-V") {
        println!("coloros-globalizer (Rust) v{APP_VERSION_NAME}");
        return;
    }
    let no_browser = args.iter().any(|a| a == "--no-browser");
    let preferred_port = args
        .windows(2)
        .find(|w| w[0] == "--port")
        .and_then(|w| w[1].parse::<u16>().ok())
        .unwrap_or(8765);

    let base_dir = detect_base_dir();
    let _ = fs::create_dir_all(base_dir.join("apk_cache"));
    let _ = fs::create_dir_all(base_dir.join("bundled_apks"));
    let _ = fs::create_dir_all(base_dir.join("snapshots"));
    let _ = root_module::list_global_pack(&base_dir.join("global_apks"));

    let port = pick_port(preferred_port);
    let addr = format!("127.0.0.1:{port}");
    let server = Server::http(&addr).expect("Не удалось запустить HTTP-сервер");
    let url = format!("http://{addr}");
    println!("🦀 ColorOS Globalizer (Rust v{APP_VERSION_NAME}) запущен: {url}");
    println!("   Рабочая директория: {}", base_dir.display());
    println!("   Для остановки нажмите Ctrl+C");

    if !no_browser {
        let u = url.clone();
        thread::spawn(move || {
            thread::sleep(Duration::from_millis(500));
            open_browser(&u);
        });
    }

    let state = Arc::new(AppState {
        base_dir,
        serial: Mutex::new(None),
    });

    for req in server.incoming_requests() {
        let st = Arc::clone(&state);
        thread::spawn(move || handle_request(req, st));
    }
}
