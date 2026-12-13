package com.example.secmon.ui

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.Score
import com.example.secmon.core.SafeMode
import com.example.secmon.core.SafeModeLogic
import com.example.secmon.detect.LanScanner
import com.example.secmon.model.Connection
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun levelColor(level: Int): Color = when (level) {
    0 -> Mx.Phosphor
    1 -> Mx.Info
    2 -> Mx.Amber
    else -> Mx.Bad
}

/** Home: security score, live status, network, quick actions and recent activity. */
@Composable
fun DashboardScreen(onNavigate: (String) -> Unit, onRequestPermissions: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val score by Score.state.collectAsState()
    val scoring by Score.busy.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()
    val net by AppGraph.netWatch.state.collectAsState()
    val scanOn by AppGraph.scanOn.collectAsState()
    val lanRunning by LanScanner.running.collectAsState()
    val lanProgress by LanScanner.progress.collectAsState()
    var sheet by remember { mutableStateOf<String?>(null) }
    val safe by SafeMode.state.collectAsState()
    var safeTick by remember { mutableStateOf(0L) }
    var suggestDismissed by remember { mutableStateOf(false) }
    LaunchedEffect(safe.active) {
        while (safe.active) { safeTick = System.currentTimeMillis(); delay(1000) }
    }
    val onboardPrefs = remember { ctx.getSharedPreferences("onboard", android.content.Context.MODE_PRIVATE) }
    var showWelcome by remember { mutableStateOf(!onboardPrefs.getBoolean("seen_v1", false)) }

    val threats = conns.count { it.flagged && !it.approved && it.endedAt == null }
    val active = conns.count { it.endedAt == null }
    val lanDevices = LanScanner.last.count { !it.self }

    LaunchedEffect(threats, lanRunning) { Score.refresh(ctx) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(45_000)
            Score.refresh(ctx)
        }
    }

    fun scanLan() {
        if (LanScanner.running.value) return
        Thread {
            try {
                LanScanner.scan(activity, AppGraph.sessions)
            } catch (_: Throwable) {
            }
            Score.refresh(ctx)
        }.also { it.isDaemon = true }.start()
    }

    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp, top = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("SecMon", color = Mx.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (threats > 0) Pill("$threats flagged", Mx.Bad) else Pill("no active threats", Mx.Phosphor)
            }

            // Safe Mode: always-visible hero button, the one-tap lockdown.
            Spacer(Modifier.height(12.dp))
            SafeModeHero(
                active = safe.active,
                elapsed = if (safe.active) SafeModeLogic.fmtElapsed((if (safeTick > 0) safeTick else System.currentTimeMillis()) - safe.sinceMs) else "",
                onClick = { sheet = "safe" }
            )
            // Street map: prominent entry that does not depend on the bottom bar.
            Spacer(Modifier.height(10.dp))
            ProCard(border = Mx.Phosphor.copy(alpha = 0.55f)) {
                Row(
                    Modifier.fillMaxWidth().helpClick("nav.map") { onNavigate("map") },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ProIcon("map", Mx.Phosphor, 30.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Street map", color = Mx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text("Tactical streets + buildings, 100 ft to 2 blocks, every signal positioned", color = Mx.Dim, fontSize = 12.sp)
                    }
                    Text("Open", color = Mx.Phosphor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            if (!safe.active && !suggestDismissed && SafeModeLogic.shouldSuggest(net.verdict, threats)) {
                Spacer(Modifier.height(8.dp))
                ProCard(border = Mx.Amber.copy(alpha = 0.6f)) {
                    Text("Unfamiliar or flagged surroundings", color = Mx.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (threats > 0) "$threats flagged source${if (threats == 1) "" else "s"} live right now. Safe Mode locks the phone down in one tap."
                        else "This network looks new or open. Safe Mode locks the phone down in one tap.",
                        color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
                    )
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProButton("Turn on Safe Mode", { SafeMode.enable(ctx); sheet = "safe" }, color = Mx.Amber, help = "safe.mode")
                        ProButton("Not now", { suggestDismissed = true }, color = Mx.Dim)
                    }
                }
            }

            if (showWelcome) {
                Spacer(Modifier.height(12.dp))
                ProCard(border = Mx.Phosphor.copy(alpha = 0.5f)) {
                    Text("Welcome to SecMon", color = Mx.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "SecMon watches this phone and the network around it, and keeps everything on the phone. " +
                            "The score below is a summary; tap any flagged item to see why. " +
                            "Wireless listening needs location permission because Android hides Wi-Fi names and Bluetooth results without it — SecMon does not upload your location.",
                        color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
                    )
                    Text(
                        "Start by turning Wireless on, approve the devices and apps you recognise so they stop costing points, and run the Self test for anything left.",
                        color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)
                    )
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProButton(if (scanOn) "Wireless is on" else "Turn on Wireless", {
                            if (!scanOn) { onRequestPermissions(); AppGraph.setScan(activity, true) }
                        }, help = "home.scan")
                        ProButton("Self test", { sheet = "test" }, color = Mx.Info, help = "home.test")
                        ProButton("Got it", {
                            showWelcome = false
                            onboardPrefs.edit().putBoolean("seen_v1", true).apply()
                        }, color = Mx.Dim)
                    }
                }
            }

            // score
            val r = score
            Spacer(Modifier.height(12.dp))
            ProCard(border = if (r != null) levelColor(r.level).copy(alpha = 0.5f) else Mx.Line) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreRing(r?.score ?: 0, if (r != null) levelColor(r.level) else Mx.Dim, Modifier.size(132.dp))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            r?.label ?: if (scoring) "Checking..." else "No score yet",
                            color = if (r != null) levelColor(r.level) else Mx.Dim, fontSize = 20.sp, fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            if (r == null) "Running the checks" else if (r.items.isEmpty()) "Everything checks out." else "${r.items.size} things cost points",
                            color = Mx.Dim, fontSize = 12.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        ProButton(if (scoring) "Checking..." else "Re-check", { Score.refresh(ctx) }, help = "home.score")
                    }
                }
                if (r != null && r.items.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    for (it in r.items.take(4)) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Text("${it.points}", color = Mx.Amber, fontSize = 12.sp, modifier = Modifier.width(34.dp))
                            Text(it.text, color = Mx.Text, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    Text("Open the Self test for fixes.", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }

            SectionTitle("Live")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatCard("Threats", "$threats", if (threats > 0) Mx.Bad else Mx.Phosphor, Modifier.weight(1f)) { onNavigate("timeline") }
                StatCard("LAN devices", "$lanDevices", Mx.Info, Modifier.weight(1f)) { onNavigate("radar") }
                StatCard("Active", "$active", Mx.Violet, Modifier.weight(1f)) { onNavigate("timeline") }
            }

            SectionTitle("Network")
            ProCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProIcon("net", if (net.kind == "NONE") Mx.Bad else Mx.Info, 28.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (net.kind == "NONE") "Offline" else "${net.kind} ${net.name}", color = Mx.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        if (net.kind != "NONE") Text("ip ${net.ip}   gateway ${net.gateway}", color = Mx.Dim, fontSize = 12.sp)
                    }
                    if (net.kind != "NONE") Pill(
                        if (net.verdict.contains("NEW gateway")) "new router" else if (net.vpn) "vpn" else "known",
                        if (net.verdict.contains("NEW gateway")) Mx.Amber else Mx.Phosphor
                    )
                }
                if (net.kind != "NONE" && net.verdict.isNotEmpty()) Text(net.verdict, color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }

            SectionTitle("Quick actions")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("net", if (lanRunning) "Scanning..." else "Scan LAN", if (lanRunning) lanProgress.take(34) else "find every device", Modifier.weight(1f), "home.lan") { scanLan() }
                ActionTile("radar", if (scanOn) "Wireless: on" else "Wireless: off", "Wi-Fi, BLE, NFC", Modifier.weight(1f), "home.scan") {
                    if (!scanOn) onRequestPermissions()
                    AppGraph.setScan(activity, !scanOn)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("check", "Self test", "every feature, with fixes", Modifier.weight(1f), "home.test") { sheet = "test" }
                ActionTile("term", "ADB", "pair, shell, locate", Modifier.weight(1f), "home.adb") { sheet = "adb" }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("packet", "Sniffer", "traffic by app", Modifier.weight(1f), "nav.sniffer") { onNavigate("sniffer") }
                ActionTile("doc", "Case file", "evidence, signed bundle", Modifier.weight(1f), "case.panel") { sheet = "case" }
            }

            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile("shield", "Vault", "everything saved, encrypted", Modifier.weight(1f), "vault.panel") { sheet = "vault" }
                ActionTile("map", "Network map", "approved devices", Modifier.weight(1f), "nav.radar") { onNavigate("radar") }
            }

            SectionTitle("Recent activity")
            val recent = conns.sortedByDescending { it.lastSeen }.take(5)
            if (recent.isEmpty()) Text("Nothing yet. Turn on Wireless to start listening.", color = Mx.Dim, fontSize = 13.sp)
            for (c in recent) ActivityRow(c) { onNavigate("timeline") }

            Spacer(Modifier.height(20.dp))
            val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?" }
            Text(
                "SecMon v$ver · offline-first · nothing leaves this phone unless you export or share it. Long-press anything for help.",
                color = Mx.Dim, fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProButton("Help index", { com.example.secmon.core.Help.indexOpen.value = true }, color = Mx.Dim, help = "home.help")
                if (!showWelcome) ProButton("Show welcome again", { showWelcome = true }, color = Mx.Dim)
            }
        }
        Sheet(sheet == "adb", { sheet = null }) { AdbPanel(onClose = { sheet = null }) }
        Sheet(sheet == "case", { sheet = null }) { CasePanel(onClose = { sheet = null }) }
        Sheet(sheet == "vault", { sheet = null }) { VaultPanel(onClose = { sheet = null }) }
        Sheet(sheet == "test", { sheet = null }) { SelfTestPanel(onClose = { sheet = null }) }
        Sheet(sheet == "safe", { sheet = null }) { SafeModeSheet(onClose = { sheet = null }) }
    }
}

