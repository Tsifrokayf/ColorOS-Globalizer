use serde::Serialize;
use std::collections::{BTreeMap, BTreeSet, HashMap};

use crate::catalog::{BUNDLED_TARGETS, UNLOCK_ACCOUNT_SERVICES};

pub const BASE_PROBE_SCRIPT: &str = "\
echo \"PV=$(settings get global package_verifier_enable 2>/dev/null)\"; \
echo \"OIC=$(settings get secure oplus_app_install_check 2>/dev/null)\"; \
echo \"DOTS=$(settings get global supportIndicatorEntryMenu 2>/dev/null)\"; \
echo \"BRN=$(settings get secure speech_assist_power_wakeup 2>/dev/null)\"; \
echo \"GMS=$(settings get secure oplus_gms_enable 2>/dev/null)\"; \
echo \"NFC=$(settings get secure nfc_payment_foreground 2>/dev/null)\"; \
echo \"AD1=$(settings get system oplus_customize_ad_switch 2>/dev/null)\"; \
echo \"AD2=$(settings get secure ad_switch 2>/dev/null)\"; \
echo \"DIALER=$(cmd role get-role-holders android.app.role.DIALER 2>/dev/null | tr '\\n' ' ')\"; \
echo \"SMS=$(cmd role get-role-holders android.app.role.SMS 2>/dev/null | tr '\\n' ' ')\"; \
echo \"P_GMS=$(getprop persist.sys.oplus.gservicesRestricted 2>/dev/null)\"; \
echo \"P_DESK=$(getprop persist.wm.debug.enforce_display_extended_mode 2>/dev/null)\"; \
echo \"P_DESK_RES=$(getprop persist.wm.debug.desktop_mode_enforce_device_restrictions 2>/dev/null)\"; \
echo \"DEV_DESK=$(settings get global development_override_desktop_experience_features 2>/dev/null)\"; \
echo \"EXT_DESK=$(settings get global force_desktop_mode_on_external_displays 2>/dev/null)\"; \
echo \"MIRROR=$(settings get secure mirror_built_in_display 2>/dev/null)\"; \
echo \"P_VOLTE=$(getprop persist.dbg.ims_volte_enable 2>/dev/null)\"; \
echo \"P_WEAR=$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)\"; \
echo \"FEAT_CN=$(pm list features 2>/dev/null | grep -E 'cn\\.google\\.services|services_updater' | tr '\\n' ',')\"; \
echo \"---ENABLED---\"; pm list packages -e --user 0 2>/dev/null; \
echo \"---DISABLED---\"; pm list packages -d --user 0 2>/dev/null; \
echo \"---DOZE---\"; dumpsys deviceidle whitelist 2>/dev/null";

pub const ROOT_PROBE_SCRIPT: &str = "\
cat /proc/1/mounts 2>/dev/null | grep -E 'oplus|my_region|my_stock|my_product|product|system_ext' || true; \
echo '---REG---'; grep -E 'REGION_NAME|enable_non_primary_sa_switch' /my_region/etc/extension/com.oplus.app-features.xml 2>/dev/null || true; \
echo '---GMSXML---'; cat /my_product/etc/permissions/oplus_google_cn_gms_features.xml 2>/dev/null || true; \
echo '---MODS---'; \
for d in /data/adb/modules/* /data/adb/modules_update/*; do \
  [ -d \"$d\" ] && [ ! -f \"$d/remove\" ] && [ ! -f \"$d/disable\" ] && basename \"$d\"; \
done 2>/dev/null || true";

