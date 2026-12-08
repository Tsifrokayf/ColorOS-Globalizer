/// Общие безопасные shell-скрипты и патчи XML (единый источник истины для ПК и Android JNI).

/// Безопасный мягкий ребут для KernelSU / Zygisk Next:
/// 1) убивает старые дубли фоновых демонов (encored, COPG), которые не убиваются сами при soft-reboot;
/// 2) вызывает /data/adb/ksud soft-reboot (сохраняет Zygisk Next / Vector);
/// 3) фолбэк на setprop ctl.restart zygote только если ksud отсутствует.
pub const SAFE_SOFT_REBOOT_CMD: &str = "\
for p in $(ps -A -o PID,ARGS 2>/dev/null | grep -E 'encored|copg_proxy\\.sh|/modules/COPG/controller' | grep -v grep | awk '{print $1}'); do \
  kill -9 \"$p\" 2>/dev/null || true; \
done; \
if [ -x /data/adb/ksud ]; then /data/adb/ksud soft-reboot; \
elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud soft-reboot; \
else setprop ctl.restart zygote; fi";

/// Автонастройка Emula (NFC-A UID эмулятор без Root) после установки APK.
pub const EMULA_POST_INSTALL_CMD: &str = "\
pm grant --user 0 dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || \
pm grant dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; \
pm grant --user 0 dev.dunno.emula android.permission.POST_NOTIFICATIONS 2>/dev/null || true; \
pm grant --user 0 dev.dunno.emula android.permission.BLUETOOTH_CONNECT 2>/dev/null || true; \
dumpsys deviceidle whitelist +dev.dunno.emula 2>/dev/null || true";

/// Скрипт чтения установленных версий KSU/Magisk модулей (игнорирует remove и disable).
pub const READ_MODULES_VERSIONS_CMD: &str = "\
for d in /data/adb/modules/* /data/adb/modules_update/*; do \
  [ -d \"$d\" ] || continue; \
  [ -f \"$d/remove\" ] && continue; \
  [ -f \"$d/disable\" ] && continue; \
  [ -f \"$d/module.prop\" ] || continue; \
  ID=$(basename \"$d\"); \
  VER=$(grep '^version=' \"$d/module.prop\" 2>/dev/null | head -n1 | cut -d= -f2-); \
  VC=$(grep '^versionCode=' \"$d/module.prop\" 2>/dev/null | head -n1 | cut -d= -f2-); \
  echo \"MOD|$ID|$VER|$VC\"; \
done 2>/dev/null || true";

/// Патчит /policyman/global_defines.xml (base="current"|"none" -> base="hardware" в global:default_bands и snpn_bands).
pub fn patch_global_defines_xml(xml: &str) -> (String, bool) {
    let mut out = String::with_capacity(xml.len());
    let mut pos = 0;
    let mut changed = false;
    while let Some(rel_start) = xml[pos..].find("<rf_band_list") {
        let start = pos + rel_start;
        out.push_str(&xml[pos..start]);
        if let Some(rel_end) = xml[start..].find("</rf_band_list>") {
            let end = start + rel_end + "</rf_band_list>".len();
            let blk = &xml[start..end];
            if blk.contains("name=\"global:default_bands\"") || blk.contains("name=\"snpn_bands\"") {
                let patched = blk
                    .replace("base=\"current\"", "base=\"hardware\"")
                    .replace("base=\"none\"", "base=\"hardware\"");
                if patched != blk {
                    changed = true;
                }
                out.push_str(&patched);
            } else {
                out.push_str(blk);
            }
            pos = end;
        } else {
            out.push_str(&xml[start..]);
            pos = xml.len();
            break;
        }
    }
    if pos < xml.len() {
        out.push_str(&xml[pos..]);
    }
    (out, changed)
}

/// Убирает подключение generic_band_restrictions.xml из /policyman/policies.xml.
pub fn patch_policies_xml(xml: &str) -> (String, bool) {
    let mut out = String::with_capacity(xml.len());
    let mut changed = false;
    for chunk in xml.split_inclusive('\n') {
        let trimmed = chunk.trim();
        if trimmed.starts_with("<policy") && trimmed.contains("generic_band_restrictions.xml") && trimmed.ends_with("/>") {
            changed = true;
            continue;
        }
        out.push_str(chunk);
    }
    (out, changed)
}

/// Патчит /my_region/etc/extension/com.oplus.app-features.xml для Google Discover (REGION_NAME=IN).
pub fn patch_region_discover_xml(xml: &str) -> String {
    if let Some(pos) = xml.find("com.android.launcher.REGION_NAME") {
        if let Some(rel_arg) = xml[pos..].find("args=\"String:") {
            let val_start = pos + rel_arg + "args=\"String:".len();
            if let Some(rel_end) = xml[val_start..].find('"') {
                let mut out = String::with_capacity(xml.len() + 8);
                out.push_str(&xml[..val_start]);
                out.push_str("IN");
                out.push_str(&xml[val_start + rel_end..]);
                return out;
            }
        }
    }
    xml.replace(
        "</extend_features>",
        "\t<app_feature name=\"com.android.launcher.REGION_NAME\" args=\"String:IN\"/>\n</extend_features>",
    )
}

pub fn uninstall_module_cmd(safe_id: &str) -> String {
    let mut cmd = format!(
        "for d in /data/adb/modules/{id} /data/adb/modules_update/{id}; do \
           [ -f \"$d/uninstall.sh\" ] && sh \"$d/uninstall.sh\" 2>/dev/null || true; \
         done; \
         if [ -x /data/adb/ksud ]; then /data/adb/ksud module uninstall '{id}' 2>/dev/null || true; \
         elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud module uninstall '{id}' 2>/dev/null || true; \
         elif [ -x /data/adb/apd ]; then /data/adb/apd module uninstall '{id}' 2>/dev/null || true; fi; \
         [ -d /data/adb/modules/{id} ] && touch /data/adb/modules/{id}/remove; \
         rm -rf /data/adb/modules_update/{id} 2>/dev/null || true; \
         echo REMOVED_OK",
        id = safe_id
    );
    if safe_id == "coloros_globalizer_patch" {
        cmd.push_str(
            "; for p in /my_product/etc/permissions/oplus_google_cn_gms_features.xml \
             /my_product/etc/permissions/oplus.feature.control_cn_gms.xml \
             /my_product/etc/config/sys_gms_download_app_whitelist.xml \
             /my_region/etc/extension/com.oplus.app-features.xml \
             /my_region/etc/battery/sys_deviceidle_whitelist.xml; do umount -l \"$p\" 2>/dev/null || true; done; \
             am force-stop com.android.launcher 2>/dev/null || true",
        );
    }
    cmd
}

pub fn sanitize_id(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'))
        .collect()
}

pub fn shell_quote(s: &str) -> String {
    format!("'{}'", s.replace('\'', "'\\''"))
}
