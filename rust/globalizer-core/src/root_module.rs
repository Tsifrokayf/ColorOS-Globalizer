use serde::{Deserialize, Serialize};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

use crate::catalog::{
    china_to_global_pairs, manifest_package_id, GITHUB_BUNDLED_MIRRORS, GITHUB_GLOBAL_APKS_MIRROR,
    ROOT_PATCH_VERSION, ROOT_PATCH_VERSION_CODE,
};
use crate::http_dl::http_download_to_path;

pub const XML_GMS_FEATURES: &str = r#"<?xml version="1.0" encoding="utf-8"?>
<permissions>
    <feature name="com.google.android.feature.GOOGLE_BUILD" />
    <feature name="com.google.android.feature.GOOGLE_EXPERIENCE" />
    <feature name="com.google.android.feature.EXCHANGE_6_2" />
    <feature name="com.google.android.paid.chrome" />
    <feature name="com.google.android.paid.gms" />
    <feature name="com.google.android.feature.TURBO_PRELOAD" />
    <feature name="com.google.android.feature.WELLBEING" />
</permissions>
"#;

pub const XML_EMPTY_PERMS: &str = r#"<?xml version="1.0" encoding="utf-8"?>
<permissions>
</permissions>
"#;

pub const XML_CONTROL_CN_GMS: &str = r#"<oplus-config>
    <oplus-feature name="oplus.software.display_extended_mode" />
</oplus-config>
"#;

pub const XML_GMS_WHITELIST: &str = r#"<?xml version="1.0" encoding="utf-8"?>
<config>
    <version>20260515</version>
    <core_app pkg="com.google.android.gms" />
    <enable_component pkg="com.google.android.gms.accountsettings.mg.ui.main.MainActivity" />
    <switch value="enable" />
</config>
"#;

pub const XML_GLOBAL_AI_LANGS: &str = "\t<app_feature name=\"com.oplus.aimemory.asr_server_supported_languages\">\n\t\t<StringList args=\"en-US\"/>\n\t\t<StringList args=\"en-GB\"/>\n\t\t<StringList args=\"ru-RU\"/>\n\t\t<StringList args=\"de-DE\"/>\n\t\t<StringList args=\"fr-FR\"/>\n\t\t<StringList args=\"es-ES\"/>\n\t\t<StringList args=\"zh-CN\"/>\n\t</app_feature>\n";

pub const EMBEDDED_GLOBAL_DOZE_XML: &str =
    include_str!("../../../global_configs/global_deviceidle_whitelist.xml");

const EXTRA_DOZE_PKGS: &[&str] = &[
    "org.telegram.messenger",
    "org.telegram.messenger.web",
    "com.google.android.gm",
    "com.microsoft.appmanager",
    "com.discord",
    "com.google.android.wearable.app",
    "com.google.android.apps.wear.companion",
    "com.samsung.android.app.watchmanager",
    "com.samsung.android.geargplugin",
    "com.samsung.android.waterplugin",
    "com.heytap.health.international",
];

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RootPatchOptions {
    #[serde(default = "default_true")]
    pub include_gms: bool,
    #[serde(default = "default_true")]
    pub include_wearos: bool,
    #[serde(default = "default_true")]
    pub include_discover: bool,
    #[serde(default = "default_true")]
    pub include_global_doze: bool,
    #[serde(default = "default_true")]
    pub include_global_features: bool,
    #[serde(default = "default_true")]
    pub include_desktop: bool,
    #[serde(default)]
    pub include_carrier: bool,
}

fn default_true() -> bool {
    true
}