#[derive(Debug, Clone, Serialize)]
pub struct TweakLiveStatus {
    pub applied: bool,
    pub detail: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct RootPatchLiveStatus {
    pub module_installed: bool,
    pub overlay_installed: bool,
    pub gms: bool,
    pub wearos: bool,
    pub wearos_reboot_needed: bool,
    pub discover: bool,
    pub global_doze: bool,
    pub global_features: bool,
    pub desktop: bool,
    pub carrier: bool,
}

#[derive(Debug, Clone, Serialize)]
pub struct LiveStatusReport {
    pub tweaks: BTreeMap<String, TweakLiveStatus>,
    pub root_patch: RootPatchLiveStatus,
    pub bundled_status: BTreeMap<String, bool>,
    pub active_modules: Vec<String>,
    pub installed_pkgs: Vec<String>,
    pub disabled_pkgs: Vec<String>,
    pub doze_whitelist: Vec<String>,
    pub mounted_text: String,
    pub unlock_status: BTreeMap<String, String>,
}

pub fn parse_live_probe(base_raw: &str, root_raw: &str) -> LiveStatusReport {
    let mut kv: HashMap<String, String> = HashMap::new();
    let mut enabled: BTreeSet<String> = BTreeSet::new();
    let mut disabled: BTreeSet<String> = BTreeSet::new();
    let mut doze_wl: BTreeSet<String> = BTreeSet::new();

    let mut sec = "kv";
    for line in base_raw.lines() {
        let s = line.trim();
        match s {
            "---ENABLED---" => {
                sec = "en";
                continue;
            }
            "---DISABLED---" => {
                sec = "dis";
                continue;
            }
            "---DOZE---" => {
                sec = "doze";
                continue;
            }
            _ => {}
        }
        match sec {
            "kv" => {
                if let Some((k, v)) = s.split_once('=') {
                    kv.insert(k.to_string(), v.trim().to_string());
                }
            }
            "en" => {
                if let Some(pkg) = s.strip_prefix("package:") {
                    enabled.insert(pkg.trim().to_string());
                }
            }
            "dis" => {
                if let Some(pkg) = s.strip_prefix("package:") {
                    disabled.insert(pkg.trim().to_string());
                }
            }
            "doze" => {
                let parts: Vec<&str> = s.split(',').collect();
                if parts.len() >= 2 {
                    doze_wl.insert(parts[1].trim().to_string());
                }
            }
            _ => {}
        }
    }

    let mut mounts_txt = String::new();
    let mut reg_xml = String::new();
    let mut gms_xml = String::new();
    let mut active_mods: BTreeSet<String> = BTreeSet::new();

    if let Some((m, rest)) = root_raw.split_once("---REG---") {
        mounts_txt = m.to_string();
        if let Some((rx, rest2)) = rest.split_once("---GMSXML---") {
            reg_xml = rx.to_string();
            if let Some((gx, mods_txt)) = rest2.split_once("---MODS---") {
                gms_xml = gx.to_string();
                for l in mods_txt.lines() {
                    let t = l.trim();
                    if !t.is_empty() {
                        active_mods.insert(t.to_string());
                    }
                }
            }
        }
    }

    let get = |k: &str| kv.get(k).map(|s| s.as_str()).unwrap_or("");
    let is_off = |pkg: &str| disabled.contains(pkg) || !enabled.contains(pkg);
    let discover_active = reg_xml.contains("String:IN") || mounts_txt.contains("com.oplus.app-features.xml");

    let mut tweaks: BTreeMap<String, TweakLiveStatus> = BTreeMap::new();
    let mut ins = |id: &str, applied: bool, detail: String| {
        tweaks.insert(id.to_string(), TweakLiveStatus { applied, detail });
    };

    ins(
        "disable_apk_verifier",
        get("PV") == "0" && get("OIC") == "0" && is_off("com.oplus.appdetail"),
        format!(
            "verifier={}, check={}, appdetail={}",
            if get("PV").is_empty() { "?" } else { get("PV") },
            if get("OIC").is_empty() { "?" } else { get("OIC") },
            if is_off("com.oplus.appdetail") { "выкл" } else { "вкл" }
        ),
    );
    ins(
        "global_search_dots",
        get("DOTS") == "1",
        format!("supportIndicatorEntryMenu={}", if get("DOTS").is_empty() { "?" } else { get("DOTS") }),
    );
    ins(
        "disable_power_breeno",
        get("BRN") == "0",
        format!("speech_assist_power_wakeup={}", if get("BRN").is_empty() { "?" } else { get("BRN") }),
    );
    ins(
        "side_swipe_disable_cn_feed",
        is_off("com.coloros.assistantscreen"),
        if is_off("com.coloros.assistantscreen") { "Breeno Feed отключён".into() } else { "Breeno Feed активен".into() },
    );
    ins(
        "side_swipe_google_discover_root",
        discover_active,
        if discover_active { "REGION_NAME=IN активен".into() } else { "Не активно".into() },
    );
    ins(
        "fix_gms_and_aa",
        get("GMS") == "1" && doze_wl.contains("com.google.android.gms"),
        format!(
            "GMS={}, Doze={}",
            if get("GMS").is_empty() { "?" } else { get("GMS") },
            if doze_wl.contains("com.google.android.gms") { "OK" } else { "нет" }
        ),
    );
    ins(
        "fix_link_to_windows",
        is_off("com.oplus.heysynergy"),
        if is_off("com.oplus.heysynergy") { "HeySynergy отключён".into() } else { "HeySynergy активен".into() },
    );
    ins(
        "fix_nfc_mirpay",
        get("NFC") == "1" && is_off("com.finshell.wallet"),
        format!(
            "nfc_fg={}, FinShell={}",
            if get("NFC").is_empty() { "?" } else { get("NFC") },
            if is_off("com.finshell.wallet") { "выкл" } else { "вкл" }
        ),
    );
    ins(
        "disable_cn_telemetry_ads",
        get("AD1") == "0" && is_off("com.oplus.statistics.rom"),
        format!(
            "ad_switch={}, telemetry={}",
            if get("AD1").is_empty() { "?" } else { get("AD1") },
            if is_off("com.oplus.statistics.rom") { "выкл" } else { "вкл" }
        ),
    );
    ins(
        "fix_contacts_google_role",
        get("DIALER").contains("com.google.android.dialer") || get("SMS").contains("com.google.android.apps.messaging"),
        format!(
            "DIALER={}, SMS={}",
            if get("DIALER").is_empty() { "-" } else { get("DIALER") },
            if get("SMS").is_empty() { "-" } else { get("SMS") }
        ),
    );
    ins(
        "fix_global_wearos_watch",
        is_off("com.heytap.health") && doze_wl.contains("com.google.android.gms"),
        format!(
            "HeyTapHealthCN={}, cn_feat={}",
            if is_off("com.heytap.health") { "выкл" } else { "вкл" },
            if get("FEAT_CN").is_empty() { "нет" } else { get("FEAT_CN") }
        ),
    );
    ins(
        "fix_bt_a2dp_wearcheck",
        get("P_WEAR") != "false",
        format!(
            "wearcheck_support={}",
            if get("P_WEAR").is_empty() { "true (default)" } else { get("P_WEAR") }
        ),
    );
    ins(
        "fix_external_desktop_safe",
        get("EXT_DESK") == "1" && get("MIRROR") == "0" && get("DEV_DESK") != "1",
        format!(
            "ext={}, mirror={}, internal_override={}",
            if get("EXT_DESK").is_empty() { "?" } else { get("EXT_DESK") },
            if get("MIRROR").is_empty() { "?" } else { get("MIRROR") },
            if get("DEV_DESK").is_empty() { "0" } else { get("DEV_DESK") }
        ),
    );

    let gms_xml_clean = !gms_xml.trim().is_empty()
        && !gms_xml.contains("services_updater")
        && !gms_xml.contains("cn.google.services");
    let wearos_clean = gms_xml_clean || get("FEAT_CN").trim().is_empty();
    let root_patch = RootPatchLiveStatus {
        module_installed: active_mods.contains("coloros_globalizer_patch"),
        overlay_installed: active_mods.contains("coloros_global_apks_overlay"),
        gms: get("P_GMS") == "0" || mounts_txt.contains("oplus_google_cn_gms_features.xml"),
        wearos: wearos_clean,
        wearos_reboot_needed: wearos_clean && !get("FEAT_CN").trim().is_empty(),
        discover: discover_active,
        global_doze: mounts_txt.contains("sys_deviceidle_whitelist.xml"),
        global_features: reg_xml.contains("enable_non_primary_sa_switch"),
        desktop: get("P_DESK") == "true",
        carrier: get("P_VOLTE") == "1",
    };

    let mut bundled_status = BTreeMap::new();
    for (fname, kind, ident, _) in BUNDLED_TARGETS {
        let installed = if *kind == "zip" {
            active_mods.contains(*ident)
        } else {
            enabled.contains(*ident)
        };
        bundled_status.insert((*fname).to_string(), installed);
    }

    let mut unlock_status = BTreeMap::new();
    for (pkg, _) in UNLOCK_ACCOUNT_SERVICES {
        let st = if enabled.contains(*pkg) {
            "enabled"
        } else if disabled.contains(*pkg) {
            "disabled"
        } else {
            "missing"
        };
        unlock_status.insert((*pkg).to_string(), st.to_string());
    }

    LiveStatusReport {
        tweaks,
        root_patch,
        bundled_status,
        active_modules: active_mods.into_iter().collect(),
        installed_pkgs: enabled.into_iter().collect(),
        disabled_pkgs: disabled.into_iter().collect(),
        doze_whitelist: doze_wl.into_iter().collect(),
        mounted_text: mounts_txt,
        unlock_status,
    }
}