@Composable
private fun StatCard(title: String, value: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(Mx.Panel).helpClick("home.tile", onClick).padding(12.dp)
    ) {
        Text(value, color = color, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(title, color = Mx.Dim, fontSize = 12.sp)
    }
}

@Composable
private fun ActionTile(icon: String, title: String, sub: String, modifier: Modifier, help: String, onClick: () -> Unit) {
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(Mx.Panel).helpClick(help, onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Mx.Phosphor.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            ProIcon(icon, Mx.Phosphor, 22.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = Mx.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(sub, color = Mx.Dim, fontSize = 11.sp, maxLines = 1)
        }
    }
}

@Composable
private fun ActivityRow(c: Connection, onClick: () -> Unit) {
    val col = if (c.flagged && c.endedAt == null) Mx.Bad else if (c.endedAt != null) Mx.Dim else if (c.approved) Mx.Phosphor else Mx.Amber
    Row(Modifier.fillMaxWidth().helpClick("home.tile", onClick).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(col))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(c.peer, color = Mx.Text, fontSize = 13.sp, maxLines = 1)
            Text("${c.source.name.lowercase()}  ${SimpleDateFormat("HH:mm", Locale.US).format(Date(c.lastSeen))}", color = Mx.Dim, fontSize = 11.sp)
        }
        Pill(if (c.endedAt != null) "ended" else if (c.flagged) "flagged" else if (c.approved) "approved" else "review", col)
    }
}


