package com.example.secmon.forensic

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import com.example.secmon.AppGraph
import com.example.secmon.core.AdbPair
import com.example.secmon.core.SelfTest
import com.example.secmon.detect.LanScanner
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Collects a logical snapshot of this phone into the open case. Every item is saved as its own file with a SHA-256,
 * a record of how it was obtained, and a chain-of-custody entry. Nothing is modified on the device.
 */
object Acquire {
    val status = MutableStateFlow("")
    val busy = MutableStateFlow(false)

    fun artifactDir(ctx: Context, caseId: String): File = File(ctx.filesDir, "cases/$caseId/artifacts").also { it.mkdirs() }

    fun fileSha(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return CaseStore.hex(md.digest())
    }

    private var counter = 0
    private fun save(ctx: Context, caseId: String, name: String, how: String, text: String): Boolean {
        counter++
        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val f = File(artifactDir(ctx, caseId), "%02d-%s".format(counter, safe))
        f.writeText(text)
        val size = f.length()
        val item = Vault.ingest(ctx, f, "artifact", f.name, caseId, how, deleteSource = true)
        CaseStore.addArtifact(f.name, "vault:${item.sha}", item.sha, size, how, caseId)
        CaseStore.custody("SecMon", "artifact collected", "${f.name} sha256=${item.sha} size=$size via=$how", caseId)
        return true
    }

    fun start(ctx: Context, useAdb: Boolean, done: ((String) -> Unit)? = null) {
        if (!busy.compareAndSet(false, true)) { done?.invoke("An acquisition is already running."); return }
        val app = ctx.applicationContext
        Thread {
            var msg: String
            try {
                val cid = CaseStore.activeId.value ?: throw IllegalStateException("No open case. Open a case first.")
                counter = CaseStore.count("artifacts", cid)
                CaseStore.custody("SecMon", "acquisition started", "adb=${useAdb}", cid)
                var n = 0

                status.value = "device and security state"
                save(app, cid, "device.txt", "Build and PackageManager", deviceText(app)); n++

                status.value = "installed apps and permissions"
                save(app, cid, "packages.csv", "PackageManager (signing certificates, permissions, installer)", packagesCsv(app)); n++

                status.value = "network and devices"
                save(app, cid, "network.txt", "NetWatcher, LanScanner, SessionManager", networkText()); n++

                status.value = "self test"
                save(app, cid, "selftest.txt", "SelfTest.run", SelfTest.render(SelfTest.run(app, false))); n++

                if (useAdb) {
                    var failed = 0
                    for ((name, cmd) in ADB_STEPS) {
                        status.value = "adb: $name"
                        val latch = CountDownLatch(1)
                        var out = ""
                        AdbPair.execOn(app, null, cmd) { out = it; latch.countDown() }
                        if (!latch.await(60, TimeUnit.SECONDS)) out = "timed out after 60 s"
                        val bad = out.startsWith("Failed") || out.startsWith("busy") || out.contains("No ADB", true) || out.contains("not connected", true) || out.contains("timed out")
                        if (bad && out.length < 400) {
                            failed++
                            CaseStore.custody("SecMon", "adb step failed", "$name: ${out.take(120)}", cid)
                            if (failed >= 2 && n <= 4) { CaseStore.custody("SecMon", "adb collection stopped", "ADB is not linked. Run [adb] pair first", cid); break }
                            continue
                        }
                        save(app, cid, "adb-$name.txt", "adb shell $cmd", "# adb shell $cmd\n# collected ${CaseStore.iso(System.currentTimeMillis())}\n$out"); n++
                    }
                }
                CaseStore.custody("SecMon", "acquisition finished", "$n artifacts", cid)
                msg = "Collected $n artifacts into the case."
            } catch (e: Throwable) {
                msg = "Acquisition stopped: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            } finally {
                busy.value = false
            }
            status.value = msg
            done?.invoke(msg)
        }.also { it.isDaemon = true }.start()
    }

    private val ADB_STEPS = listOf(
        "props" to "getprop",
        "settings" to "settings list global; settings list secure; settings list system",
        "packages" to "pm list packages -f -i -U",
        "accessibility" to "dumpsys accessibility",
        "device-admin" to "dumpsys device_policy",
        "accounts" to "dumpsys account",
        "tcp-udp" to "cat /proc/net/tcp /proc/net/tcp6 /proc/net/udp /proc/net/udp6",
        "ip" to "ip addr; ip route; ip neigh",
        "wifi" to "dumpsys wifi | head -200",
        "netstats" to "dumpsys netstats",
        "overlay-apps" to "cmd appops query-op SYSTEM_ALERT_WINDOW allow",
        "install-unknown" to "cmd appops query-op REQUEST_INSTALL_PACKAGES allow",
        "battery" to "dumpsys battery; uptime; df",
        "crash-log" to "logcat -d -b crash",
        "log-tail" to "logcat -d -t 800",
        "downloads" to "ls -la /sdcard/Download"
    )

