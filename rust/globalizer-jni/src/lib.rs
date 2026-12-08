use std::collections::HashMap;
use std::path::Path;

use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring};
use jni::JNIEnv;

use globalizer_core::{catalog, http_dl, probe, root_module, scripts, updater};

fn jstr_to_string(env: &mut JNIEnv, s: JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(&s).map(|js| js.into()).unwrap_or_default()
}

fn string_to_jstr(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .map(|js| js.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeEngineInfo(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let info = format!(
        "Rust Core v{} ({}-{})",
        catalog::APP_VERSION_NAME,
        std::env::consts::ARCH,
        std::env::consts::OS
    );
    string_to_jstr(&mut env, &info)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeSafeSoftRebootCmd(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    string_to_jstr(&mut env, scripts::SAFE_SOFT_REBOOT_CMD)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeEmulaPostInstallCmd(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    string_to_jstr(&mut env, scripts::EMULA_POST_INSTALL_CMD)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeReadModulesVersionsCmd(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    string_to_jstr(&mut env, scripts::READ_MODULES_VERSIONS_CMD)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeBaseProbeScript(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    string_to_jstr(&mut env, probe::BASE_PROBE_SCRIPT)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeRootProbeScript(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    string_to_jstr(&mut env, probe::ROOT_PROBE_SCRIPT)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeUninstallModuleCmd(
    mut env: JNIEnv,
    _class: JClass,
    module_id: JString,
) -> jstring {
    let mid = jstr_to_string(&mut env, module_id);
    let cmd = scripts::uninstall_module_cmd(&mid);
    string_to_jstr(&mut env, &cmd)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeBuildRootPatchZip(
    mut env: JNIEnv,
    _class: JClass,
    out_path: JString,
    include_gms: jboolean,
    include_wearos: jboolean,
    include_discover: jboolean,
    include_global_doze: jboolean,
    include_global_features: jboolean,
    include_desktop: jboolean,
    include_carrier: jboolean,
    override_doze_xml_path: JString,
) -> jstring {
    let out = jstr_to_string(&mut env, out_path);
    let doze_override_str = jstr_to_string(&mut env, override_doze_xml_path);
    let opts = root_module::RootPatchOptions {
        include_gms: include_gms != 0,
        include_wearos: include_wearos != 0,
        include_discover: include_discover != 0,
        include_global_doze: include_global_doze != 0,
        include_global_features: include_global_features != 0,
        include_desktop: include_desktop != 0,
        include_carrier: include_carrier != 0,
    };
    let doze_override_xml = if doze_override_str.trim().is_empty() {
        None
    } else {
        std::fs::read_to_string(doze_override_str.trim()).ok()
    };
    let res = match root_module::build_global_root_module(
        Path::new(&out),
        &opts,
        doze_override_xml.as_deref(),
    ) {
        Ok(_) => "OK".to_string(),
        Err(e) => format!("ERR:{e}"),
    };
    string_to_jstr(&mut env, &res)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeBuildOverlayZip(
    mut env: JNIEnv,
    _class: JClass,
    out_path: JString,
    items_json: JString,
    local_apks_dir: JString,
) -> jstring {
    let out = jstr_to_string(&mut env, out_path);
    let raw_items = jstr_to_string(&mut env, items_json);
    let local_dir_str = jstr_to_string(&mut env, local_apks_dir);

    let items: Vec<root_module::GlobalPackItem> = match serde_json::from_str(&raw_items) {
        Ok(v) => v,
        Err(e) => {
            let msg = format!("ERR:JSON parse items: {e}");
            return string_to_jstr(&mut env, &msg);
        }
    };
    let local_dir = if local_dir_str.trim().is_empty() {
        None
    } else {
        Some(Path::new(local_dir_str.trim()))
    };
    let res = match root_module::build_global_apps_overlay_module(Path::new(&out), &items, local_dir)
    {
        Ok(_) => "OK".to_string(),
        Err(e) => format!("ERR:{e}"),
    };
    string_to_jstr(&mut env, &res)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeParseLiveProbeJson(
    mut env: JNIEnv,
    _class: JClass,
    base_raw: JString,
    root_raw: JString,
) -> jstring {
    let base = jstr_to_string(&mut env, base_raw);
    let root = jstr_to_string(&mut env, root_raw);
    let rep = probe::parse_live_probe(&base, &root);
    let json = serde_json::to_string(&rep).unwrap_or_else(|_| "{}".to_string());
    string_to_jstr(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeCheckUpdatesJson(
    mut env: JNIEnv,
    _class: JClass,
    local_app_ver: JString,
    local_app_code: jint,
    apk_vers_json: JString,
    mods_raw: JString,
) -> jstring {
    let local_ver = jstr_to_string(&mut env, local_app_ver);
    let apk_json = jstr_to_string(&mut env, apk_vers_json);
    let mods_out = jstr_to_string(&mut env, mods_raw);

    let apk_vers: HashMap<String, (String, i32)> =
        serde_json::from_str(&apk_json).unwrap_or_default();
    let mod_vers = updater::parse_modules_versions_output(&mods_out);

    let res = updater::check_updates_with_versions(
        None,
        if local_ver.is_empty() {
            None
        } else {
            Some(local_ver.as_str())
        },
        if local_app_code > 0 {
            Some(local_app_code)
        } else {
            None
        },
        &apk_vers,
        &mod_vers,
    );
    let json = serde_json::to_string(&res)
        .unwrap_or_else(|e| format!("{{\"ok\":false,\"error\":\"serialize: {e}\"}}"));
    string_to_jstr(&mut env, &json)
}

#[no_mangle]
pub extern "system" fn Java_com_coloros_globalizer_RustBridge_nativeDownloadFile(
    mut env: JNIEnv,
    _class: JClass,
    url: JString,
    dest_path: JString,
    timeout_secs: jint,
) -> jstring {
    let u = jstr_to_string(&mut env, url);
    let dest = jstr_to_string(&mut env, dest_path);
    let t = if timeout_secs > 0 {
        timeout_secs as u64
    } else {
        120
    };
    let res = match http_dl::http_download_to_path(&u, Path::new(&dest), t) {
        Ok(bytes) => format!("OK:{bytes}"),
        Err(e) => format!("ERR:{e}"),
    };
    string_to_jstr(&mut env, &res)
}
