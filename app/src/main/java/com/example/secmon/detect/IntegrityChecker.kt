package com.example.secmon.detect

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.provider.Settings
import java.io.File

/** Returns finding -> true if suspicious. Best-effort; a rooted device can fake these. */
class IntegrityChecker(private val ctx: Context) {
    fun run(): Map<String, Boolean> = linkedMapOf(
        "app_debuggable" to (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0),
        "adb_enabled" to (Settings.Global.getInt(ctx.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1),
        "test_keys_build" to (Build.TAGS?.contains("test-keys") == true),
        "su_binary_present" to listOf("/system/bin/su", "/system/xbin/su", "/sbin/su").any { File(it).exists() },
        "selinux_permissive" to (runCatching { File("/sys/fs/selinux/enforce").readText().trim() == "0" }.getOrDefault(false)),
        "frida_or_hook_lib" to (runCatching { File("/proc/self/maps").readText().let { "frida" in it || "xposed" in it.lowercase() } }.getOrDefault(false)),
        "patch_older_than_180d" to patchOld()
    )
    private fun patchOld(): Boolean = runCatching {
        val d = java.time.LocalDate.parse(Build.VERSION.SECURITY_PATCH)
        d.isBefore(java.time.LocalDate.now().minusDays(180))
    }.getOrDefault(false)
}
