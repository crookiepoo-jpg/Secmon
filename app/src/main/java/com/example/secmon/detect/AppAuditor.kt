package com.example.secmon.detect

import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/** Finds apps with the powers that banking trojans and stalkerware rely on. */
class AppAuditor(private val ctx: Context) {
    data class Finding(val pkg: String, val label: String, val issues: List<String>, val highRisk: Boolean)

    private fun enabledPkgs(key: String): Set<String> =
        (Settings.Secure.getString(ctx.contentResolver, key) ?: "")
            .split(":").map { it.substringBefore('/') }.filter { it.isNotEmpty() }.toSet()

    @Suppress("DEPRECATION")
    fun run(): List<Finding> {
        val pm = ctx.packageManager
        val a11y = enabledPkgs(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val listeners = enabledPkgs("enabled_notification_listeners")
        val admins = ctx.getSystemService(DevicePolicyManager::class.java)
            ?.activeAdmins?.map { it.packageName }?.toSet().orEmpty()
        val pkgs = if (Build.VERSION.SDK_INT >= 33)
            pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        else pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)

        val out = mutableListOf<Finding>()
        for (pi in pkgs) {
            if (pi.packageName == ctx.packageName) continue
            val ai = pi.applicationInfo ?: continue
            if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
            val perms = pi.requestedPermissions?.toSet().orEmpty()
            val issues = mutableListOf<String>()
            var high = false
            if (pi.packageName in a11y) { issues += "accessibility service enabled"; high = true }
            if (pi.packageName in admins) { issues += "device admin active"; high = true }
            if (pi.packageName in listeners) { issues += "notification listener enabled"; high = true }
            val overlay = "android.permission.SYSTEM_ALERT_WINDOW" in perms
            val sms = "android.permission.READ_SMS" in perms && "android.permission.RECEIVE_SMS" in perms
            if (overlay) issues += "can draw over other apps"
            if (sms) issues += "can read SMS"
            if ("android.permission.REQUEST_INSTALL_PACKAGES" in perms) issues += "can install other apps"
            if (overlay && sms) high = true
            if (issues.isEmpty()) continue
            val installer = if (Build.VERSION.SDK_INT >= 30)
                runCatching { pm.getInstallSourceInfo(pi.packageName).installingPackageName }.getOrNull()
            else pm.getInstallerPackageName(pi.packageName)
            if (installer != "com.android.vending") issues += "not installed from Play Store"
            out += Finding(pi.packageName, pm.getApplicationLabel(ai).toString(), issues, high)
        }
        return out.sortedByDescending { it.issues.size }
    }
}
