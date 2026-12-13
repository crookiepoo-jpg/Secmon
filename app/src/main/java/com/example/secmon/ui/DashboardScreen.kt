package com.example.secmon.ui

import android.app.Activity
import androidx.compose.foundation.background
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