impl Default for RootPatchOptions {
    fn default() -> Self {
        Self {
            include_gms: true,
            include_wearos: true,
            include_discover: true,
            include_global_doze: true,
            include_global_features: true,
            include_desktop: true,
            include_carrier: false,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GlobalPackItem {
    pub file: String,
    #[serde(default)]
    pub package: String,
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub size_mb: f64,
    #[serde(default)]
    pub category: String,
    #[serde(default)]
    pub orig_rel_path: String,
    #[serde(default)]
    pub device_path: String,
    #[serde(default)]
    pub cn_pkg: String,
}

pub fn build_doze_xml(override_xml: Option<&str>) -> String {
    let mut xml = override_xml.unwrap_or(EMBEDDED_GLOBAL_DOZE_XML).to_string();
    let mut extra = String::new();
    for p in EXTRA_DOZE_PKGS {
        if !xml.contains(p) {
            extra.push_str(&format!("    <wl>{p}</wl>\n"));
        }
    }
    if !extra.is_empty() {
        xml = xml.replace("</filter-conf>", &format!("{extra}</filter-conf>"));
    }
    xml
}

/// Собирает готовый к прошивке в Magisk / KernelSU-Next / APatch ZIP-модуль `ColorOS-Globalizer-RootPatch.zip` (v1.5).
pub fn build_global_root_module(
    out_zip: &Path,
    opts: &RootPatchOptions,
    override_doze_xml: Option<&str>,
) -> Result<PathBuf, String> {
    if let Some(parent) = out_zip.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("mkdir failed: {e}"))?;
    }

    let mut desc = Vec::new();
    if opts.include_gms {
        desc.push("Global GMS / Assistant / Android Auto / Quick Share");
    }
    if opts.include_wearos {
        desc.push("Global Wear OS / Galaxy Watch / OnePlus Watch Fix + BT A2DP");
    }
    if opts.include_discover {
        desc.push("Google Discover (REGION_NAME=IN)");
    }
    if opts.include_global_doze {
        desc.push("Global ColorOS 17 Doze Whitelist");
    }
    if opts.include_global_features {
        desc.push("Global ColorOS 17 App Features (ru-RU AI + 5G SA)");
    }
    if opts.include_desktop {
        desc.push("Safe Extended Desktop Mode");
    }
    if opts.include_carrier {
        desc.push("5G/VoLTE/VoWiFi props");
    }

    let desc_str = if desc.is_empty() {
        "ColorOS Global Patch".to_string()
    } else {
        desc.join(", ")
    };

    let module_prop = format!(
        "id=coloros_globalizer_patch\n\
         name=ColorOS Globalizer Root Patch\n\
         version={ROOT_PATCH_VERSION}\n\
         versionCode={ROOT_PATCH_VERSION_CODE}\n\
         author=ColorOS Globalizer (Rust Core)\n\
         description={desc_str}\n"
    );

    let mut apply: Vec<String> = vec![
        "#!/system/bin/sh".into(),
        "MODDIR=\"${0%/*}\"".into(),
        "PATH=/data/adb/ksu/bin:/data/adb/ap/bin:/system/bin:$PATH".into(),
        "".into(),
        "bind_one() {".into(),
        "  SRC=\"$1\"".into(),
        "  DST=\"$2\"".into(),
        "  [ -f \"$SRC\" ] && [ -f \"$DST\" ] || return 0".into(),
        "  chmod 0644 \"$SRC\" 2>/dev/null || true".into(),
        "  chown 0:0 \"$SRC\" 2>/dev/null || true".into(),
        "  chcon u:object_r:system_file:s0 \"$SRC\" 2>/dev/null || true".into(),
        "  umount -l \"$DST\" 2>/dev/null || umount \"$DST\" 2>/dev/null || true".into(),
        "  mount --bind \"$SRC\" \"$DST\" 2>/dev/null || true".into(),
        "  mount -o remount,bind,ro \"$DST\" 2>/dev/null || true".into(),
        "}".into(),
        "".into(),
    ];

    if opts.include_gms || opts.include_wearos {
        apply.extend([
            "bind_one \"$MODDIR/files/oplus_google_cn_gms_features.xml\" \"/my_product/etc/permissions/oplus_google_cn_gms_features.xml\"".into(),
            "bind_one \"$MODDIR/files/oplus.feature.control_cn_gms.xml\" \"/my_product/etc/permissions/oplus.feature.control_cn_gms.xml\"".into(),
            "bind_one \"$MODDIR/files/sys_gms_download_app_whitelist.xml\" \"/my_product/etc/config/sys_gms_download_app_whitelist.xml\"".into(),
            "setprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true".into(),
            "command -v resetprop >/dev/null 2>&1 && resetprop persist.sys.oplus.gservicesRestricted 0 2>/dev/null || true".into(),
        ]);
    }

    if opts.include_wearos {
        apply.extend([
            "for f in /product/etc/permissions/cn.google.services.xml /system/etc/permissions/cn.google.services.xml /system_ext/etc/permissions/cn.google.services.xml /my_product/etc/permissions/cn.google.services.xml; do".into(),
            "  bind_one \"$MODDIR/files/empty_permissions.xml\" \"$f\"".into(),
            "done".into(),
            "# Восстанавливаем wearcheck_support=true, если ранее отключался (иначе ColorOS не активирует Bluetooth A2DP/HFP аудиоустройства)".into(),
            "[ \"$(getprop persist.sys.bluetooth.wearcheck_support 2>/dev/null)\" = \"false\" ] && setprop persist.sys.bluetooth.wearcheck_support true 2>/dev/null || true".into(),
            "pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableService 2>/dev/null || true".into(),
            "pm enable com.google.android.gms/com.google.android.gms.wearable.service.WearableControlService 2>/dev/null || true".into(),
        ]);
    }

    if opts.include_discover || opts.include_global_features {
        apply.extend([
            "# Отключаем устаревший GoogleNewsOnCOS16, чтобы не затирал com.oplus.app-features.xml от ColorOS 17".into(),
            "[ -d /data/adb/modules/GoogleNewsOnCOS16 ] && touch /data/adb/modules/GoogleNewsOnCOS16/disable 2>/dev/null || true".into(),
            "REG_XML=\"/my_region/etc/extension/com.oplus.app-features.xml\"".into(),
            "TMP_XML=\"$MODDIR/files/patched_region_features.xml\"".into(),
            "umount -l \"$REG_XML\" 2>/dev/null || umount \"$REG_XML\" 2>/dev/null || true".into(),
            "if [ -f \"$REG_XML\" ]; then".into(),
            "  grep -v \"</extend_features>\" \"$REG_XML\" > \"$TMP_XML\"".into(),
        ]);
        if opts.include_discover {
            apply.extend([
                "  if grep -q \"com.android.launcher.REGION_NAME\" \"$TMP_XML\"; then".into(),
                "    sed -E 's/(com\\.android\\.launcher\\.REGION_NAME[^>]*args=\"String:)[^\"]*(\")/\\1IN\\2/g' \"$TMP_XML\" > \"$TMP_XML.1\" && mv \"$TMP_XML.1\" \"$TMP_XML\"".into(),
                "  else".into(),
                "    printf '\\t<app_feature name=\"com.android.launcher.REGION_NAME\" args=\"String:IN\"/>\\n' >> \"$TMP_XML\"".into(),
                "  fi".into(),
            ]);
        }
        if opts.include_global_features {
            apply.extend([
                "  if ! grep -q \"enable_non_primary_sa_switch\" \"$TMP_XML\"; then".into(),
                "    printf '\\t<app_feature name=\"com.android.phone.simsettings.enable_non_primary_sa_switch\" args=\"boolean:true\"/>\\n' >> \"$TMP_XML\"".into(),
                "  fi".into(),
                "  if ! grep -q \"com.oplus.aimemory.asr_server_supported_languages\" \"$TMP_XML\" && [ -f \"$MODDIR/files/global_ai_langs.xml\" ]; then".into(),
                "    cat \"$MODDIR/files/global_ai_langs.xml\" >> \"$TMP_XML\"".into(),
                "  fi".into(),
            ]);
        }
        apply.extend([
            "  printf \"</extend_features>\\n\" >> \"$TMP_XML\"".into(),
            "  bind_one \"$TMP_XML\" \"$REG_XML\"".into(),
            "fi".into(),
        ]);
    }

    if opts.include_global_doze {
        apply.push(
            "bind_one \"$MODDIR/files/sys_deviceidle_whitelist.xml\" \"/my_region/etc/battery/sys_deviceidle_whitelist.xml\"".into(),
        );
    }

    if opts.include_desktop {
        apply.extend([
            "setprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true".into(),
            "setprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true".into(),
            "command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.enforce_display_extended_mode true 2>/dev/null || true".into(),
            "command -v resetprop >/dev/null 2>&1 && resetprop persist.wm.debug.desktop_mode_enforce_device_restrictions true 2>/dev/null || true".into(),
        ]);
    }

    if opts.include_carrier {
        apply.extend([
            "for p in persist.dbg.ims_volte_enable persist.dbg.volte_avail_ovr persist.dbg.vt_avail_ovr persist.dbg.wfc_avail_ovr; do".into(),
            "  setprop \"$p\" 1 2>/dev/null || true".into(),
            "  command -v resetprop >/dev/null 2>&1 && resetprop \"$p\" 1 2>/dev/null || true".into(),
            "done".into(),
        ]);
    }

    let apply_sh = apply.join("\n") + "\n";
    let hook_sh = "#!/system/bin/sh\nsh \"${0%/*}/apply.sh\"\n";
    let boot_sh = "#!/system/bin/sh\nsleep 5\nsh \"${0%/*}/apply.sh\"\n";
    let uninstall_sh = "\
#!/system/bin/sh
umount -l /my_product/etc/permissions/oplus_google_cn_gms_features.xml 2>/dev/null || true
umount -l /my_product/etc/permissions/oplus.feature.control_cn_gms.xml 2>/dev/null || true
umount -l /my_product/etc/config/sys_gms_download_app_whitelist.xml 2>/dev/null || true
umount -l /my_region/etc/extension/com.oplus.app-features.xml 2>/dev/null || true
umount -l /my_region/etc/battery/sys_deviceidle_whitelist.xml 2>/dev/null || true
";
    let customize_sh = "\
#!/system/bin/sh
ui_print '- Installing ColorOS Globalizer Root Patch (v1.5)...'
chmod 0755 $MODPATH/apply.sh $MODPATH/post-fs-data.sh $MODPATH/service.sh $MODPATH/boot-completed.sh $MODPATH/uninstall.sh
ui_print '- Done! Reboot or run apply.sh.'
";

    let doze_xml = build_doze_xml(override_doze_xml);
    let file = File::create(out_zip).map_err(|e| format!("create zip failed: {e}"))?;
    let mut zw = ZipWriter::new(file);
    let zip_opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

    let mut add_str = |name: &str, text: &str| -> Result<(), String> {
        zw.start_file(name, zip_opts)
            .map_err(|e| format!("zip entry {name}: {e}"))?;
        zw.write_all(text.as_bytes())
            .map_err(|e| format!("zip write {name}: {e}"))
    };

    add_str("module.prop", &module_prop)?;
    add_str("customize.sh", customize_sh)?;
    add_str("apply.sh", &apply_sh)?;
    add_str("post-fs-data.sh", hook_sh)?;
    add_str("service.sh", hook_sh)?;
    add_str("boot-completed.sh", boot_sh)?;
    add_str("uninstall.sh", uninstall_sh)?;
    add_str("skip_mount", "")?;
    add_str("files/oplus_google_cn_gms_features.xml", XML_GMS_FEATURES)?;
    add_str("files/oplus.feature.control_cn_gms.xml", XML_CONTROL_CN_GMS)?;
    add_str("files/sys_gms_download_app_whitelist.xml", XML_GMS_WHITELIST)?;
    add_str("files/empty_permissions.xml", XML_EMPTY_PERMS)?;
    add_str("files/sys_deviceidle_whitelist.xml", &doze_xml)?;
    add_str("files/global_ai_langs.xml", XML_GLOBAL_AI_LANGS)?;

    zw.finish().map_err(|e| format!("zip finish: {e}"))?;
    Ok(out_zip.to_path_buf())
}

/// Собирает Magisk / KernelSU-Next Overlay ZIP для системной подмены Global ColorOS 17 APK (без модификации разделов).
pub fn build_global_apps_overlay_module(
    out_zip: &Path,
    items: &[GlobalPackItem],
    local_apks_dir: Option<&Path>,
) -> Result<PathBuf, String> {
    if items.is_empty() {
        return Err("Не выбрано ни одного доступного Global APK".into());
    }
    if let Some(parent) = out_zip.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("mkdir failed: {e}"))?;
    }

    let module_prop = format!(
        "id=coloros_global_apks_overlay\n\
         name=ColorOS 17 Global APKs Overlay\n\
         version=v1.0\n\
         versionCode=100\n\
         author=ColorOS Globalizer (Rust Core)\n\
         description=Systemless Global ColorOS 17 APKs ({} apps)\n",
        items.len()
    );

    let mut apply_lines: Vec<String> = vec![
        "#!/system/bin/sh".into(),
        "MODDIR=\"${0%/*}\"".into(),
        "bind_apk() {".into(),
        "  SRC=\"$1\"; DST=\"$2\"; PKG=\"$3\"; CNPKG=\"$4\"".into(),
        "  [ -f \"$SRC\" ] || return 0".into(),
        "  if [ ! -f \"$DST\" ] && [ -n \"$PKG\" ]; then".into(),
        "    FOUND=$(pm path \"$PKG\" 2>/dev/null | head -n 1 | cut -d: -f2)".into(),
        "    case \"$FOUND\" in /my_stock/*|/my_product/*|/product/*|/system_ext/*|/system/*) DST=\"$FOUND\" ;; esac".into(),
        "  fi".into(),
        "  if [ ! -f \"$DST\" ] && [ -n \"$CNPKG\" ]; then".into(),
        "    FOUND=$(pm path \"$CNPKG\" 2>/dev/null | head -n 1 | cut -d: -f2)".into(),
        "    case \"$FOUND\" in /my_stock/*|/my_product/*|/product/*|/system_ext/*|/system/*) DST=\"$FOUND\" ;; esac".into(),
        "  fi".into(),
        "  if [ -f \"$DST\" ]; then".into(),
        "    chmod 0644 \"$SRC\" 2>/dev/null || true".into(),
        "    chown 0:0 \"$SRC\" 2>/dev/null || true".into(),
        "    chcon u:object_r:system_file:s0 \"$SRC\" 2>/dev/null || true".into(),
        "    grep -q \" $DST \" /proc/1/mounts 2>/dev/null || mount --bind \"$SRC\" \"$DST\" 2>/dev/null || true".into(),
        "  fi".into(),
        "}".into(),
    ];

    let mut cust_lines: Vec<String> = vec![
        "#!/system/bin/sh".into(),
        "ui_print '- Installing ColorOS 17 Global APKs Overlay...'".into(),
        "mkdir -p $MODPATH/files".into(),
    ];

    let file = File::create(out_zip).map_err(|e| format!("create overlay zip: {e}"))?;
    let mut zw = ZipWriter::new(file);
    let stored = SimpleFileOptions::default().compression_method(CompressionMethod::Stored);

    for item in items {
        let fname = Path::new(&item.file)
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or(&item.file);
        let stem = Path::new(fname)
            .file_stem()
            .and_then(|s| s.to_str())
            .unwrap_or(fname);
        let rel_dst = if !item.orig_rel_path.is_empty() {
            item.orig_rel_path.clone()
        } else {
            format!("my_stock/app/{stem}/{fname}")
        };

        let mut embedded = false;
        if let Some(dir) = local_apks_dir {
            let p = dir.join(fname);
            if p.is_file() {
                let bytes = fs::read(&p).map_err(|e| format!("read {fname}: {e}"))?;
                zw.start_file(format!("files/{fname}"), stored)
                    .map_err(|e| format!("zip entry {fname}: {e}"))?;
                zw.write_all(&bytes)
                    .map_err(|e| format!("zip write {fname}: {e}"))?;
                embedded = true;
            }
        }
        if !embedded && !item.device_path.is_empty() {
            cust_lines.push(format!(
                "if [ -f '{}' ]; then cp -f '{}' \"$MODPATH/files/{fname}\"; ui_print '  + {fname}'; fi",
                item.device_path, item.device_path
            ));
        }
        apply_lines.push(format!(
            "bind_apk \"$MODDIR/files/{fname}\" \"/{rel_dst}\" \"{}\" \"{}\"",
            item.package, item.cn_pkg
        ));
    }

    cust_lines.push("chmod 0755 $MODPATH/apply.sh $MODPATH/post-fs-data.sh $MODPATH/service.sh".into());
    let hook_sh = "#!/system/bin/sh\nsh \"${0%/*}/apply.sh\"\n";

    let mut add_str = |name: &str, text: &str| -> Result<(), String> {
        zw.start_file(name, stored)
            .map_err(|e| format!("zip entry {name}: {e}"))?;
        zw.write_all(text.as_bytes())
            .map_err(|e| format!("zip write {name}: {e}"))
    };
    add_str("module.prop", &module_prop)?;
    add_str("customize.sh", &(cust_lines.join("\n") + "\n"))?;
    add_str("apply.sh", &(apply_lines.join("\n") + "\n"))?;
    add_str("post-fs-data.sh", hook_sh)?;
    add_str("service.sh", hook_sh)?;
    add_str("skip_mount", "")?;
    zw.finish().map_err(|e| format!("zip finish: {e}"))?;
    Ok(out_zip.to_path_buf())
}