/** The big, always-visible Safe Mode button. Amber outline when off, filled red-amber with elapsed time when on. */
@Composable
private fun SafeModeHero(active: Boolean, elapsed: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val accent = if (active) Mx.Bad else Mx.Amber
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp)
            .shadow(10.dp, shape).clip(shape)
            .background(if (active) Mx.Bad.copy(alpha = 0.18f) else Mx.Panel)
            .border(2.dp, accent, shape)
            .semantics {
                role = Role.Button
                contentDescription = if (active) "Safe Mode is on, active for $elapsed. Tap to review or turn off."
                else "Safe Mode is off. Tap to lock down this phone for a threatening environment."
            }
            .helpClick("safe.mode", onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) { ProIcon("shield", accent, 28.dp) }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (active) "SAFE MODE ON · $elapsed" else "Safe Mode",
                color = if (active) Mx.Bad else Mx.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1
            )
            Text(
                if (active) "Bridge and scanning off. Tap for checklist or exit."
                else "One-tap lockdown for a threatening environment",
                color = Mx.Dim, fontSize = 12.sp, maxLines = 1
            )
        }
        Pill(if (active) "ON" else "OFF", accent)
    }
}

private class CheckRow(val label: String, val state: String, val ok: Boolean, val action: String, val intent: android.content.Intent?)

/** Live radio/privacy states Android will not let an app change silently, each with the settings jump. */
private fun safeChecklist(ctx: android.content.Context): List<CheckRow> {
    val wifi = ctx.getSystemService(android.net.wifi.WifiManager::class.java)
    val bt = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
    val nfc = android.nfc.NfcAdapter.getDefaultAdapter(ctx)
    val airplane = android.provider.Settings.Global.getInt(
        ctx.contentResolver, android.provider.Settings.Global.AIRPLANE_MODE_ON, 0
    ) == 1
    val locOn = com.example.secmon.geo.LocationTracker.servicesOn(ctx)
    val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
    val dndAccess = nm?.isNotificationPolicyAccessGranted == true
    val dndOn = (nm?.currentInterruptionFilter ?: 1) != android.app.NotificationManager.INTERRUPTION_FILTER_ALL
    fun intent(action: String) = android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    return listOf(
        CheckRow("Airplane mode", if (airplane) "on - radios silent" else "off", airplane, "Open",
            intent(android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS)),
        CheckRow("Wi-Fi", if (wifi?.isWifiEnabled == true) "on" else "off", wifi?.isWifiEnabled != true, "Panel",
            intent(android.provider.Settings.Panel.ACTION_WIFI)),
        CheckRow("Bluetooth", when { bt == null -> "not present"; bt.isEnabled -> "on"; else -> "off" },
            bt == null || !bt.isEnabled, "Open", intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)),
        CheckRow("NFC", when { nfc == null -> "not present"; nfc.isEnabled -> "on"; else -> "off" },
            nfc == null || !nfc.isEnabled, "Open", intent(android.provider.Settings.ACTION_NFC_SETTINGS)),
        CheckRow("Location services", if (locOn) "on" else "off", !locOn, "Open",
            intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)),
        CheckRow("Do Not Disturb", when { dndOn -> "on"; dndAccess -> "allowed, currently off"; else -> "needs policy access" },
            dndOn, if (dndAccess) "Open" else "Allow",
            intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
    )
}