    private fun deviceText(ctx: Context) = buildString {
        append("manufacturer: ${Build.MANUFACTURER}\nmodel: ${Build.MODEL}\ndevice: ${Build.DEVICE}\nproduct: ${Build.PRODUCT}\n")
        append("android: ${Build.VERSION.RELEASE} (sdk ${Build.VERSION.SDK_INT})\nsecurity patch: ${Build.VERSION.SECURITY_PATCH}\n")
        append("build: ${Build.DISPLAY}\nfingerprint: ${Build.FINGERPRINT}\nbootloader: ${Build.BOOTLOADER}\nhardware: ${Build.HARDWARE}\n")
        append("abis: ${Build.SUPPORTED_ABIS.joinToString()}\ntags: ${Build.TAGS}\ntype: ${Build.TYPE}\n")
        append("time utc: ${CaseStore.iso(System.currentTimeMillis())}\ntime zone: ${java.util.TimeZone.getDefault().id}\n")
        append("uptime ms: ${android.os.SystemClock.elapsedRealtime()}\n")
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        append("collector: SecMon $ver\n")
    }

    private fun packagesCsv(ctx: Context): String {
        val pm = ctx.packageManager
        val sb = StringBuilder("package,version,target_sdk,system,installer,first_install,last_update,signer_sha256,dangerous_granted\n")
        val flags = PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
        val list = if (Build.VERSION.SDK_INT >= 33) pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
        else @Suppress("DEPRECATION") pm.getInstalledPackages(flags)
        for (p in list.sortedBy { it.packageName }) {
            val ai = p.applicationInfo
            val sys = ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val installer = try {
                if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(p.packageName).installingPackageName else @Suppress("DEPRECATION") pm.getInstallerPackageName(p.packageName)
            } catch (_: Throwable) { null }
            val sig = try {
                val s = if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners?.firstOrNull() else null
                if (s != null) CaseStore.hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray())) else ""
            } catch (_: Throwable) { "" }
            val granted = ArrayList<String>()
            val req = p.requestedPermissions
            val fl = p.requestedPermissionsFlags
            if (req != null && fl != null) for (i in req.indices) {
                if ((fl[i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0 && DANGEROUS.any { req[i].endsWith(it) }) granted.add(req[i].substringAfterLast('.'))
            }
            sb.append("${p.packageName},${p.versionName ?: ""},${ai?.targetSdkVersion ?: 0},$sys,${installer ?: ""},${CaseStore.iso(p.firstInstallTime)},${CaseStore.iso(p.lastUpdateTime)},$sig,${granted.joinToString(" ")}\n")
        }
        return sb.toString()
    }

    private val DANGEROUS = listOf(
        "CAMERA", "RECORD_AUDIO", "ACCESS_FINE_LOCATION", "ACCESS_BACKGROUND_LOCATION", "READ_SMS", "SEND_SMS", "READ_CONTACTS", "READ_CALL_LOG",
        "READ_PHONE_STATE", "READ_EXTERNAL_STORAGE", "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "BODY_SENSORS", "SYSTEM_ALERT_WINDOW", "BIND_ACCESSIBILITY_SERVICE", "QUERY_ALL_PACKAGES"
    )

    private fun networkText() = buildString {
        val n = AppGraph.netWatch.state.value
        append("network: ${n.kind} ${n.name}\nverdict: ${n.verdict}\nip: ${n.ip}\ngateway: ${n.gateway}\ndns: ${n.dns}\nvpn: ${n.vpn}\nvalidated: ${n.validated}\n\n")
        append("LAN scan: ${LanScanner.lastSummary}\n")
        append(LanScanner.render(LanScanner.last))
        append("\n\nconnections:\n")
        for (c in AppGraph.sessions.connections.value.sortedBy { it.startedAt }) {
            append("${CaseStore.iso(c.startedAt)} ${c.source} ${c.peer} approved=${c.approved} ended=${c.endedAt != null} flag=${c.flagReason ?: "-"}\n")
        }
    }
}
