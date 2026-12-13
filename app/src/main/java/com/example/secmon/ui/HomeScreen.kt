package com.example.secmon.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.DebugLog
import com.example.secmon.core.UpdateChannel
import com.example.secmon.core.fmtTime
import com.example.secmon.model.ConnState
import com.example.secmon.model.Connection
import com.example.secmon.model.Source

// Status colors stay fixed so they never get confused with the green theme.
val Green = Color(0xFF2ECC71)
val Blue = Color(0xFF3498DB)
val Red = Color(0xFFE74C3C)

fun ConnState.color() = when (this) {
    ConnState.ACTIVE_UNASSESSED -> Green
    ConnState.APPROVED_ACCESSED -> Blue
    ConnState.ENDED -> Red
}

fun ConnState.label() = when (this) {
    ConnState.ACTIVE_UNASSESSED -> "ACTIVE"
    ConnState.APPROVED_ACCESSED -> "APPROVED"
    ConnState.ENDED -> "ENDED"
}

private val FILTERS = listOf("ALL", "SHELL", "NET", "MY NETS", "BLE/NFC", "OTHER")

private fun matches(c: Connection, f: String) = when (f) {
    "SHELL" -> c.source in setOf(Source.ADB, Source.TERMUX, Source.SHIZUKU, Source.ROOT, Source.IN_APP)
    "NET" -> c.source in setOf(Source.VPN_FLOW, Source.WIFI, Source.NET, Source.LAN)
    "MY NETS" -> c.source == Source.WIFI && c.details.containsKey("verdict")
    "BLE/NFC" -> c.source in setOf(Source.BLE, Source.NFC)
    "OTHER" -> c.source in setOf(Source.SENSOR, Source.APP)
    else -> true
}

