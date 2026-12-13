package com.example.secmon.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.secmon.AppGraph
import com.example.secmon.forensic.CaseStore
import com.example.secmon.forensic.Vault
import com.example.secmon.geo.Geo
import com.example.secmon.geo.LocationTracker
import com.example.secmon.net.SnifferState
import com.example.secmon.net.SnifferVpnService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.concurrent.thread

/** Pure decisions for Safe Mode, kept separate so they can be unit-tested without Android. */
object SafeModeLogic {
    data class Prior(
        val bridgeOn: Boolean = false,
        val scanOn: Boolean = false,
        val snifferOn: Boolean = false,
        val dndFilter: Int = -1
    )

    /** What turning Safe Mode on will do, given what was running. */
    fun enablePlan(p: Prior): List<String> {
        val out = ArrayList<String>()
        out.add("Vault snapshot + case note with time and place")
        out.add(if (p.bridgeOn) "Stop the Termux Bridge server" else "Bridge already off")
        out.add("Close classic ADB (port 5555) if paired")
        out.add(if (p.snifferOn) "Stop the sniffer VPN" else "Sniffer already off")
        out.add(if (p.scanOn) "Pause wireless scanning" else "Wireless scanning already off")
        out.add("Do Not Disturb on (if SecMon has policy access)")
        out.add("Guided checklist for Wi-Fi, Bluetooth, NFC, airplane mode and location")
        return out
    }

    /** What turning Safe Mode off restores, when restore is chosen. */
    fun restorePlan(p: Prior): List<String> {
        val out = ArrayList<String>()
        if (p.bridgeOn) out.add("Restart the Termux Bridge")
        if (p.scanOn) out.add("Resume wireless scanning")
        if (p.dndFilter >= 0) out.add("Restore the previous Do Not Disturb setting")
        if (out.isEmpty()) out.add("Nothing was running before, so nothing to restore")
        out.add("Sniffer and ADB stay off until you start them again")
        return out
    }

    fun fmtElapsed(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${sec}s"
            else -> "${sec}s"
        }
    }

    /** Suggest Safe Mode on a new/open network or when something flagged is live. */
    fun shouldSuggest(verdict: String, flaggedLive: Int): Boolean =
        flaggedLive > 0 || verdict.contains("NEW", ignoreCase = true) ||
            verdict.contains("open", ignoreCase = true) || verdict.contains("unknown", ignoreCase = true)
}

/**
 * Safe Mode: a one-tap lockdown profile for entering a potentially threatening environment.
 * Not Android's diagnostic Safe Mode. SecMon is not root or device owner, so it does everything
 * an app can do itself (Bridge off, ADB 5555 closed, sniffer stopped, scanning paused, snapshot
 * taken, DND if allowed) and guides the rest (radios, airplane mode) with a live checklist.
 * State persists across restarts; turning it off is deliberate (hold-to-confirm in the UI).
 */
