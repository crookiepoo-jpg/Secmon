package com.example.secmon.ui

import android.app.Activity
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
    "NET" -> c.source in setOf(Source.VPN_FLOW, Source.WIFI, Source.NET)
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
    var stateFilter by remember { mutableStateOf<ConnState?>(null) }
    val netSnap by AppGraph.netWatch.state.collectAsState()
    var selected by remember { mutableStateOf<String?>(null) }
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }

    fun run() {
        if (input.isBlank()) return
        output = AppGraph.registry.execute(input, AppGraph.consoleSession)
        input = ""
    }

    val shown = conns.filter { matches(it, filter) && (stateFilter == null || it.state == stateFilter) }
        .sortedWith(compareByDescending<Connection> { it.flagged && it.endedAt == null }.thenByDescending { it.lastSeen })
    val sel = conns.firstOrNull { it.id == selected }

    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        MatrixRain(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)
        ) {
            Text("> SECMON_", style = MaterialTheme.typography.titleLarge, color = Mx.Phosphor)
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpenSniffer, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[sniffer]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(onClick = onOpenMap, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[map]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(onClick = onOpenLog, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[log]", color = Mx.Amber, fontSize = 12.sp)
                }
                TextButton(
                    onClick = {
                        if (!scanOn) onRequestPermissions()
                        AppGraph.setScan(activity, !scanOn)
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text(if (scanOn) "[scan:ON]" else "[scan:off]", color = if (scanOn) Mx.Phosphor else Mx.Dim, fontSize = 12.sp) }
                TextButton(
                    onClick = {
                        AppGraph.setBridge(!bridgeOn)
                        output = if (!bridgeOn) "Bridge on at 127.0.0.1:47821. Run 'cli token' here for the token." else "Bridge off."
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text(if (bridgeOn) "[bridge:ON]" else "[bridge:off]", color = if (bridgeOn) Mx.Phosphor else Mx.Dim, fontSize = 12.sp) }
                TextButton(
                    onClick = { AppGraph.audit(); output = "Audit started. New findings will appear in the list." },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[audit]", color = Mx.Dim, fontSize = 12.sp) }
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
                    .clickable { AppGraph.netWatch.currentId?.let { selected = it } }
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
                        fontSize = 10.sp, color = Mx.Dim
                    )
                    netConn?.let { nc ->
                        TextButton(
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
                            .clickable { stateFilter = if (on) null else st }
                            .background(if (on) st.color().copy(alpha = 0.25f) else Mx.Panel.copy(alpha = 0.9f))
                            .border(1.dp, st.color())
                            .padding(8.dp)
                    ) {
                        Text(if (on) "${st.label()} ✓" else st.label(), fontSize = 10.sp, color = st.color())
                        Text("${conns.count { it.state == st }}", style = MaterialTheme.typography.titleLarge, color = st.color())
                    }
                }
            }

            Row {
                FILTERS.forEach { f ->
                    TextButton(onClick = { filter = f }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(f, color = if (filter == f) Mx.Phosphor else Mx.Dim, fontSize = 11.sp)
                    }
                }
            }

            LazyColumn(Modifier.weight(1f)) {
                items(shown, key = { it.id }) { ConnRow(it) { selected = it.id } }
            }

            if (output.isNotEmpty()) {
                Text(
                    output,
                    fontSize = 12.sp,
                    color = Mx.Phosphor,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp)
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
            title = { Text("${sel.source} · ${sel.peer}", color = Mx.Phosphor, fontSize = 15.sp) },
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
                        TextButton(onClick = { AppGraph.sessions.approve(sel.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[approve]", color = Mx.Phosphor, fontSize = 12.sp)
                        }
                    }
                    if (sel.approved) {
                        TextButton(onClick = { AppGraph.sessions.forget(sel.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[forget]", color = Mx.Dim, fontSize = 12.sp)
                        }
                    }
                    if (sel.endedAt == null) {
                        TextButton(onClick = { AppGraph.sessions.end(sel.id) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text("[end]", color = Mx.Amber, fontSize = 12.sp)
                        }
                    }
                    TextButton(onClick = { AppGraph.sessions.block(sel.id); selected = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text("[block]", color = Red, fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }, contentPadding = PaddingValues(horizontal = 6.dp)) {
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
            Modifier.fillMaxWidth().clickable { onOpen() }
                .background(Mx.Panel.copy(alpha = 0.9f)).padding(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(Modifier.padding(top = 4.dp).size(10.dp).clip(CircleShape).background(c.state.color()))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("${c.source} · ${c.peer}", fontSize = 14.sp, color = Mx.Phosphor)
                Text("[${c.state.label()}] id ${c.id}", fontSize = 11.sp, color = c.state.color())
                c.flagReason?.let { Text("! $it", fontSize = 11.sp, color = Mx.Amber) }
            }
            if (c.endedAt == null && !c.approved) {
                TextButton(onClick = { com.example.secmon.AppGraph.sessions.approve(c.id) }) {
                    Text("[approve]", color = Mx.Phosphor, fontSize = 12.sp)
                }
            }
        }
    }
}
