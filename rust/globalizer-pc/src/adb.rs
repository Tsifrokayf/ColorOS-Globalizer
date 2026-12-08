use base64::Engine;
use globalizer_core::catalog::{
    self, bundled_target, is_cn_preload, is_important_app, is_protected, BUNDLED_TARGETS,
    CN_PRELOADS, CN_SYSTEM_BLOAT, UNLOCK_ACCOUNT_SERVICES,
};
use globalizer_core::http_dl::http_download_to_path;
use globalizer_core::probe::{parse_live_probe, LiveStatusReport, BASE_PROBE_SCRIPT, ROOT_PROBE_SCRIPT};
use globalizer_core::rollback::{self, Snapshot};
use globalizer_core::root_module::{ensure_bundled_file, inspect_apk_package};
use globalizer_core::scripts::{
    patch_region_discover_xml, sanitize_id, shell_quote, uninstall_module_cmd,
    EMULA_POST_INSTALL_CMD, READ_MODULES_VERSIONS_CMD, SAFE_SOFT_REBOOT_CMD,
};
use globalizer_core::updater::{self, parse_modules_versions_output};
use serde::Serialize;
use serde_json::{json, Value};
use std::collections::{BTreeSet, HashMap};
use std::env;
use std::fs;
use std::path::{Path, PathBuf};
use std::process::Command;

#[derive(Debug, Clone, Serialize)]
pub struct AdbDevice {
    pub serial: String,
    pub state: String,
    pub model: String,
}

#[derive(Clone)]
pub struct AdbClient {
    pub adb_bin: String,
    pub serial: Option<String>,
    pub base_dir: PathBuf,
}

pub fn find_adb(base_dir: &Path) -> String {
    let home = env::var("HOME").unwrap_or_default();
    let candidates = [
        env::var("ADB_PATH").unwrap_or_default(),
        base_dir.join("platform-tools/adb").to_string_lossy().into_owned(),
        base_dir.join("platform-tools/adb.exe").to_string_lossy().into_owned(),
        "/opt/homebrew/bin/adb".into(),
        "/usr/local/bin/adb".into(),
        format!("{home}/Library/Android/sdk/platform-tools/adb"),
        format!("{home}/Android/Sdk/platform-tools/adb"),
    ];
    for c in candidates {
        if !c.is_empty() && Path::new(&c).is_file() {
            return c;
        }
    }
    "adb".into()
}

impl AdbClient {
    pub fn new(base_dir: PathBuf, serial: Option<String>) -> Self {
        let adb_bin = find_adb(&base_dir);
        Self { adb_bin, serial, base_dir }
    }

    pub fn snap_dir(&self) -> PathBuf {
        self.base_dir.join("snapshots")
    }

    pub fn bundled_dir(&self) -> PathBuf {
        self.base_dir.join("bundled_apks")
    }

    pub fn apk_cache_dir(&self) -> PathBuf {
        self.base_dir.join("apk_cache")
    }

    pub fn cmd(&self, args: &[&str]) -> Result<(i32, String, String), String> {
        let mut c = Command::new(&self.adb_bin);
        if let Some(ref s) = self.serial {
            c.arg("-s").arg(s);
        }
        c.args(args);
        let out = c.output().map_err(|e| {
            format!("Не найден adb ({}): {e}. Установите Android Platform Tools.", self.adb_bin)
        })?;
        let rc = out.status.code().unwrap_or(-1);
        let stdout = String::from_utf8_lossy(&out.stdout).into_owned();
        let stderr = String::from_utf8_lossy(&out.stderr).into_owned();
        Ok((rc, stdout, stderr))
    }

    pub fn list_devices(&self) -> Result<Vec<AdbDevice>, String> {
        let mut c = Command::new(&self.adb_bin);
        c.args(["devices", "-l"]);
        let out = c.output().map_err(|e| format!("Не найден adb: {e}"))?;
        let stdout = String::from_utf8_lossy(&out.stdout);
        let mut devs = Vec::new();
        for line in stdout.lines().skip(1) {
            let parts: Vec<&str> = line.split_whitespace().collect();
            if parts.len() < 2 {
                continue;
            }
            let serial = parts[0].to_string();
            let state = parts[1].to_string();
            let mut model = String::new();
            for tok in &parts[2..] {
                if let Some(m) = tok.strip_prefix("model:") {
                    model = m.to_string();
                }
            }
            devs.push(AdbDevice { serial, state, model });
        }
        Ok(devs)
    }

    pub fn shell(&self, args: &[&str]) -> String {
        let mut all = Vec::with_capacity(args.len() + 1);
        all.push("shell");
        all.extend_from_slice(args);
        match self.cmd(&all) {
            Ok((rc, out, err)) => {
                let o = out.trim();
                let e = err.trim();
                if rc != 0 && o.is_empty() && !e.is_empty() {
                    e.to_string()
                } else {
                    o.to_string()
                }
            }
            Err(_) => String::new(),
        }
    }

    pub fn shell_rc(&self, args: &[&str]) -> (i32, String) {
        let mut all = Vec::with_capacity(args.len() + 1);
        all.push("shell");
        all.extend_from_slice(args);
        match self.cmd(&all) {
            Ok((rc, out, err)) => {
                let combined = if err.trim().is_empty() {
                    out.trim().to_string()
                } else if out.trim().is_empty() {
                    err.trim().to_string()
                } else {
                    format!("{}\n{}", out.trim(), err.trim())
                };
                (rc, combined)
            }
            Err(e) => (-1, e),
        }
    }

    pub fn su_shell(&self, command: &str) -> (i32, String) {
        let wrapped = format!("su -c {}", shell_quote(command));
        self.shell_rc(&[&wrapped])
    }

    pub fn has_root(&self) -> bool {
        let (rc, out) = self.su_shell("id");
        rc == 0 && out.contains("uid=0")
    }