pub fn inspect_apk_package(apk_path: &Path) -> Result<(String, f64), String> {
    let f = File::open(apk_path).map_err(|e| format!("open apk: {e}"))?;
    let size_mb = (f.metadata().map(|m| m.len()).unwrap_or(0) as f64 / (1024.0 * 1024.0) * 100.0).round() / 100.0;
    let mut z = ZipArchive::new(f).map_err(|e| format!("invalid apk zip: {e}"))?;
    let mut mf = z
        .by_name("AndroidManifest.xml")
        .map_err(|_| "AndroidManifest.xml не найден в APK".to_string())?;
    let mut raw = Vec::new();
    mf.read_to_end(&mut raw).map_err(|e| format!("read manifest: {e}"))?;
    let pkg = manifest_package_id(&raw)?;
    Ok((pkg, size_mb))
}

pub fn ensure_global_apk(global_apks_dir: &Path, filename: &str) -> Option<PathBuf> {
    let safe = Path::new(filename).file_name()?.to_str()?;
    let local = global_apks_dir.join(safe);
    if local.is_file() && fs::metadata(&local).map(|m| m.len()).unwrap_or(0) > 1024 {
        return Some(local);
    }
    let url = format!("{GITHUB_GLOBAL_APKS_MIRROR}/{safe}");
    http_download_to_path(&url, &local, 120).ok().map(|_| local)
}