@Composable
private fun SafeModeSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val safe by SafeMode.state.collectAsState()
    var tick by remember { mutableStateOf(System.currentTimeMillis()) }
    var restore by remember { mutableStateOf(true) }
    var holding by remember { mutableStateOf(false) }
    LaunchedEffect(safe.active) {
        while (safe.active) { tick = System.currentTimeMillis(); delay(1000) }
    }
    Column(
        Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).size(width = 40.dp, height = 4.dp)
                .clip(RoundedCornerShape(50)).background(Mx.Dim.copy(alpha = 0.55f))
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProIcon("shield", if (safe.active) Mx.Bad else Mx.Amber, 30.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (safe.active) "Safe Mode ON · ${SafeModeLogic.fmtElapsed(tick - safe.sinceMs)}" else "Safe Mode",
                    color = Mx.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold
                )
                Text(
                    "SecMon lockdown for a threatening environment. Not Android's diagnostic Safe Mode.",
                    color = Mx.Dim, fontSize = 12.sp
                )
            }
            TextButton(help = "close", onClick = onClose) { Text("Done", color = Mx.Phosphor, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
        }

        if (!safe.active) {
            Text("Turning it on will:", color = Mx.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            val prior = SafeModeLogic.Prior(
                bridgeOn = AppGraph.bridgeOn.value, scanOn = AppGraph.scanOn.value,
                snifferOn = com.example.secmon.net.SnifferState.running.value
            )
            for (line in SafeModeLogic.enablePlan(prior)) {
                Text("•  $line", color = Mx.Dim, fontSize = 12.sp)
            }
            Text(
                "Android does not let any app flip radios or airplane mode silently, so those stay a guided checklist below. " +
                    "Safe Mode stays on across restarts until you hold-to-confirm exit here.",
                color = Mx.Dim, fontSize = 12.sp
            )
            Box(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp))
                    .background(Mx.Amber.copy(alpha = 0.18f)).border(2.dp, Mx.Amber, RoundedCornerShape(16.dp))
                    .semantics { role = Role.Button; contentDescription = "Turn on Safe Mode lockdown now" }
                    .helpClick("safe.mode") { SafeMode.enable(ctx) }
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text("Turn on Safe Mode", color = Mx.Amber, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            for (line in safe.log) Text("•  $line", color = Mx.Dim, fontSize = 12.sp)
        }

        SectionTitle("Guided checklist")
        Text("Live state. Green means already in the safer position.", color = Mx.Dim, fontSize = 11.sp)
        for (row in safeChecklist(ctx)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Mx.Panel)
                    .border(1.dp, Mx.Line.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (row.ok) Mx.Phosphor else Mx.Amber))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(row.label, color = Mx.Text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(row.state, color = Mx.Dim, fontSize = 11.sp)
                }
                ProButton(row.action, {
                    row.intent?.let { runCatching { ctx.startActivity(it) } }
                }, color = Mx.Info, help = "safe.checklist")
            }
        }

        if (safe.active) {
            SectionTitle("Exit")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProButton(if (restore) "Restore prior: on" else "Restore prior: off", { restore = !restore },
                    color = if (restore) Mx.Phosphor else Mx.Dim, help = "safe.exit")
                Text(
                    SafeModeLogic.restorePlan(safe.prior).joinToString("; "),
                    color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.weight(1f)
                )
            }
            Box(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (holding) Mx.Bad.copy(alpha = 0.3f) else Mx.Bad.copy(alpha = 0.14f))
                    .border(2.dp, Mx.Bad, RoundedCornerShape(16.dp))
                    .semantics { role = Role.Button; contentDescription = "Hold to turn off Safe Mode" }
                    .pointerInput(restore) {
                        detectTapGestures(onPress = {
                            holding = true
                            val released = kotlinx.coroutines.withTimeoutOrNull(1500) { tryAwaitRelease() } != null
                            holding = false
                            if (!released) {
                                SafeMode.disable(ctx, restore, activity)
                                onClose()
                            }
                        })
                    }
                    .padding(14.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (holding) "Keep holding…" else "Hold to turn off Safe Mode",
                    color = Mx.Bad, fontSize = 16.sp, fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
