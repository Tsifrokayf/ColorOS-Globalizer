pub mod catalog;
pub mod http_dl;
pub mod probe;
pub mod rollback;
pub mod root_module;
pub mod scripts;
pub mod updater;

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::HashMap;

    #[test]
    fn test_efs_xml_patching() {
        let gd = r#"<rf_band_list name="global:default_bands"><gw_bands base="current"/><lte_bands base="none"/></rf_band_list><rf_band_list name="other"><lte_bands base="current"/></rf_band_list>"#;
        let (out, changed) = scripts::patch_global_defines_xml(gd);
        assert!(changed);
        assert!(out.contains(r#"<gw_bands base="hardware"/>"#));
        assert!(out.contains(r#"<lte_bands base="hardware"/>"#));
        assert!(out.contains(r#"name="other"><lte_bands base="current""#));

        let pol = "  <policy file=\"generic_band_restrictions.xml\"/>\n  <policy file=\"other.xml\"/>\n";
        let (pout, pch) = scripts::patch_policies_xml(pol);
        assert!(pch);
        assert!(!pout.contains("generic_band_restrictions.xml"));
        assert!(pout.contains("other.xml"));
    }

    #[test]
    fn test_version_compare_and_probe() {
        assert!(updater::is_newer(100, "1.0.0", 110, "1.1.0"));
        assert!(!updater::is_newer(110, "1.1.0", 110, "1.1.0"));
        assert!(updater::is_newer(0, "v1.0", 0, "v1.1"));

        let base = "PV=0\nOIC=0\nDOTS=1\nBRN=0\nP_WEAR=true\nEXT_DESK=1\nMIRROR=0\nDEV_DESK=0\n---ENABLED---\npackage:com.op16.hzunlock\n---DISABLED---\npackage:com.oplus.appdetail\n---DOZE---\nuser,com.google.android.gms,100\n";
        let root = "oplus_google_cn_gms_features.xml\n---REG---\nString:IN enable_non_primary_sa_switch\n---GMSXML---\nGOOGLE_BUILD\n---MODS---\ncoloros_globalizer_patch\n";
        let rep = probe::parse_live_probe(base, root);
        assert!(rep.tweaks["disable_apk_verifier"].applied);
        assert!(rep.tweaks["fix_bt_a2dp_wearcheck"].applied);
        assert!(rep.tweaks["fix_external_desktop_safe"].applied);
        assert!(rep.root_patch.module_installed);
        assert_eq!(rep.bundled_status.get("OP16HzUnlock-2.18.apk"), Some(&true));

        let mods = updater::parse_modules_versions_output("MOD|coloros_globalizer_patch|v1.5|150\n");
        assert_eq!(mods.get("coloros_globalizer_patch"), Some(&("v1.5".to_string(), 150)));
        let _ = HashMap::<String, (String, i32)>::new();
    }

    #[test]
    fn test_build_root_patch_zip() {
        let tmp = std::env::temp_dir().join("cg_test_rootpatch.zip");
        let opts = root_module::RootPatchOptions::default();
        root_module::build_global_root_module(&tmp, &opts, None).unwrap();
        assert!(tmp.is_file());
        let _ = std::fs::remove_file(&tmp);
    }
}
