package com.coloros.globalizer

import org.json.JSONArray
import org.json.JSONObject

/**
 * JNI bridge to the unified Rust core (`libglobalizer_jni.so`, compiled from `globalizer-core`).
 * Gracefully degrades to Kotlin fallback if native library isn't available for the current ABI.
 */
object RustBridge {
    val isLoaded: Boolean

    init {
        isLoaded = try {
            System.loadLibrary("globalizer_jni")
            true
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic external fun nativeEngineInfo(): String
    @JvmStatic external fun nativeSafeSoftRebootCmd(): String
    @JvmStatic external fun nativeEmulaPostInstallCmd(): String
    @JvmStatic external fun nativeReadModulesVersionsCmd(): String
    @JvmStatic external fun nativeBaseProbeScript(): String
    @JvmStatic external fun nativeRootProbeScript(): String
    @JvmStatic external fun nativeUninstallModuleCmd(moduleId: String): String
    @JvmStatic external fun nativeBuildRootPatchZip(
        outPath: String,
        includeGms: Boolean,
        includeWearOs: Boolean,
        includeDiscover: Boolean,
        includeGlobalDoze: Boolean,
        includeGlobalFeatures: Boolean,
        includeDesktop: Boolean,
        includeCarrier: Boolean,
        overrideDozeXmlPath: String,
    ): String

    @JvmStatic external fun nativeBuildOverlayZip(
        outPath: String,
        itemsJson: String,
        localApksDir: String,
    ): String

    @JvmStatic external fun nativeParseLiveProbeJson(
        baseRaw: String,
        rootRaw: String,
    ): String

    @JvmStatic external fun nativeCheckUpdatesJson(
        localAppVer: String,
        localAppCode: Int,
        apkVersJson: String,
        modsRaw: String,
    ): String

    @JvmStatic external fun nativeDownloadFile(
        url: String,
        destPath: String,
        timeoutSecs: Int,
    ): String

    fun engineInfo(): String =
        if (isLoaded) runCatching { nativeEngineInfo() }.getOrElse { "Rust Core (error)" }
        else "Kotlin Fallback"

    fun badgeText(): String =
        if (isLoaded) "🦀 Rust Core" else "JVM"

    fun safeSoftRebootCmd(): String =
        if (isLoaded) nativeSafeSoftRebootCmd()
        else "for p in \$(ps -A -o PID,ARGS 2>/dev/null | grep -E 'encored|copg_proxy\\.sh|/modules/COPG/controller' | grep -v grep | awk '{print \$1}'); do kill -9 \"\$p\" 2>/dev/null || true; done; if [ -x /data/adb/ksud ]; then /data/adb/ksud soft-reboot; elif [ -x /data/adb/ksu/bin/ksud ]; then /data/adb/ksu/bin/ksud soft-reboot; else setprop ctl.restart zygote; fi"

    fun emulaPostInstallCmd(): String =
        if (isLoaded) nativeEmulaPostInstallCmd()
        else "pm grant --user 0 dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null || pm grant dev.dunno.emula android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; pm grant --user 0 dev.dunno.emula android.permission.POST_NOTIFICATIONS 2>/dev/null || true; pm grant --user 0 dev.dunno.emula android.permission.BLUETOOTH_CONNECT 2>/dev/null || true; dumpsys deviceidle whitelist +dev.dunno.emula 2>/dev/null || true"

    fun readModulesVersionsCmd(): String =
        if (isLoaded) nativeReadModulesVersionsCmd()
        else "for d in /data/adb/modules/* /data/adb/modules_update/*; do [ -d \"\$d\" ] || continue; [ -f \"\$d/remove\" ] && continue; [ -f \"\$d/disable\" ] && continue; [ -f \"\$d/module.prop\" ] || continue; ID=\$(basename \"\$d\"); VER=\$(grep '^version=' \"\$d/module.prop\" 2>/dev/null | head -n1 | cut -d= -f2-); VC=\$(grep '^versionCode=' \"\$d/module.prop\" 2>/dev/null | head -n1 | cut -d= -f2-); echo \"MOD|\$ID|\$VER|\$VC\"; done 2>/dev/null || true"

    fun buildOverlayItemsJson(items: List<GlobalApkItem>): String {
        val arr = JSONArray()
        for (it in items) {
            arr.put(
                JSONObject().apply {
                    put("file", it.file)
                    put("package", it.pkg)
                    put("title", it.title)
                    put("size_mb", it.sizeMb)
                    put("category", it.category)
                    put("orig_rel_path", it.origRelPath)
                    put("device_path", it.devicePath)
                    put("cn_pkg", it.cnPkg)
                }
            )
        }
        return arr.toString()
    }
}
