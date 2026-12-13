package com.example.secmon

import android.app.Activity
import android.content.Context
import com.example.secmon.cli.*
import com.example.secmon.core.DebugLog
import com.example.secmon.core.SelfHealer
import com.example.secmon.core.SessionManager
import com.example.secmon.core.UpdateChannel
import com.example.secmon.detect.AppAuditor
import com.example.secmon.geo.LocationTracker
import com.example.secmon.geo.Sightings
import com.example.secmon.detect.IntegrityChecker
import com.example.secmon.detect.NetAuditor
import com.example.secmon.detect.NetWatcher
import com.example.secmon.model.Source
import com.example.secmon.scan.NfcWatcher
import com.example.secmon.scan.SignalScanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.concurrent.thread

object AppGraph {
    val sessions = SessionManager()
    lateinit var registry: CommandRegistry
    lateinit var consoleSession: String
    private lateinit var appCtx: Context
    lateinit var scanner: SignalScanner
    lateinit var nfc: NfcWatcher
    lateinit var cli: CliServer
    lateinit var netWatch: NetWatcher
    private lateinit var net: NetAuditor
    private lateinit var apps: AppAuditor

    val scanOn = MutableStateFlow(false)
    val bridgeOn = MutableStateFlow(false)

    fun init(ctx: Context) {
        if (::registry.isInitialized) return
        appCtx = ctx.applicationContext
        com.example.secmon.core.Guard.install(ctx)
        DebugLog.attach(ctx)
        com.example.secmon.core.Help.attach(ctx)
        com.example.secmon.core.PerfAudit.attach(ctx)
        sessions.attach(ctx)
        Sightings.attach(ctx)
        com.example.secmon.geo.TileLayer.attach(ctx)
        LocationTracker.start(ctx)
        scanner = SignalScanner(ctx, sessions)
        nfc = NfcWatcher(sessions)
        net = NetAuditor(ctx)
        netWatch = NetWatcher(ctx, sessions).also { it.start() }
        apps = AppAuditor(ctx)
        registry = CommandRegistry(sessions)
        cli = CliServer(ctx, sessions, registry)
        registry.apply {
            register(com.example.secmon.cli.Safe(IntegrityCheckCmd(ctx))); register(com.example.secmon.cli.Safe(NetStatusCmd(ctx)))
            register(com.example.secmon.cli.Safe(ConnListCmd(sessions))); register(com.example.secmon.cli.Safe(ConnApproveCmd(sessions)))
            register(com.example.secmon.cli.Safe(ConnShowCmd(sessions))); register(com.example.secmon.cli.Safe(ConnEndCmd(sessions))); register(com.example.secmon.cli.Safe(ConnBlockCmd(sessions)))
            register(com.example.secmon.cli.Safe(SniffStatusCmd())); register(com.example.secmon.cli.Safe(SniffDnsCmd())); register(com.example.secmon.cli.Safe(SniffAppsCmd()))
            register(com.example.secmon.cli.Safe(ScanStatusCmd(sessions))); register(com.example.secmon.cli.Safe(NetAuditCmd(net))); register(com.example.secmon.cli.Safe(PermsAuditCmd(apps)))
            register(com.example.secmon.cli.Safe(NfcServicesCmd(ctx))); register(com.example.secmon.cli.Safe(BundleStatusCmd(ctx))); register(com.example.secmon.cli.Safe(CliTokenCmd(cli))); register(com.example.secmon.cli.Safe(PerfCmd(ctx))); register(com.example.secmon.cli.Safe(AdbInfoCmd())); register(com.example.secmon.cli.Safe(AdbPromptCmd(ctx))); register(com.example.secmon.cli.Safe(AdbPairCmd(ctx))); register(com.example.secmon.cli.Safe(AdbRunCmd(ctx))); register(com.example.secmon.cli.Safe(AdbScanCmd(ctx))); register(com.example.secmon.cli.Safe(AdbLocateCmd(ctx))); register(com.example.secmon.cli.Safe(MapKeyCmd(ctx))); register(com.example.secmon.cli.Safe(MapBaseCmd())); register(com.example.secmon.cli.Safe(HelpCmd())); register(com.example.secmon.cli.Safe(LanScanCmd(ctx, sessions))); register(com.example.secmon.cli.Safe(LanListCmd())); register(com.example.secmon.cli.Safe(BleTrackCmd(ctx))); register(com.example.secmon.cli.Safe(BleStatusCmd())); register(com.example.secmon.cli.Safe(BleStopCmd(ctx)))
            register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseNewCmd())); register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseStatusCmd())); register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseListCmd()))
            register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseNoteCmd())); register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseAcquireCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseVerifyCmd()))
            register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseBundleCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseSearchCmd())); register(com.example.secmon.cli.Safe(com.example.secmon.cli.CaseCloseCmd()))
            register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultStatusCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultListCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultSearchCmd(ctx)))
            register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultVerifyCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultExportCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultImportCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultSnapshotCmd(ctx))); register(com.example.secmon.cli.Safe(com.example.secmon.cli.VaultPruneCmd(ctx)))
            register(com.example.secmon.cli.Safe(SelfTestCmd(ctx))); register(com.example.secmon.cli.Safe(CrashCmd())); register(com.example.secmon.cli.Safe(com.example.secmon.cli.SafeModeCmd(ctx)))
        }
        consoleSession = sessions.open(Source.IN_APP, "in-app console")
        IntegrityChecker(ctx).run().filter { it.value }.forEach { (k, _) ->
            if (k == "patch_older_than_180d") {
                val age = com.example.secmon.core.PatchAge.ageDays(android.os.Build.VERSION.SECURITY_PATCH)
                sessions.open(
                    Source.ROOT, k,
                    flagReason = "security patch ${android.os.Build.VERSION.SECURITY_PATCH}" +
                        (age?.let { ", ${com.example.secmon.core.PatchAge.describe(it)}" } ?: ""),
                    details = mapOf(
                        "patch" to android.os.Build.VERSION.SECURITY_PATCH,
                        "device" to "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                        "what to do" to "Check Settings > Software update. If it says up to date, the maker has ended support and no newer patch exists. " +
                            "Keep apps updated through Play, turn on Auto Blocker (Samsung) or Play Protect, keep banking and other sensitive apps off this phone if you can, " +
                            "and use a strong screen lock. Tap approve to accept this risk: the flag stays visible but stops costing score."
                    )
                )
            } else {
                sessions.open(if (k.startsWith("adb") || k == "developer_options_on") Source.ADB else Source.ROOT, k, flagReason = k)
            }
        }
        audit()
        com.example.secmon.core.SafeMode.attach(ctx)
        SelfHealer.start(ctx)
        UpdateChannel.check(ctx)
    }

    /** Refreshes every live source: signals, network, location, audits and the update feed. */
    fun refreshAll() {
        Sightings.invalidate()
        runCatching { netWatch.refreshNow() }
        runCatching { scanner.scanNow() }
        runCatching { LocationTracker.restart(appCtx) }
        audit()
        UpdateChannel.check(appCtx)
        DebugLog.d("app", "manual refresh of all sources")
    }

    /** Re-runs the network and app audits and mirrors their findings into the connection list. */
    fun audit() {
        thread(isDaemon = true) {
            runCatching {
                val netFindings = net.run().filter { it.suspicious }
                netFindings.forEach { f ->
                    if (sessions.findActive(Source.NET, f.key) == null)
                        sessions.open(Source.NET, f.key, f.detail, mapOf("check" to f.key, "detail" to f.detail))
                }
                sessions.endMissing(Source.NET, netFindings.map { it.key }.toSet())
            }
            runCatching {
                val appFindings = apps.run().filter { it.highRisk }
                appFindings.forEach { f ->
                    if (sessions.findActive(Source.APP, f.label) == null)
                        sessions.open(
                            Source.APP, f.label, f.issues.joinToString("; "),
                            mapOf("package" to f.pkg, "issues" to f.issues.joinToString("; "))
                        )
                }
                sessions.endMissing(Source.APP, appFindings.map { it.label }.toSet())
            }
        }
    }

    fun setScan(activity: Activity, on: Boolean) {
        if (on) {
            scanner.start(); nfc.enable(activity)
        } else {
            scanner.stop(); nfc.disable(activity)
        }
        LocationTracker.hold(appCtx, "scan", on)
        scanOn.value = on
    }

    /** Pause scanning without an Activity (Safe Mode / restart re-assert). NFC reader mode needs an Activity, so it just stays as-is. */
    fun pauseScan() {
        runCatching { scanner.stop() }
        LocationTracker.hold(appCtx, "scan", false)
        scanOn.value = false
    }

    fun resumeScan() {
        runCatching { scanner.start() }
        LocationTracker.hold(appCtx, "scan", true)
        scanOn.value = true
    }

    fun setBridge(on: Boolean) {
        if (on) cli.start() else cli.stop()
        bridgeOn.value = cli.running
    }
}