    pub fn get_device_info(&self) -> Value {
        let prop = |k: &str| self.shell(&["getprop", k]);
        let model = prop("ro.product.model");
        let market = {
            let a = prop("ro.vendor.oplus.market.name");
            if !a.is_empty() { a } else {
                let b = prop("ro.product.marketname");
                if !b.is_empty() { b } else { model.clone() }
            }
        };
        let coloros = {
            let a = prop("ro.build.version.oplusrom.display");
            if !a.is_empty() { a } else {
                let b = prop("ro.build.version.oplusrom");
                if !b.is_empty() { b } else { prop("ro.build.display.id") }
            }
        };
        let region = {
            let a = prop("persist.sys.oplus.region");
            if !a.is_empty() { a } else {
                let b = prop("ro.oplus.pipeline.region");
                if !b.is_empty() { b } else { "CN".into() }
            }
        };
        json!({
            "model": model,
            "market_name": market,
            "brand": prop("ro.product.brand"),
            "android_ver": prop("ro.build.version.release"),
            "sdk": prop("ro.build.version.sdk"),
            "coloros_ver": coloros,
            "build_id": prop("ro.build.display.id"),
            "region": region,
            "serial": self.serial.clone().unwrap_or_default(),
            "has_root": self.has_root(),
            "engine": format!("Rust Core v{}", catalog::APP_VERSION_NAME),
        })
    }

    pub fn parse_pkg_list(raw: &str) -> BTreeSet<String> {
        raw.lines()
            .filter_map(|l| l.trim().strip_prefix("package:").map(|s| s.trim().to_string()))
            .collect()
    }

    fn get_doze_whitelist(&self) -> BTreeSet<String> {
        let raw = self.shell(&["dumpsys", "deviceidle", "whitelist"]);
        raw.lines()
            .filter_map(|l| l.trim().split(',').nth(1).map(|s| s.trim().to_string()))
            .collect()
    }