pub fn ensure_bundled_file(bundled_dir: &Path, filename: &str) -> Option<PathBuf> {
    let safe = Path::new(filename).file_name()?.to_str()?;
    let local = bundled_dir.join(safe);
    if local.is_file() && fs::metadata(&local).map(|m| m.len()).unwrap_or(0) > 100 {
        return Some(local);
    }
    for base in GITHUB_BUNDLED_MIRRORS {
        let url = format!("{base}/{safe}");
        if http_download_to_path(&url, &local, 120).is_ok() {
            return Some(local);
        }
    }
    None
}

pub fn list_global_pack(global_apks_dir: &Path) -> Vec<GlobalPackItem> {
    let idx = global_apks_dir.join("index.json");
    let Ok(txt) = fs::read_to_string(idx) else {
        return Vec::new();
    };
    serde_json::from_str(&txt).unwrap_or_default()
}

pub fn scan_global_apk_folder(folder_or_zip: &Path, apk_cache_dir: &Path) -> Result<Vec<serde_json::Value>, String> {
    if !folder_or_zip.exists() {
        return Err(format!("Путь не найден: {}", folder_or_zip.display()));
    }
    fs::create_dir_all(apk_cache_dir).map_err(|e| format!("mkdir apk_cache: {e}"))?;
    let pairs = china_to_global_pairs();
    let mut found = Vec::new();

    let mut handle_apk = |name: &str, data: &[u8]| {
        let cursor = std::io::Cursor::new(data);
        let Ok(mut z) = ZipArchive::new(cursor) else { return };
        let Ok(mut mf) = z.by_name("AndroidManifest.xml") else { return };
        let mut raw = Vec::new();
        if mf.read_to_end(&mut raw).is_err() {
            return;
        }
        let Ok(pkg) = manifest_package_id(&raw) else { return };
        let matched = pairs.iter().find(|p| !p.global_pkg.is_empty() && p.global_pkg == pkg);
        let keep = matched.is_some()
            || ["google", "oneplus", "oplus", "microsoft", "chrome"]
                .iter()
                .any(|k| pkg.contains(k));
        if keep {
            let safe = Path::new(name).file_name().and_then(|s| s.to_str()).unwrap_or("app.apk");
            let dest = apk_cache_dir.join(safe);
            if fs::write(&dest, data).is_ok() {
                found.push(serde_json::json!({
                    "name": safe,
                    "package": pkg,
                    "size_mb": ((data.len() as f64 / (1024.0 * 1024.0)) * 100.0).round() / 100.0,
                    "pair_id": matched.map(|m| m.id.as_str()).unwrap_or("custom"),
                    "cn_pkg": matched.map(|m| m.cn_pkg.as_str()).unwrap_or(""),
                    "title": matched.map(|m| m.title.as_str()).unwrap_or(pkg.as_str()),
                }));
            }
        }
    };

    if folder_or_zip.is_dir() {
        fn walk(dir: &Path, cb: &mut impl FnMut(&Path)) {
            if let Ok(rd) = fs::read_dir(dir) {
                for ent in rd.flatten() {
                    let p = ent.path();
                    if p.is_dir() {
                        walk(&p, cb);
                    } else if p.extension().and_then(|s| s.to_str()).map(|s| s.eq_ignore_ascii_case("apk")).unwrap_or(false) {
                        cb(&p);
                    }
                }
            }
        }
        walk(folder_or_zip, &mut |apk| {
            if fs::metadata(apk).map(|m| m.len()).unwrap_or(u64::MAX) < 450 * 1024 * 1024 {
                if let Ok(data) = fs::read(apk) {
                    let name = apk.file_name().and_then(|s| s.to_str()).unwrap_or("app.apk");
                    handle_apk(name, &data);
                }
            }
        });
    } else if folder_or_zip.extension().and_then(|s| s.to_str()).map(|s| s.eq_ignore_ascii_case("zip")).unwrap_or(false) {
        let f = File::open(folder_or_zip).map_err(|e| format!("open zip: {e}"))?;
        let mut z = ZipArchive::new(f).map_err(|e| format!("invalid zip: {e}"))?;
        for i in 0..z.len() {
            if let Ok(mut entry) = z.by_index(i) {
                let name = entry.name().to_string();
                if name.to_lowercase().ends_with(".apk") && entry.size() < 450 * 1024 * 1024 {
                    let mut buf = Vec::new();
                    if entry.read_to_end(&mut buf).is_ok() {
                        handle_apk(&name, &buf);
                    }
                }
            }
        }
    } else {
        return Err("Укажите папку с APK или .zip архив (Global ColorOS/OxygenOS)".into());
    }

    Ok(found)
}