object SafeMode {
    data class State(
        val active: Boolean = false,
        val sinceMs: Long = 0L,
        val prior: SafeModeLogic.Prior = SafeModeLogic.Prior(),
        val log: List<String> = emptyList()
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var appCtx: Context? = null
    private const val CHANNEL = "safe_mode"
    private const val NOTE_ID = 4712

    fun attach(ctx: Context) {
        appCtx = ctx.applicationContext
        val p = prefs(ctx)
        val st = State(
            active = p.getBoolean("active", false),
            sinceMs = p.getLong("since", 0L),
            prior = SafeModeLogic.Prior(
                bridgeOn = p.getBoolean("prior_bridge", false),
                scanOn = p.getBoolean("prior_scan", false),
                snifferOn = p.getBoolean("prior_sniffer", false),
                dndFilter = p.getInt("prior_dnd", -1)
            ),
            log = p.getString("log", "").orEmpty().lines().filter { it.isNotEmpty() }
        )
        _state.value = st
        if (st.active) {
            // Re-assert the lockdown after a restart: Bridge and scanning stay off.
            runCatching { AppGraph.setBridge(false) }
            runCatching { AppGraph.pauseScan() }
            notify(ctx, st)
        }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("safe_mode", Context.MODE_PRIVATE)

    private fun save(ctx: Context, st: State) {
        prefs(ctx).edit()
            .putBoolean("active", st.active)
            .putLong("since", st.sinceMs)
            .putBoolean("prior_bridge", st.prior.bridgeOn)
            .putBoolean("prior_scan", st.prior.scanOn)
            .putBoolean("prior_sniffer", st.prior.snifferOn)
            .putInt("prior_dnd", st.prior.dndFilter)
            .putString("log", st.log.joinToString("\n"))
            .apply()
        _state.value = st
    }

    fun enable(ctx: Context): State {
        if (_state.value.active) return _state.value
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val prior = SafeModeLogic.Prior(
            bridgeOn = AppGraph.bridgeOn.value,
            scanOn = AppGraph.scanOn.value,
            snifferOn = SnifferState.running.value,
            dndFilter = nm?.currentInterruptionFilter ?: -1
        )
        val log = ArrayList<String>()
        val now = System.currentTimeMillis()
        log.add("Safe Mode on at ${CaseStore.iso(now)}")

        // Evidence first, while everything is still as it was.
        thread(isDaemon = true, name = "safemode-snapshot") {
            runCatching {
                Vault.init(ctx)
                val n = Vault.snapshot(ctx)
                CaseStore.init(ctx)
                val fix = LocationTracker.fix.value
                val where = fix?.let { " at ${Geo.fmtCoord(it.lat, it.lon)} (${Geo.plusCode(it.lat, it.lon)})" } ?: ""
                if (CaseStore.activeId.value != null) {
                    CaseStore.note("Safe Mode entered$where. Vault snapshot items: $n.", "SecMon Safe Mode")
                }
                DebugLog.d("safemode", "snapshot items=$n$where")
            }
        }
        log.add("Vault snapshot started; case note logged if a case is open")

        // Stop the remote-control surfaces.
        runCatching { AdbPair.closeTcp(ctx) }
        log.add("Closing classic ADB port 5555 (if paired)")
        if (prior.snifferOn) {
            runCatching {
                ctx.startService(Intent(ctx, SnifferVpnService::class.java).setAction(SnifferVpnService.ACTION_STOP))
            }
            log.add("Sniffer VPN stopped")
        }
        if (prior.scanOn) {
            runCatching { AppGraph.pauseScan() }
            log.add("Wireless scanning paused")
        }
        // DND only works with policy access; the checklist guides granting it otherwise.
        if (nm != null && nm.isNotificationPolicyAccessGranted) {
            runCatching { nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
            log.add("Do Not Disturb on (priority only)")
        } else {
            log.add("Do Not Disturb needs policy access - see checklist")
        }
        // Bridge last, delayed, so a CLI caller still gets its reply before the socket closes.
        if (prior.bridgeOn) {
            thread(isDaemon = true, name = "safemode-bridge") {
                Thread.sleep(600)
                runCatching { AppGraph.setBridge(false) }
            }
            log.add("Termux Bridge stopping")
        } else {
            log.add("Bridge was already off")
        }

        val st = State(active = true, sinceMs = now, prior = prior, log = log)
        save(ctx, st)
        notify(ctx, st)
        DebugLog.d("safemode", "enabled; prior=$prior")
        return st
    }

    fun disable(ctx: Context, restore: Boolean, activity: android.app.Activity? = null): State {
        val cur = _state.value
        if (!cur.active) return cur
        val log = ArrayList(cur.log)
        log.add("Safe Mode off at ${CaseStore.iso(System.currentTimeMillis())} after ${SafeModeLogic.fmtElapsed(System.currentTimeMillis() - cur.sinceMs)}")
        if (restore) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (cur.prior.dndFilter >= 0 && nm != null && nm.isNotificationPolicyAccessGranted) {
                runCatching { nm.setInterruptionFilter(cur.prior.dndFilter) }
                log.add("Do Not Disturb restored")
            }
            if (cur.prior.scanOn) {
                runCatching { if (activity != null) AppGraph.setScan(activity, true) else AppGraph.resumeScan() }
                log.add("Wireless scanning resumed")
            }
            if (cur.prior.bridgeOn) {
                runCatching { AppGraph.setBridge(true) }
                log.add("Termux Bridge restarted")
            }
        } else {
            log.add("Prior state not restored (your choice)")
        }
        runCatching {
            CaseStore.init(ctx)
            if (CaseStore.activeId.value != null) CaseStore.note("Safe Mode exited. Restore prior state: $restore.", "SecMon Safe Mode")
        }
        val st = State(active = false, sinceMs = 0L, prior = SafeModeLogic.Prior(), log = log.takeLast(20))
        save(ctx, st)
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTE_ID) }
        DebugLog.d("safemode", "disabled restore=$restore")
        return st
    }

    fun statusText(): String {
        val st = _state.value
        if (!st.active) return "Safe Mode: off\nTurn on: safemode on (stops Bridge, closes ADB 5555, pauses scanning, snapshot first)"
        val el = SafeModeLogic.fmtElapsed(System.currentTimeMillis() - st.sinceMs)
        return "Safe Mode: ON for $el (since ${CaseStore.iso(st.sinceMs)})\n" +
            st.log.joinToString("\n") { "  $it" } +
            "\nTurn off in the app (hold-to-confirm) or: safemode off"
    }

    /** Persistent, low-key notification while active, so the state is visible outside the app. */
    private fun notify(ctx: Context, st: State) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Safe Mode", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Shows while SecMon Safe Mode lockdown is active" }
            )
            val open = PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, Class.forName("com.example.secmon.ui.MainActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("Safe Mode is ON")
                .setContentText("Bridge and scanning off. Tap to review the checklist or turn it off.")
                .setOngoing(true)
                .setContentIntent(open)
                .build()
            nm.notify(NOTE_ID, n)
        }
    }
}