    pub fn list_packages_state(&self) -> Value {
        let all_u = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "-u", "--user", "0"]));
        let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
        let disabled = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "-d", "--user", "0"]));
        let third_party = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "-3", "--user", "0"]));
        let doze_wl = self.get_doze_whitelist();

        let pkg_status = |pkg: &str| -> &'static str {
            if !installed.contains(pkg) {
                if all_u.contains(pkg) { "removed" } else { "absent" }
            } else if disabled.contains(pkg) {
                "disabled"
            } else {
                "enabled"
            }
        };

        let mut preloads = Vec::new();
        let mut preloads_active = 0usize;
        for (pkg, title, desc) in CN_PRELOADS {
            let st = pkg_status(pkg);
            if st == "absent" {
                continue;
            }
            if st == "enabled" {
                preloads_active += 1;
            }
            preloads.push(json!({
                "pkg": pkg, "title": title, "description": desc,
                "status": st, "recommended": true, "protected": is_protected(pkg).is_some(),
            }));
        }

        let mut system_bloat = Vec::new();
        let mut bloat_active = 0usize;
        for (pkg, title, desc, rec) in CN_SYSTEM_BLOAT {
            let st = pkg_status(pkg);
            if st == "absent" {
                continue;
            }
            if st == "enabled" {
                bloat_active += 1;
            }
            system_bloat.push(json!({
                "pkg": pkg, "title": title, "description": desc,
                "status": st, "recommended": rec, "protected": is_protected(pkg).is_some(),
            }));
        }

        let mut tp_sorted: Vec<String> = third_party.iter().cloned().collect();
        tp_sorted.sort_by(|a, b| {
            let ia = !is_important_app(a);
            let ib = !is_important_app(b);
            ia.cmp(&ib).then_with(|| a.to_lowercase().cmp(&b.to_lowercase()))
        });
        let user_apps: Vec<Value> = tp_sorted
            .into_iter()
            .filter(|p| !is_cn_preload(p))
            .map(|pkg| {
                json!({
                    "pkg": pkg,
                    "important": is_important_app(&pkg),
                    "disabled": disabled.contains(&pkg),
                    "doze_whitelisted": doze_wl.contains(&pkg),
                })
            })
            .collect();

        json!({
            "preloads": preloads,
            "system_bloat": system_bloat,
            "user_apps": user_apps,
            "counts": {
                "installed": installed.len(),
                "disabled": disabled.len(),
                "third_party": third_party.len(),
                "preloads_active": preloads_active,
                "bloat_active": bloat_active,
            }
        })
    }

    pub fn set_setting(&self, ns: &str, key: &str, value: &str, snap: Option<&mut Snapshot>, note: &str) -> String {
        let before = self.shell(&["settings", "get", ns, key]);
        let _ = self.shell(&["settings", "put", ns, key, value]);
        if let Some(s) = snap {
            rollback::record_action(
                &self.snap_dir(),
                s,
                "setting",
                &format!("{ns}:{key}"),
                json!({"value": before}),
                json!({"value": value}),
                if note.is_empty() { "setting" } else { note },
            );
        }
        format!("{ns}/{key}: {before} -> {value}")
    }

    pub fn disable_package(&self, pkg: &str, snap: Option<&mut Snapshot>) -> (bool, String) {
        if let Some(reason) = is_protected(pkg) {
            return (false, format!("Пакет {pkg} защищён ({reason})"));
        }
        let (rc, out) = self.shell_rc(&["pm", "disable-user", "--user", "0", pkg]);
        let ok = rc == 0 || out.to_lowercase().contains("disabled");
        if ok {
            if let Some(s) = snap {
                rollback::record_action(
                    &self.snap_dir(), s, "pkg_disable", pkg,
                    json!({"status": "enabled"}), json!({"status": "disabled"}), &format!("Отключён {pkg}"),
                );
            }
        }
        (ok, if out.is_empty() { if ok { "Отключён".into() } else { "Ошибка отключения".into() } } else { out })
    }

    pub fn remove_package(&self, pkg: &str, snap: Option<&mut Snapshot>) -> (bool, String) {
        if let Some(reason) = is_protected(pkg) {
            return (false, format!("Пакет {pkg} защищён ({reason})"));
        }
        let (rc, out) = self.shell_rc(&["pm", "uninstall", "--user", "0", pkg]);
        let ok = rc == 0 && out.to_lowercase().contains("success");
        if ok {
            if let Some(s) = snap {
                rollback::record_action(
                    &self.snap_dir(), s, "pkg_remove", pkg,
                    json!({"status": "enabled"}), json!({"status": "removed"}), &format!("Убран из профиля {pkg}"),
                );
            }
        }
        (ok, if out.is_empty() { if ok { "Убран из профиля".into() } else { "Ошибка удаления".into() } } else { out })
    }

    pub fn restore_package(&self, pkg: &str) -> (bool, String) {
        let _ = self.shell_rc(&["cmd", "package", "install-existing", "--user", "0", pkg]);
        let (rc, out) = self.shell_rc(&["pm", "enable", pkg]);
        let ok = rc == 0 || out.to_lowercase().contains("enabled");
        (ok, if out.is_empty() { if ok { "Восстановлен".into() } else { "Ошибка восстановления".into() } } else { out })
    }

    pub fn enable_notifications_batch(&self, pkgs: &[String], mut snap: Option<&mut Snapshot>) -> usize {
        for pkg in pkgs {
            let _ = self.shell_rc(&["pm", "grant", pkg, "android.permission.POST_NOTIFICATIONS"]);
            let _ = self.shell_rc(&["appops", "set", pkg, "POST_NOTIFICATION", "allow"]);
            let _ = self.shell_rc(&["appops", "set", pkg, "WAKE_LOCK", "allow"]);
            if let Some(s) = snap.as_deref_mut() {
                rollback::record_action(&self.snap_dir(), s, "notify", pkg, json!({"notify":"default"}), json!({"notify":"allow"}), &format!("Включены уведомления для {pkg}"));
            }
        }
        pkgs.len()
    }

    pub fn disable_notifications_batch(&self, pkgs: &[String], mut snap: Option<&mut Snapshot>) -> usize {
        for pkg in pkgs {
            let _ = self.shell_rc(&["appops", "set", pkg, "POST_NOTIFICATION", "ignore"]);
            let _ = self.shell_rc(&["pm", "revoke", pkg, "android.permission.POST_NOTIFICATIONS"]);
            if let Some(s) = snap.as_deref_mut() {
                rollback::record_action(&self.snap_dir(), s, "notify", pkg, json!({"notify":"allow"}), json!({"notify":"ignore"}), &format!("Выключены уведомления для {pkg}"));
            }
        }
        pkgs.len()
    }

    pub fn unrestrict_battery_batch(&self, pkgs: &[String], mut snap: Option<&mut Snapshot>) -> usize {
        for pkg in pkgs {
            let plus = format!("+{pkg}");
            let _ = self.shell_rc(&["dumpsys", "deviceidle", "whitelist", &plus]);
            let _ = self.shell_rc(&["appops", "set", pkg, "RUN_IN_BACKGROUND", "allow"]);
            let _ = self.shell_rc(&["appops", "set", pkg, "RUN_ANY_IN_BACKGROUND", "allow"]);
            let _ = self.shell_rc(&["am", "set-standby-bucket", pkg, "active"]);
            if let Some(s) = snap.as_deref_mut() {
                rollback::record_action(&self.snap_dir(), s, "battery", pkg, json!({"battery":"default"}), json!({"battery":"unrestricted"}), &format!("Сняты ограничения батареи для {pkg}"));
            }
        }
        pkgs.len()
    }

    pub fn apply_tweak(&self, tweak_id: &str, mut snap: Option<&mut Snapshot>) -> Value {
        let mut logs: Vec<String> = Vec::new();
        match tweak_id {
            "disable_apk_verifier" => {
                logs.push(self.set_setting("global", "package_verifier_enable", "0", snap.as_deref_mut(), "Отключение проверки APK"));
                logs.push(self.set_setting("global", "verifier_verify_adb_installs", "0", snap.as_deref_mut(), "Отключение проверки ADB APK"));
                logs.push(self.set_setting("secure", "oplus_app_install_check", "0", snap.as_deref_mut(), "Отключение проверки установки ColorOS"));
                let (_, msg) = self.disable_package("com.oplus.appdetail", snap.as_deref_mut());
                logs.push(format!("com.oplus.appdetail: {msg}"));
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "global_search_dots" => {
                logs.push(self.set_setting("global", "supportIndicatorEntryMenu", "1", snap.as_deref_mut(), "Включение поиска по точкам"));
                let _ = self.shell_rc(&["am", "force-stop", "com.android.launcher"]);
                logs.push("Лаунчер перезапущен.".into());
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "disable_power_breeno" => {
                logs.push(self.set_setting("secure", "speech_assist_power_wakeup", "0", snap.as_deref_mut(), "Отключение Breeno на кнопке питания"));
                logs.push(self.set_setting("global", "power_button_long_press", "1", snap.as_deref_mut(), "Кнопка питания -> меню выключения"));
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "side_swipe_disable_cn_feed" => {
                let (ok, msg) = self.disable_package("com.coloros.assistantscreen", snap.as_deref_mut());
                logs.push(format!("Breeno Feed: {msg}"));
                let _ = self.shell_rc(&["am", "force-stop", "com.android.launcher"]);
                json!({"id": tweak_id, "ok": ok, "logs": logs})
            }
            "side_swipe_google_discover_root" => {
                if !self.has_root() {
                    return json!({"id": tweak_id, "ok": false, "logs": ["Требуется Root (su)."]});
                }
                let target_xml = "/my_region/etc/extension/com.oplus.app-features.xml";
                let tmp_xml = "/data/local/tmp/cg_google_discover_features.xml";
                let (rc, content) = self.su_shell(&format!("cat {target_xml}"));
                if rc != 0 || !content.contains("<extend_features>") {
                    return json!({"id": tweak_id, "ok": false, "logs": [format!("Не удалось прочитать {target_xml}: {content}")]});
                }
                let patched = patch_region_discover_xml(&content);
                let b64 = base64::engine::general_purpose::STANDARD.encode(patched.as_bytes());
                let _ = self.su_shell(&format!("echo '{b64}' | base64 -d > {tmp_xml} && chmod 644 {tmp_xml}"));
                let (rc_m, out_m) = self.su_shell(&format!("mount --bind {tmp_xml} {target_xml}"));
                if rc_m != 0 {
                    return json!({"id": tweak_id, "ok": false, "logs": [format!("Ошибка bind-mount: {out_m}")]});
                }
                let _ = self.shell_rc(&["am", "force-stop", "com.android.launcher"]);
                if let Some(s) = snap.as_deref_mut() {
                    rollback::record_action(&self.snap_dir(), s, "root_mount", target_xml, json!({"mounted":false}), json!({"mounted":true,"source":tmp_xml}), "Bind-mount Google Discover (REGION_NAME=IN)");
                }
                logs.push("Bind-mount применён (REGION_NAME=IN), лаунчер перезапущен.".into());
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "fix_gms_and_aa" => {
                logs.push(self.set_setting("secure", "oplus_gms_enable", "1", snap.as_deref_mut(), "Включение GMS"));
                let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
                let present: Vec<String> = [
                    "com.google.android.gms",
                    "com.google.android.gsf",
                    "com.android.vending",
                    "com.google.android.projection.gearhead",
                ]
                .into_iter()
                .filter(|p| installed.contains(*p))
                .map(|s| s.to_string())
                .collect();
                self.unrestrict_battery_batch(&present, snap.as_deref_mut());
                logs.push(format!("Doze whitelist: {}", if present.is_empty() { "не найдены".into() } else { present.join(", ") }));
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "fix_link_to_windows" => {
                let (_, msg) = self.disable_package("com.oplus.heysynergy", snap.as_deref_mut());
                logs.push(format!("com.oplus.heysynergy: {msg}"));
                let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
                if installed.contains("com.microsoft.appmanager") {
                    let v = vec!["com.microsoft.appmanager".to_string()];
                    self.unrestrict_battery_batch(&v, snap.as_deref_mut());
                    self.enable_notifications_batch(&v, snap.as_deref_mut());
                    logs.push("Microsoft Link to Windows: уведомления и фон включены.".into());
                }
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "fix_nfc_mirpay" => {
                logs.push(self.set_setting("secure", "nfc_payment_foreground", "1", snap.as_deref_mut(), "Приоритет активного платёжного приложения NFC"));
                for p in ["com.finshell.wallet", "com.unionpay.tsmservice"] {
                    let (_, msg) = self.disable_package(p, snap.as_deref_mut());
                    logs.push(format!("{p}: {msg}"));
                }
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "disable_cn_telemetry_ads" => {
                logs.push(self.set_setting("system", "oplus_customize_ad_switch", "0", snap.as_deref_mut(), "Отключение системной рекламы ColorOS"));
                logs.push(self.set_setting("secure", "ad_switch", "0", snap.as_deref_mut(), "Отключение рекламных рекомендаций"));
                for p in ["com.oplus.statistics.rom", "com.oplus.logkit", "com.oplus.crashbox", "com.oplus.commercial"] {
                    let (_, msg) = self.disable_package(p, snap.as_deref_mut());
                    logs.push(format!("{p}: {msg}"));
                }
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "fix_contacts_google_role" => {
                let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
                let mut changed = false;
                if installed.contains("com.google.android.dialer") {
                    let prev = self.shell(&["cmd", "role", "get-role-holders", "android.app.role.DIALER"]);
                    let _ = self.shell_rc(&["cmd", "role", "add-role-holder", "android.app.role.DIALER", "com.google.android.dialer"]);
                    if let Some(s) = snap.as_deref_mut() {
                        rollback::record_action(&self.snap_dir(), s, "role", "android.app.role.DIALER", json!({"holder":prev}), json!({"holder":"com.google.android.dialer"}), "Google Телефон по умолчанию");
                    }
                    logs.push("Google Телефон назначен звонилкой по умолчанию.".into());
                    changed = true;
                }
                if installed.contains("com.google.android.apps.messaging") {
                    let prev = self.shell(&["cmd", "role", "get-role-holders", "android.app.role.SMS"]);
                    let _ = self.shell_rc(&["cmd", "role", "add-role-holder", "android.app.role.SMS", "com.google.android.apps.messaging"]);
                    if let Some(s) = snap.as_deref_mut() {
                        rollback::record_action(&self.snap_dir(), s, "role", "android.app.role.SMS", json!({"holder":prev}), json!({"holder":"com.google.android.apps.messaging"}), "Google Сообщения по умолчанию");
                    }
                    logs.push("Google Сообщения назначены SMS по умолчанию.".into());
                    changed = true;
                }
                if !changed {
                    logs.push("Google Телефон / Сообщения не установлены на устройстве.".into());
                }
                json!({"id": tweak_id, "ok": changed, "logs": logs})
            }
            "fix_global_wearos_watch" => {
                let (_, msg) = self.disable_package("com.heytap.health", snap.as_deref_mut());
                logs.push(format!("HeyTap Health CN: {msg}"));
                let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
                let present: Vec<String> = [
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
                .into_iter()
                .filter(|p| installed.contains(*p))
                .map(|s| s.to_string())
                .collect();
                if !present.is_empty() {
                    self.unrestrict_battery_batch(&present, snap.as_deref_mut());
                    self.enable_notifications_batch(&present, snap.as_deref_mut());
                    logs.push(format!("Doze + уведомления включены для часов: {}", present.join(", ")));
                }
                let _ = self.shell_rc(&["pm", "enable", "com.google.android.gms/com.google.android.gms.wearable.service.WearableService"]);
                let _ = self.shell_rc(&["pm", "enable", "com.google.android.gms/com.google.android.gms.wearable.service.WearableControlService"]);
                if self.has_root() {
                    let _ = self.su_shell("[ \"$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)\" = \"false\" ] && setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true");
                    logs.push("GMS WearableService включён (для полного снятия CN-флагов установите RootPatch).".into());
                }
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "fix_bt_a2dp_wearcheck" => {
                if !self.has_root() {
                    return json!({"id": tweak_id, "ok": false, "logs": ["Для persist.sys.bluetooth.wearcheck_support требуется Root (su)."]});
                }
                let prev = self.shell(&["getprop", "persist.sys.bluetooth.wearcheck_support"]);
                let _ = self.su_shell("setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true");
                let now = self.shell(&["getprop", "persist.sys.bluetooth.wearcheck_support"]);
                if let Some(s) = snap.as_deref_mut() {
                    rollback::record_action(&self.snap_dir(), s, "prop", "persist.sys.bluetooth.wearcheck_support", json!({"value":prev}), json!({"value": if now.is_empty() { "true" } else { &now }}), "Фикс Bluetooth A2DP/HFP wearcheck_support=true");
                }
                logs.push(format!("persist.sys.bluetooth.wearcheck_support: {} → {}", if prev.is_empty() { "(empty)" } else { &prev }, if now.is_empty() { "true" } else { &now }));
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            "fix_external_desktop_safe" => {
                logs.push(self.set_setting("global", "development_override_desktop_experience_features", "0", snap.as_deref_mut(), "Защита лаунчера ColorOS: отключение AOSP Multi-Desk"));
                logs.push(self.set_setting("global", "force_desktop_mode_on_external_displays", "1", snap.as_deref_mut(), "Режим рабочего стола на внешнем дисплее"));
                logs.push(self.set_setting("global", "enable_freeform_support", "1", snap.as_deref_mut(), "Поддержка оконного режима (freeform)"));
                logs.push(self.set_setting("global", "enable_non_resizable_multi_window", "1", snap.as_deref_mut(), "Оконный режим для любых приложений"));
                logs.push(self.set_setting("global", "force_resizable_activities", "1", snap.as_deref_mut(), "Изменение размера окон"));
                logs.push(self.set_setting("secure", "mirror_built_in_display", "0", snap.as_deref_mut(), "Внешний монитор в режиме расширения"));
                if self.has_root() {
                    let _ = self.su_shell("setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true; setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true; command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true");
                    logs.push("Root props Extended Display выставлены с защитой внутреннего экрана.".into());
                }
                json!({"id": tweak_id, "ok": true, "logs": logs})
            }
            _ => json!({"id": tweak_id, "ok": false, "logs": [format!("Неизвестный твик: {tweak_id}")]}),
        }
    }

    pub fn replace_china_apk(&self, apk_path: &Path, cn_pkg: &str, disable_cn: bool, mut snap: Option<&mut Snapshot>) -> Value {
        let mut logs = Vec::new();
        let (global_pkg, size_mb) = match inspect_apk_package(apk_path) {
            Ok(v) => v,
            Err(e) => return json!({"ok": false, "logs": [e]}),
        };
        let fname = apk_path.file_name().and_then(|s| s.to_str()).unwrap_or("app.apk");
        logs.push(format!("APK: {fname} ({global_pkg}, {size_mb} MB)"));

        let installed_before = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
        let was_installed = installed_before.contains(&global_pkg);

        let path_s = apk_path.to_string_lossy().into_owned();
        let (rc, out, err) = self.cmd(&["install", "-r", "-g", "-d", &path_s]).unwrap_or((-1, String::new(), "adb err".into()));
        let combined = format!("{out}\n{err}").trim().to_string();
        if rc != 0 || !combined.to_lowercase().contains("success") {
            logs.push(format!("Ошибка установки APK: {combined}"));
            return json!({"ok": false, "package": global_pkg, "logs": logs});
        }
        logs.push(format!("Установлен {global_pkg}"));

        if !was_installed {
            if let Some(s) = snap.as_deref_mut() {
                rollback::record_action(&self.snap_dir(), s, "pkg_install", &global_pkg, json!({"installed":false}), json!({"installed":true,"apk":fname}), &format!("Установлен Global APK {global_pkg}"));
            }
        }
        if disable_cn && !cn_pkg.is_empty() && cn_pkg != global_pkg {
            if cn_pkg == "com.android.contacts" || cn_pkg == "com.android.mms" {
                logs.push(format!("Китайский пакет {cn_pkg} оставлен активным для безопасности."));
            } else {
                let (_, msg) = self.disable_package(cn_pkg, snap.as_deref_mut());
                logs.push(format!("Отключение CN ({cn_pkg}): {msg}"));
            }
        }
        match global_pkg.as_str() {
            "com.google.android.dialer" => {
                let _ = self.shell_rc(&["cmd", "role", "add-role-holder", "android.app.role.DIALER", &global_pkg]);
                logs.push("Назначен звонилкой по умолчанию.".into());
            }
            "com.google.android.apps.messaging" => {
                let _ = self.shell_rc(&["cmd", "role", "add-role-holder", "android.app.role.SMS", &global_pkg]);
                logs.push("Назначен SMS по умолчанию.".into());
            }
            "com.android.chrome" => {
                let _ = self.shell_rc(&["cmd", "role", "add-role-holder", "android.app.role.BROWSER", &global_pkg]);
                logs.push("Назначен браузером по умолчанию.".into());
            }
            _ => {}
        }
        json!({"ok": true, "package": global_pkg, "logs": logs})
    }

    pub fn replace_china_apk_from_device(&self, dev_path: &str, global_pkg: &str, cn_pkg: &str, disable_cn: bool, mut snap: Option<&mut Snapshot>) -> Value {
        let mut logs = vec![format!("APK на телефоне: {dev_path} ({global_pkg})")];
        let installed_before = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
        let was_installed = installed_before.contains(global_pkg);
        let tmp_apk = "/data/local/tmp/cg_global_inst.apk";
        let install_cmd = format!("cp -f \"{dev_path}\" \"{tmp_apk}\" && pm install -r -g -d \"{tmp_apk}\"; RC=$?; rm -f \"{tmp_apk}\"; exit $RC");
        let (mut rc, mut out) = self.shell_rc(&[&install_cmd]);
        if (rc != 0 || !out.to_lowercase().contains("success"))
            && out.contains("INSTALL_FAILED_CONFLICTING_PROVIDER")
            && !cn_pkg.is_empty()
            && disable_cn
        {
            logs.push(format!("Конфликт провайдера с {cn_pkg} — удаляю CN-версию для user 0 и повторяю..."));
            let _ = self.remove_package(cn_pkg, snap.as_deref_mut());
            (rc, out) = self.shell_rc(&[&install_cmd]);
        }
        if rc != 0 || !out.to_lowercase().contains("success") {
            logs.push(format!("Ошибка установки APK: {out}"));
            return json!({"ok": false, "package": global_pkg, "logs": logs});
        }
        logs.push(format!("Установлен {global_pkg}"));
        if !was_installed {
            if let Some(s) = snap.as_deref_mut() {
                let nm = Path::new(dev_path).file_name().and_then(|x| x.to_str()).unwrap_or(dev_path);
                rollback::record_action(&self.snap_dir(), s, "pkg_install", global_pkg, json!({"installed":false}), json!({"installed":true,"apk":nm}), &format!("Установлен Global APK {global_pkg}"));
            }
        }
        if disable_cn && !cn_pkg.is_empty() && cn_pkg != global_pkg && cn_pkg != "com.android.contacts" && cn_pkg != "com.android.mms" {
            let (_, msg) = self.disable_package(cn_pkg, snap.as_deref_mut());
            logs.push(format!("Отключение CN ({cn_pkg}): {msg}"));
        }
        json!({"ok": true, "package": global_pkg, "logs": logs})
    }

    pub fn install_root_module(&self, zip_path: &Path) -> Value {
        let mut logs = Vec::new();
        if !zip_path.is_file() {
            return json!({"ok": false, "logs": [format!("Файл не найден: {}", zip_path.display())]});
        }
        let fname = zip_path.file_name().and_then(|s| s.to_str()).unwrap_or("module.zip");
        let remote_dl = format!("/sdcard/Download/{fname}");
        let zp = zip_path.to_string_lossy().into_owned();
        let (rc, out, err) = self.cmd(&["push", &zp, &remote_dl]).unwrap_or((-1, String::new(), "push err".into()));
        if rc != 0 {
            return json!({"ok": false, "logs": [format!("Ошибка копирования на телефон: {err} {out}")]});
        }
        logs.push(format!("Файл скопирован в {remote_dl}"));
        if !self.has_root() {
            logs.push("Root не обнаружен — установите ZIP из /sdcard/Download/ вручную.".into());
            return json!({"ok": true, "installed_directly": false, "logs": logs});
        }
        let installers = [
            ("/data/adb/ksud", format!("/data/adb/ksud module install '{remote_dl}'")),
            ("/data/adb/ksu/bin/ksud", format!("/data/adb/ksu/bin/ksud module install '{remote_dl}'")),
            ("/data/adb/apd", format!("/data/adb/apd module install '{remote_dl}'")),
            ("magisk", format!("magisk --install-module '{remote_dl}'")),
        ];
        for (bin, cmd) in installers {
            let check = if bin == "magisk" { "command -v magisk".into() } else { format!("[ -x {bin} ]") };
            let (chk_rc, _) = self.su_shell(&check);
            if chk_rc == 0 {
                let (irc, iout) = self.su_shell(&cmd);
                logs.push(format!("Установщик: {bin}"));
                if !iout.is_empty() {
                    logs.push(iout.clone());
                }
                if irc == 0 && fname.contains("ColorOS-Globalizer") {
                    let mod_id = if fname.contains("GlobalApps") { "coloros_global_apks_overlay" } else { "coloros_globalizer_patch" };
                    let _ = self.su_shell(&format!(
                        "if [ -f /data/adb/modules_update/{mod_id}/apply.sh ]; then sh /data/adb/modules_update/{mod_id}/apply.sh; \
                         elif [ -f /data/adb/modules/{mod_id}/apply.sh ]; then sh /data/adb/modules/{mod_id}/apply.sh; fi"
                    ));
                    let _ = self.shell_rc(&["am", "force-stop", "com.android.launcher"]);
                    logs.push("apply.sh выполнен на лету + лаунчер перезапущен.".into());
                }
                return json!({"ok": irc == 0, "installed_directly": true, "logs": logs});
            }
        }
        logs.push("CLI-установщик KSU/Magisk не найден — установите ZIP из /sdcard/Download/.".into());
        json!({"ok": true, "installed_directly": false, "logs": logs})
    }

    pub fn uninstall_root_module(&self, module_id: &str) -> Value {
        if !self.has_root() {
            return json!({"ok": false, "logs": ["Требуется Root (su) для удаления модуля."]});
        }
        let safe = sanitize_id(module_id);
        if safe.is_empty() {
            return json!({"ok": false, "logs": ["Неверный ID модуля"]});
        }
        let (rc, out) = self.su_shell(&uninstall_module_cmd(&safe));
        let mut logs = vec![format!("Модуль {safe} удалён / помечен на удаление.")];
        if !out.is_empty() {
            logs.push(out.chars().take(300).collect());
        }
        json!({"ok": rc == 0 || out.contains("REMOVED_OK"), "logs": logs})
    }

    pub fn install_bundled_file(&self, filename: &str, snap: Option<&mut Snapshot>) -> Value {
        let Some(path) = ensure_bundled_file(&self.bundled_dir(), filename) else {
            return json!({"ok": false, "logs": [format!("Файл {filename} не найден локально и не удалось скачать с GitHub Releases")]});
        };
        if path.extension().and_then(|s| s.to_str()).map(|s| s.eq_ignore_ascii_case("zip")).unwrap_or(false) {
            return self.install_root_module(&path);
        }
        let mut res = self.replace_china_apk(&path, "", false, snap);
        if res.get("ok").and_then(|v| v.as_bool()).unwrap_or(false)
            && res.get("package").and_then(|v| v.as_str()) == Some("dev.dunno.emula")
        {
            if self.has_root() {
                let _ = self.su_shell(EMULA_POST_INSTALL_CMD);
            } else {
                let _ = self.shell_rc(&[EMULA_POST_INSTALL_CMD]);
            }
            if let Some(arr) = res.get_mut("logs").and_then(|v| v.as_array_mut()) {
                arr.push(json!("✓ Emula настроена автоматически: выданы WRITE_SECURE_SETTINGS, POST_NOTIFICATIONS, BLUETOOTH_CONNECT и добавлена в Doze whitelist."));
            }
        }
        res
    }

    pub fn uninstall_bundled_file(&self, filename: &str) -> Value {
        let safe = Path::new(filename).file_name().and_then(|s| s.to_str()).unwrap_or(filename);
        let Some((kind, ident)) = bundled_target(safe) else {
            return json!({"ok": false, "logs": [format!("Неизвестный пакет/модуль для {safe}")]});
        };
        if kind == "zip" {
            return self.uninstall_root_module(ident);
        }
        let (mut rc, mut out) = self.shell_rc(&["pm", "uninstall", ident]);
        if rc != 0 {
            (rc, out) = self.shell_rc(&["pm", "uninstall", "--user", "0", ident]);
        }
        let ok = rc == 0 || out.to_lowercase().contains("success");
        json!({"ok": ok, "logs": [format!("Удаление {safe} ({ident}): {}", if out.is_empty() { if ok { "OK" } else { "Ошибка" } } else { &out })]})
    }

    pub fn install_remote_update(&self, url: &str, filename: &str, kind: &str, target: &str) -> Value {
        if !url.starts_with("https://") {
            return json!({"ok": false, "logs": ["Некорректный URL обновления"]});
        }
        let safe = Path::new(if filename.is_empty() {
            if kind == "zip" { "update.zip" } else { "update.apk" }
        } else {
            filename
        })
        .file_name()
        .and_then(|s| s.to_str())
        .unwrap_or("update.bin");
        let tmp = env::temp_dir().join(format!("cg_upd_{safe}"));
        let mut logs = vec![format!("Скачиваю {safe} с {url}...")];
        if let Err(e) = http_download_to_path(url, &tmp, 120) {
            logs.push(format!("Ошибка скачивания: {e}"));
            return json!({"ok": false, "logs": logs});
        }
        if !safe.starts_with("ColorOS-Globalizer-") {
            let _ = fs::create_dir_all(self.bundled_dir());
            let _ = fs::copy(&tmp, self.bundled_dir().join(safe));
        }
        let mut res = if kind == "zip" {
            self.install_root_module(&tmp)
        } else {
            let mut r = self.replace_china_apk(&tmp, "", false, None);
            if r.get("ok").and_then(|v| v.as_bool()).unwrap_or(false)
                && (target == "dev.dunno.emula" || r.get("package").and_then(|v| v.as_str()) == Some("dev.dunno.emula"))
            {
                if self.has_root() {
                    let _ = self.su_shell(EMULA_POST_INSTALL_CMD);
                } else {
                    let _ = self.shell_rc(&[EMULA_POST_INSTALL_CMD]);
                }
                if let Some(arr) = r.get_mut("logs").and_then(|v| v.as_array_mut()) {
                    arr.push(json!("✓ Emula настроена: WRITE_SECURE_SETTINGS, уведомления и Doze whitelist."));
                }
            }
            r
        };
        let _ = fs::remove_file(&tmp);
        if let Some(arr) = res.get_mut("logs").and_then(|v| v.as_array_mut()) {
            let mut merged: Vec<Value> = logs.into_iter().map(Value::String).collect();
            merged.extend(arr.drain(..));
            *arr = merged;
        }
        res
    }

    pub fn reboot_device(&self, mode: &str) -> Value {
        match mode {
            "soft" => {
                if !self.has_root() {
                    return json!({"ok": false, "logs": ["Для мягкой перезагрузки (Soft Reboot) требуется Root (su)."]});
                }
                let _ = self.su_shell(SAFE_SOFT_REBOOT_CMD);
                json!({"ok": true, "logs": ["⚡ Выполняется безопасная мягкая перезагрузка (ksud soft-reboot с сохранением Zygisk Next + зачисткой дублей демонов)..."]})
            }
            "userspace" => {
                if self.has_root() {
                    let _ = self.su_shell("svc power reboot userspace || setprop ctl.restart zygote");
                } else {
                    let _ = self.shell_rc(&["svc", "power", "reboot", "userspace"]);
                }
                json!({"ok": true, "logs": ["Выполняется перезагрузка Userspace..."]})
            }
            _ => {
                let _ = self.cmd(&["reboot"]);
                json!({"ok": true, "logs": ["🔁 Выполняется полная перезагрузка смартфона..."]})
            }
        }
    }

    pub fn prepare_bootloader_unlock(&self, mut snap: Option<&mut Snapshot>) -> Value {
        let mut logs = Vec::new();
        let mut restored = 0usize;
        for (pkg, title) in UNLOCK_ACCOUNT_SERVICES {
            if *pkg == "com.coloros.deeptesting" {
                continue;
            }
            let (ok, msg) = self.restore_package(pkg);
            if ok {
                restored += 1;
            }
            logs.push(format!("[Сервис] {title} ({pkg}): {}", if ok { "Активен" } else { &msg }));
        }
        if let Some(dt) = ensure_bundled_file(&self.bundled_dir(), "DeepTesting.apk") {
            let r = self.replace_china_apk(&dt, "", false, snap.as_deref_mut());
            if let Some(arr) = r.get("logs").and_then(|v| v.as_array()) {
                for l in arr {
                    if let Some(s) = l.as_str() {
                        logs.push(s.to_string());
                    }
                }
            }
        }
        let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
        let present: Vec<String> = ["com.coloros.deeptesting", "com.oplus.account", "com.heytap.vip", "com.heytap.mcs"]
            .into_iter()
            .filter(|p| installed.contains(*p))
            .map(|s| s.to_string())
            .collect();
        if !present.is_empty() {
            self.enable_notifications_batch(&present, snap.as_deref_mut());
            self.unrestrict_battery_batch(&present, snap.as_deref_mut());
        }
        logs.push("Подготовка к разблокировке загрузчика завершена!".into());
        json!({"ok": true, "restored": restored, "logs": logs})
    }

    pub fn rollback_snapshot(&self, snap_id: &str) -> Value {
        let snap = match rollback::load_snapshot(&self.snap_dir(), snap_id) {
            Ok(s) => s,
            Err(e) => return json!({"ok": false, "error": e, "logs": [e]}),
        };
        let mut logs = Vec::new();
        let mut reverted = 0usize;
        for act in snap.actions.iter().rev() {
            match act.kind.as_str() {
                "pkg_disable" | "pkg_remove" => {
                    let (ok, msg) = self.restore_package(&act.target);
                    logs.push(format!("[Восстановление пакета] {}: {}", act.target, if ok { "OK" } else { &msg }));
                    reverted += 1;
                }
                "pkg_install" => {
                    let (_, out) = self.shell_rc(&["pm", "uninstall", "--user", "0", &act.target]);
                    logs.push(format!("[Удаление APK] {}: {}", act.target, if out.is_empty() { "OK" } else { &out }));
                    reverted += 1;
                }
                "setting" => {
                    if let Some((ns, key)) = act.target.split_once(':') {
                        let old = act.before.get("value").and_then(|v| v.as_str()).unwrap_or("null");
                        if old.is_empty() || old == "null" {
                            let _ = self.shell_rc(&["settings", "delete", ns, key]);
                            logs.push(format!("[Настройка] удалена {ns}/{key}"));
                        } else {
                            let _ = self.shell_rc(&["settings", "put", ns, key, old]);
                            logs.push(format!("[Настройка] {ns}/{key} <- {old}"));
                        }
                        reverted += 1;
                    }
                }
                "notify" => {
                    let _ = self.shell_rc(&["appops", "set", &act.target, "POST_NOTIFICATION", "default"]);
                    logs.push(format!("[Уведомления] {} -> default", act.target));
                    reverted += 1;
                }
                "battery" => {
                    let minus = format!("-{}", act.target);
                    let _ = self.shell_rc(&["dumpsys", "deviceidle", "whitelist", &minus]);
                    let _ = self.shell_rc(&["appops", "set", &act.target, "RUN_IN_BACKGROUND", "default"]);
                    let _ = self.shell_rc(&["appops", "set", &act.target, "RUN_ANY_IN_BACKGROUND", "default"]);
                    logs.push(format!("[Батарея] {} -> default", act.target));
                    reverted += 1;
                }
                "role" => {
                    if let Some(h) = act.before.get("holder").and_then(|v| v.as_str()).map(|s| s.trim()).filter(|s| !s.is_empty()) {
                        let first = h.lines().next().unwrap_or(h).trim();
                        let _ = self.shell_rc(&["cmd", "role", "add-role-holder", &act.target, first]);
                        logs.push(format!("[Роль] {} <- {first}", act.target));
                    }
                    reverted += 1;
                }
                "root_mount" => {
                    let (rc, out) = self.su_shell(&format!("umount {}", act.target));
                    let _ = self.shell_rc(&["am", "force-stop", "com.android.launcher"]);
                    logs.push(format!("[Root mount] umount {}: {}", act.target, if rc == 0 { "OK" } else { &out }));
                    reverted += 1;
                }
                _ => {}
            }
        }
        json!({"ok": true, "snap_id": snap_id, "reverted": reverted, "logs": logs})
    }

    pub fn pull_global_apks_from_device(&self) -> Value {
        let _ = fs::create_dir_all(self.apk_cache_dir());
        let installed = Self::parse_pkg_list(&self.shell(&["pm", "list", "packages", "--user", "0"]));
        let mut pulled = Vec::new();
        let mut logs = Vec::new();
        for pair in catalog::china_to_global_pairs() {
            if pair.global_pkg.is_empty() || !installed.contains(&pair.global_pkg) {
                continue;
            }
            let raw = self.shell(&["pm", "path", &pair.global_pkg]);
            let base = raw
                .lines()
                .find(|l| l.contains("base.apk"))
                .or_else(|| raw.lines().next())
                .and_then(|l| l.split_once(':').map(|(_, p)| p.trim().to_string()))
                .unwrap_or_default();
            if base.is_empty() {
                continue;
            }
            let dest = self.apk_cache_dir().join(format!("{}.apk", pair.global_pkg));
            let dst_s = dest.to_string_lossy().into_owned();
            if let Ok((0, _, _)) = self.cmd(&["pull", &base, &dst_s]) {
                let sz = (fs::metadata(&dest).map(|m| m.len()).unwrap_or(0) as f64 / (1024.0 * 1024.0) * 100.0).round() / 100.0;
                pulled.push(json!({"pkg": pair.global_pkg, "name": format!("{}.apk", pair.global_pkg), "size_mb": sz}));
                logs.push(format!("Сохранён Global APK: {}", pair.global_pkg));
            }
        }
        if pulled.is_empty() {
            logs.push("На устройстве не найдено установленных Global-пакетов из каталога.".into());
        }
        json!({"ok": true, "pulled": pulled, "logs": logs})
    }

    pub fn inspect_live_status(&self) -> LiveStatusReport {
        let base_raw = self.shell(&[BASE_PROBE_SCRIPT]);
        let root_raw = if self.has_root() {
            self.su_shell(ROOT_PROBE_SCRIPT).1
        } else {
            String::new()
        };
        parse_live_probe(&base_raw, &root_raw)
    }

    pub fn check_updates(&self) -> Value {
        let mut apk_vers: HashMap<String, (String, i32)> = HashMap::new();
        let mut mod_vers: HashMap<String, (String, i32)> = HashMap::new();
        if self.serial.is_some() {
            let mut pkgs: BTreeSet<&str> = BUNDLED_TARGETS
                .iter()
                .filter(|(_, k, _, _)| *k == "apk")
                .map(|(_, _, t, _)| *t)
                .collect();
            pkgs.insert("com.kostubet.globalizer");
            let script = pkgs
                .into_iter()
                .map(|p| {
                    format!(
                        "OUT=$(dumpsys package \"{p}\" 2>/dev/null | grep -m2 -E 'versionCode=|versionName=' | tr '\\n' ' '); [ -n \"$OUT\" ] && echo \"APK|{p}|$OUT\""
                    )
                })
                .collect::<Vec<_>>()
                .join("; ");
            let raw = self.shell(&[&script]);
            for line in raw.lines() {
                if let Some(rest) = line.trim().strip_prefix("APK|") {
                    if let Some((pkg, blob)) = rest.split_once('|') {
                        let vc = blob
                            .split_whitespace()
                            .find_map(|tok| tok.strip_prefix("versionCode="))
                            .and_then(|s| s.parse::<i32>().ok())
                            .unwrap_or(0);
                        let vn = blob
                            .split_whitespace()
                            .find_map(|tok| tok.strip_prefix("versionName="))
                            .unwrap_or("")
                            .to_string();
                        if vc > 0 || !vn.is_empty() {
                            apk_vers.insert(pkg.trim().to_string(), (vn, vc));
                        }
                    }
                }
            }
            if self.has_root() {
                let (_, m_out) = self.su_shell(READ_MODULES_VERSIONS_CMD);
                mod_vers = parse_modules_versions_output(&m_out);
            }
        }
        let local_manifest = self.base_dir.join("docs/updates.json");
        let res = updater::check_updates_with_versions(Some(&local_manifest), None, None, &apk_vers, &mod_vers);
        serde_json::to_value(res).unwrap_or_else(|_| json!({"ok": false}))
    }
}