@Composable
fun HomeScreen(onRequestPermissions: () -> Unit, onOpenSniffer: () -> Unit, onOpenMap: () -> Unit, onOpenLog: () -> Unit) {
    val activity = LocalContext.current as Activity
    val conns by AppGraph.sessions.connections.collectAsState()
    val scanOn by AppGraph.scanOn.collectAsState()
    val bridgeOn by AppGraph.bridgeOn.collectAsState()
    var filter by remember { mutableStateOf("ALL") }
    var tapCount by remember { mutableStateOf(0) }
    var lastTap by remember { mutableStateOf(0L) }
    var updDismissed by remember { mutableStateOf(false) }
    var stateFilter by remember { mutableStateOf<ConnState?>(null) }
    val netSnap by AppGraph.netWatch.state.collectAsState()
    var selected by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var adbOpen by remember { mutableStateOf(false) }
    var testOpen by remember { mutableStateOf(false) }
    val lanRunning by com.example.secmon.detect.LanScanner.running.collectAsState()
    val lanProgress by com.example.secmon.detect.LanScanner.progress.collectAsState()
    LaunchedEffect(lanProgress) { if (lanRunning) output = lanProgress }
    val clip = LocalContext.current

    fun run() {
        if (input.isBlank()) return
        output = AppGraph.registry.execute(input, AppGraph.consoleSession)
        input = ""
    }

    val shown = remember(conns, filter, stateFilter) {
        conns.filter { matches(it, filter) && (stateFilter == null || it.state == stateFilter) }
            .sortedWith(compareByDescending<Connection> { it.flagged && it.endedAt == null }.thenByDescending { it.lastSeen })
    }
    val sel = conns.firstOrNull { it.id == selected }

    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        MatrixRain(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)
        ) {
            Text(
                "> SECMON_", style = MaterialTheme.typography.titleLarge, color = Mx.Phosphor,
                modifier = Modifier.clickable {
                    val now = System.currentTimeMillis()
                    tapCount = if (now - lastTap > 1500) 1 else tapCount + 1
                    lastTap = now
                    if (tapCount >= 5) { tapCount = 0; onOpenLog() }
                }
            )
            val crashedLast by DebugLog.crashedLastRun.collectAsState()
            val upd by UpdateChannel.available.collectAsState()
            if (crashedLast) {
                Banner("SecMon closed unexpectedly last time.", Mx.Amber, "[send report]", {
                    openUrl(activity, DebugLog.issueUrl(activity))
                }, "[dismiss]", { DebugLog.crashedLastRun.value = false })
            }
            val u = upd
            if (u != null && !updDismissed) {
                Banner("Update ${u.tag} available (you have ${UpdateChannel.current(activity)})", Mx.Phosphor, "[view]", {
                    openUrl(activity, u.url)
                }, "[later]", { updDismissed = true })
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(help = "nav.sniffer", onClick = onOpenSniffer, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[sniffer]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "nav.map", onClick = onOpenMap, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[map]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "home.scan", 
                    onClick = {
                        if (!scanOn) onRequestPermissions()
                        AppGraph.setScan(activity, !scanOn)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text(if (scanOn) "[scan:ON]" else "[scan:off]", color = if (scanOn) Mx.Phosphor else Mx.Dim, fontSize = 12.sp) }
                TextButton(help = "home.bridge", 
                    onClick = {
                        AppGraph.setBridge(!bridgeOn)
                        output = if (!bridgeOn) "Bridge on at 127.0.0.1:47821. Run 'cli token' here for the token." else "Bridge off."
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text(if (bridgeOn) "[bridge:ON]" else "[bridge:off]", color = if (bridgeOn) Mx.Phosphor else Mx.Dim, fontSize = 12.sp) }
                TextButton(help = "home.token", 
                    onClick = {
                        val t = AppGraph.cli.token()
                        clip.getSystemService(android.content.ClipboardManager::class.java)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText("secmon token", t))
                        output = "Token copied. In Termux: echo (paste) > ~/.secmon_token"
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[copy token]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(help = "home.adb", 
                    onClick = { adbOpen = !adbOpen },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[adb]", color = if (adbOpen) Mx.Phosphor else Mx.Dim, fontSize = 12.sp) }
                TextButton(
                    help = "home.lan",
                    onClick = {
                        if (com.example.secmon.detect.LanScanner.running.value) {
                            output = com.example.secmon.detect.LanScanner.progress.value
                        } else {
                            output = "LAN scan starting..."
                            kotlin.concurrent.thread {
                                output = try {
                                    com.example.secmon.detect.LanScanner.render(com.example.secmon.detect.LanScanner.scan(activity, AppGraph.sessions))
                                } catch (e: Throwable) {
                                    "LAN scan failed: ${e.javaClass.simpleName} ${e.message ?: ""}. Run [test] to check Wi-Fi and permissions."
                                }
                            }
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[lan]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(
                    help = "home.help",
                    onClick = { com.example.secmon.core.Help.indexOpen.value = true },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[?]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(help = "home.audit", 
                    onClick = { AppGraph.audit(); output = "Audit started. New findings will appear in the list." },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[audit]", color = Mx.Dim, fontSize = 12.sp) }
                TextButton(help = "home.test",
                    onClick = { testOpen = !testOpen },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[test]", color = if (testOpen) Mx.Phosphor else Mx.Dim, fontSize = 12.sp) }
            }

            val netConn = conns.firstOrNull { it.id == AppGraph.netWatch.currentId }
            val netApproved = netConn?.approved == true
            val netColor = when {
                netSnap.kind == "NONE" -> Red
                netApproved -> Blue
                netSnap.verdict.contains("NEW gateway") -> Mx.Amber
                netSnap.verdict.startsWith("first") -> Mx.Amber
                else -> Mx.Phosphor
            }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 6.dp)
                    .helpClick("home.netcard") { AppGraph.netWatch.currentId?.let { selected = it } }
                    .background(Mx.Panel.copy(alpha = 0.9f)).border(1.dp, netColor).padding(8.dp)
            ) {
                Text(
                    "NETWORK  ${netSnap.kind} · ${netSnap.name}",
                    fontSize = 12.sp, color = netColor
                )
                if (netSnap.kind != "NONE") {
                    Text(
                        "${netSnap.verdict}${if (netSnap.vpn) " · vpn" else ""}${if (!netSnap.validated) " · unverified" else ""}",
                        fontSize = 11.sp, color = Mx.Dim
                    )
                    Text(
                        "ip ${netSnap.ip}  gw ${netSnap.gateway}  dns ${netSnap.dns.joinToString()}",
                        fontSize = 11.sp, color = Mx.Dim
                    )
                    netConn?.let { nc ->
                        TextButton(help = "conn.approve", 
                            onClick = { if (nc.approved) AppGraph.sessions.forget(nc.id) else AppGraph.sessions.approve(nc.id) },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text(
                                if (nc.approved) "[approved network ✓ tap to forget]" else "[approve this network]",
                                color = if (nc.approved) Blue else Mx.Phosphor, fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnState.entries.forEach { st ->
                    val on = stateFilter == st
                    Column(
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp).helpClick("home.state") { stateFilter = if (on) null else st }
                            .background(if (on) st.color().copy(alpha = 0.25f) else Mx.Panel.copy(alpha = 0.9f))
                            .border(1.dp, st.color())
                            .padding(8.dp)
                    ) {
                        Text(if (on) "${st.label()} ✓" else st.label(), fontSize = 11.sp, color = st.color())
                        Text("${conns.count { it.state == st }}", style = MaterialTheme.typography.titleLarge, color = st.color())
                    }
                }
            }

            Row(Modifier.horizontalScroll(rememberScrollState())) {
                FILTERS.forEach { f ->
                    TextButton(help = "home.filter", onClick = { filter = f }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(f, color = if (filter == f) Mx.Phosphor else Mx.Dim, fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }
            }

            if (shown.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(top = 16.dp)) {
                    Text(
                        if (conns.isEmpty()) "Nothing noticed yet."
                        else "Nothing matches this filter.",
                        color = Mx.Phosphor, fontSize = 14.sp
                    )
                    Text(
                        if (conns.isEmpty()) "Turn on [scan] to listen for Wi-Fi, Bluetooth and NFC, run [lan] to find devices on this network, or [audit] to check apps and settings."
                        else "Pick ALL above, or tap the ACTIVE / APPROVED / ENDED counters again to clear them.",
                        color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
                    )
                }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(shown, key = { it.id }) { ConnRow(it) { selected = it.id } }
                }
            }

            if (adbOpen) AdbPanel(onClose = { adbOpen = false })
            if (testOpen) SelfTestPanel(onClose = { testOpen = false })
            if (output.isNotEmpty()) {
                Text(
                    output,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = Mx.Phosphor,
                    modifier = Modifier.fillMaxWidth().heightIn(max = if (output.length > 400) 300.dp else 160.dp)
                        .background(Mx.Panel.copy(alpha = 0.92f)).verticalScroll(rememberScrollState()).padding(8.dp)
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                prefix = { Text("$ ", color = Mx.Phosphor) },
                placeholder = { Text("sec integrity check", color = Mx.Dim) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Mx.Phosphor,
                    unfocusedTextColor = Mx.Phosphor,
                    focusedBorderColor = Mx.Phosphor,
                    unfocusedBorderColor = Mx.Line,
                    cursorColor = Mx.Phosphor,
                    focusedContainerColor = Mx.Panel.copy(alpha = 0.92f),
                    unfocusedContainerColor = Mx.Panel.copy(alpha = 0.92f)
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { run() }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done
                )
            )
        }
    }

    if (sel != null) {
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = Mx.Panel,
            title = { Text("${sel.typeLabel()} · ${sel.peer}", color = Mx.Phosphor, fontSize = 15.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("state: ${sel.state.label()}", color = sel.state.color(), fontSize = 12.sp)
                    sel.flagReason?.let { Text("! $it", color = Mx.Amber, fontSize = 12.sp) }
                    Text("started: ${fmtTime(sel.startedAt)}", color = Mx.Dim, fontSize = 12.sp)
                    Text("last seen: ${fmtTime(sel.lastSeen)}", color = Mx.Dim, fontSize = 12.sp)
                    Text("accesses: ${sel.accessCount}", color = Mx.Dim, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    sel.details.forEach { (k, v) -> Text("$k: $v", color = Mx.Phosphor, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                Row {
                    if (!sel.approved && sel.endedAt == null) {
                        TextButton(help = "conn.approve", onClick = { AppGraph.sessions.approve(sel.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[approve]", color = Mx.Phosphor, fontSize = 12.sp)
                        }
                    }
                    if (sel.approved) {
                        TextButton(help = "conn.forget", onClick = { AppGraph.sessions.forget(sel.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[forget]", color = Mx.Dim, fontSize = 12.sp)
                        }
                    }
                    if (sel.endedAt == null) {
                        TextButton(help = "conn.end", onClick = { AppGraph.sessions.end(sel.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[end]", color = Mx.Amber, fontSize = 12.sp)
                        }
                    }
                    TextButton(help = "conn.block", onClick = { AppGraph.sessions.block(sel.id); selected = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("[block]", color = Red, fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(help = "close", onClick = { selected = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[close]", color = Mx.Dim, fontSize = 12.sp)
                }
            }
        )
    }
}

@Composable
fun ConnRow(c: Connection, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(
            Modifier.fillMaxWidth().helpClick("conn.row") { onOpen() }
                .background(Mx.Panel.copy(alpha = 0.9f)).padding(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(Modifier.padding(top = 4.dp).size(10.dp).clip(CircleShape).background(c.state.color()))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(c.typeLabel(), fontSize = 11.sp, color = Mx.Dim)
                Text(c.peer, fontSize = 14.sp, color = Mx.Phosphor)
                c.signalLine()?.let { Text(it, fontSize = 11.sp, color = Mx.Dim) }
                Text("[${c.state.label()}] id ${c.id}", fontSize = 11.sp, color = c.state.color())
                c.flagReason?.let { Text("! $it", fontSize = 11.sp, color = Mx.Amber) }
            }
            if (c.endedAt == null && !c.approved) {
                TextButton(help = "conn.approve", onClick = { com.example.secmon.AppGraph.sessions.approve(c.id) }) {
                    Text("[approve]", color = Mx.Phosphor, fontSize = 12.sp)
                }
            }
        }
    }
}


fun openUrl(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Plain-language name for what kind of thing this connection is. */
fun Connection.typeLabel(): String = when (source) {
    Source.WIFI -> if (details.containsKey("verdict")) "CURRENT NETWORK" else "WI-FI ACCESS POINT"
    Source.BLE -> "BLUETOOTH LE DEVICE"
    Source.NFC -> "NFC"
    Source.VPN_FLOW -> "APP TRAFFIC"
    Source.NET -> "NETWORK CHECK"
    Source.LAN -> "LAN DEVICE"
    Source.SENSOR -> "SENSOR"
    Source.APP -> "APP PERMISSION"
    Source.ADB, Source.TERMUX, Source.SHIZUKU, Source.ROOT, Source.IN_APP -> "SHELL / ACCESS"
}

private fun bandOf(f: String): String {
    val mhz = f.filter { it.isDigit() }.toIntOrNull() ?: return ""
    return if (mhz < 3000) "2.4 GHz" else if (mhz < 5900) "5 GHz" else "6 GHz"
}

private fun secOf(c: String) = when {
    c.contains("SAE") -> "WPA3"
    c.contains("WPA2") -> "WPA2"
    c.contains("WPA") -> "WPA"
    c.contains("WEP") -> "WEP"
    else -> "OPEN"
}

/** One line of signal facts: strength, band, security, how close. */
fun Connection.signalLine(): String? = when {
    source == Source.WIFI && details.containsKey("bssid") ->
        listOfNotNull(
            details["signal"], details["frequency"]?.let { bandOf(it) }?.takeIf { it.isNotEmpty() },
            details["security"]?.let { secOf(it) }, details["proximity"]
        ).joinToString(" · ")
    source == Source.BLE ->
        listOfNotNull(details["signal"], details["proximity"], details["tracker"]?.takeIf { !it.startsWith("no known") }).joinToString(" · ")
    source == Source.WIFI && details.containsKey("verdict") -> listOfNotNull(details["ip"], details["gateway"]?.let { "gw $it" }).joinToString("  ")
    else -> null
}

@Composable
private fun Banner(text: String, color: Color, a1: String, f1: () -> Unit, a2: String, f2: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Mx.Panel.copy(alpha = 0.92f))
            .border(1.dp, color).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, color = color, fontSize = 11.sp, modifier = Modifier.weight(1f))
        TextButton(help = "banner.action", onClick = f1, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(a1, color = color, fontSize = 11.sp) }
        TextButton(help = "banner.action", onClick = f2, contentPadding = PaddingValues(horizontal = 4.dp)) { Text(a2, color = Mx.Dim, fontSize = 11.sp) }
    }
}
