package com.example.secmon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.net.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun protoColor(p: String) = when (p) {
    "DNS" -> Color(0xFF3498DB)
    "TLS" -> Color(0xFFB388FF)
    "HTTP" -> Color(0xFFFFB000)
    "QUIC" -> Color(0xFF26C6DA)
    "UDP" -> Color(0xFF4DD0E1)
    "TCP" -> Color(0xFF3FA66B)
    "ICMP" -> Color(0xFF9E9E9E)
    else -> Mx.Dim
}

private class Agg(val app: String, val l4: String, val remote: String, val rport: Int) {
    var host: String? = null
    var up = 0L
    var down = 0L
    var pkts = 0
}

private fun flowsOf(all: List<Pkt>): List<Agg> {
    val m = LinkedHashMap<String, Agg>()
    for (p in all) {
        val remote = if (p.out) p.dst else p.src
        val rport = if (p.out) p.dport else p.sport
        val a = m.getOrPut("${p.l4}|${p.app}|$remote|$rport") { Agg(p.app, p.l4, remote, rport) }
        if (a.host == null && p.host != null) a.host = p.host
        if (p.out) a.up += p.length else a.down += p.length
        a.pkts++
    }
    return m.values.sortedByDescending { it.up + it.down }
}

private class AppAgg(val app: String) {
    var up = 0L
    var down = 0L
    var pkts = 0
    val remotes = HashSet<String>()
}

private fun appsOf(all: List<Pkt>): List<AppAgg> {
    val m = LinkedHashMap<String, AppAgg>()
    for (p in all) {
        val a = m.getOrPut(p.app) { AppAgg(p.app) }
        if (p.out) a.up += p.length else a.down += p.length
        a.pkts++
        a.remotes.add(if (p.out) p.dst else p.src)
    }
    return m.values.sortedByDescending { it.up + it.down }
}

private fun hexdump(b: ByteArray, max: Int = 256): String {
    val n = minOf(b.size, max)
    val sb = StringBuilder()
    var i = 0
    while (i < n) {
        sb.append("%04x  ".format(i))
        for (j in 0 until 8) {
            if (i + j < n) sb.append("%02x ".format(b[i + j].toInt() and 0xFF)) else sb.append("   ")
        }
        sb.append(' ')
        for (j in 0 until 8) {
            if (i + j < n) {
                val c = b[i + j].toInt() and 0xFF
                sb.append(if (c in 32..126) c.toChar() else '.')
            }
        }
        sb.append('\n')
        i += 8
    }
    return sb.toString()
}

@Composable
fun SnifferScreen(onBack: () -> Unit, onStart: () -> Unit, onStop: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ver by PacketStore.version.collectAsState()
    val running by SnifferState.running.collectAsState()
    val blockQuic by SnifferState.blockQuic.collectAsState()
    val error by SnifferState.error.collectAsState()
    var tab by remember { mutableStateOf("PACKETS") }
    var filter by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Pkt?>(null) }
    var status by remember { mutableStateOf("") }

    val all = remember(ver) { PacketStore.snapshot() }
    val shown = remember(all, filter) { all.filter { PacketFilter.matches(it, filter) }.asReversed() }
    val flows = remember(all) { flowsOf(all) }
    val apps = remember(all) { appsOf(all) }
    val t0 = all.firstOrNull()?.time ?: 0L

    Column(Modifier.fillMaxSize().background(Mx.Bg).statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(help = "back", onClick = onBack, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("< back", color = Mx.Dim, fontSize = 12.sp)
            }
            Spacer(Modifier.weight(1f))
            TextButton(help = "sniff.toggle", onClick = { if (running) onStop() else onStart() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (running) "[■ stop]" else "[● start]", color = if (running) Red else Mx.Phosphor, fontSize = 13.sp)
            }
            TextButton(help = "sniff.pcap", 
                onClick = {
                    scope.launch {
                        status = withContext(Dispatchers.IO) { PcapWriter.save(ctx, PacketStore.snapshot()) }
                    }
                },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("[pcap]", color = Mx.Phosphor, fontSize = 13.sp) }
            TextButton(help = "sniff.clear", onClick = { PacketStore.clear() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("[clear]", color = Mx.Dim, fontSize = 13.sp)
            }
        }
        Text("> PACKET CAPTURE_", style = MaterialTheme.typography.titleLarge, color = Mx.Phosphor)
        Text(
            "${all.size} packets · ${fmtBytes(PacketStore.totalBytes)} · ${flows.size} flows · ${apps.size} apps",
            fontSize = 11.sp, color = Mx.Dim
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(help = "sniff.quic", 
                onClick = { SnifferState.blockQuic.value = !blockQuic },
                contentPadding = PaddingValues(horizontal = 0.dp)
            ) { Text(if (blockQuic) "[quic:blocked]" else "[quic:allowed]", color = Mx.Dim, fontSize = 11.sp) }
        }
        if (error != null) Text(error ?: "", color = Mx.Amber, fontSize = 12.sp)
        if (status.isNotEmpty()) Text(status, color = Mx.Phosphor, fontSize = 12.sp)

        OutlinedTextField(
            value = filter,
            onValueChange = { filter = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            prefix = { Text("filter ", color = Mx.Dim, fontSize = 12.sp) },
            placeholder = { Text("tcp dns app:chrome ip:1.1.1.1 !flagged", color = Mx.Dim, fontSize = 12.sp) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = Mx.Phosphor, unfocusedTextColor = Mx.Phosphor,
                focusedBorderColor = Mx.Phosphor, unfocusedBorderColor = Mx.Line, cursorColor = Mx.Phosphor,
                focusedContainerColor = Mx.Panel, unfocusedContainerColor = Mx.Panel
            ),
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp)
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            listOf("", "tcp", "udp", "dns", "tls", "http", "quic", "flagged").forEach { f ->
                TextButton(help = "sniff.filter", onClick = { filter = f; tab = "PACKETS" }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(if (f.isEmpty()) "ALL" else f.uppercase(), color = if (filter == f) Mx.Phosphor else Mx.Dim, fontSize = 11.sp)
                }
            }
        }
        Row {
            listOf("PACKETS", "FLOWS", "APPS").forEach { t ->
                TextButton(help = "sniff.tabs", onClick = { tab = t }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(if (tab == t) "[$t]" else t, color = if (tab == t) Mx.Phosphor else Mx.Dim, fontSize = 12.sp)
                }
            }
        }

        LazyColumn(Modifier.weight(1f)) {
            when (tab) {
                "PACKETS" -> items(shown.take(800), key = { it.no }) { p -> PktRow(p, t0) { selected = p } }
                "FLOWS" -> items(flows.take(300)) { f ->
                    Column(
                        Modifier.fillMaxWidth().helpClick("sniff.flow") { filter = "ip:${f.remote} port:${f.rport}"; tab = "PACKETS" }
                            .background(Mx.Panel.copy(alpha = 0.9f)).padding(8.dp)
                    ) {
                        Text("${f.l4} ${f.host ?: f.remote}:${f.rport}", color = protoColor(f.l4), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${f.app} · ↑${fmtBytes(f.up)} ↓${fmtBytes(f.down)} · ${f.pkts} pkts", color = Mx.Dim, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                }
                else -> items(apps) { a ->
                    Column(
                        Modifier.fillMaxWidth().helpClick("sniff.app") { filter = "app:${a.app}"; tab = "PACKETS" }
                            .background(Mx.Panel.copy(alpha = 0.9f)).padding(8.dp)
                    ) {
                        Text(a.app, color = Mx.Phosphor, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("↑${fmtBytes(a.up)} ↓${fmtBytes(a.down)} · ${a.pkts} pkts · ${a.remotes.size} hosts", color = Mx.Dim, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
        }
    }

    val sel = selected
    if (sel != null) {
        val parsed = remember(sel) { Parsed.parse(sel.raw, sel.raw.size) }
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = Mx.Panel,
            title = { Text("Packet ${sel.no}", color = Mx.Phosphor, fontSize = 15.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    DetailLine("Frame: ${sel.length} bytes, ${if (sel.out) "outgoing" else "incoming"}, app ${sel.app}", Mx.Phosphor)
                    DetailLine("Time: +${"%.3f".format((sel.time - t0) / 1000.0)} s", Mx.Dim)
                    if (parsed != null) {
                        DetailLine("IPv4: ${parsed.srcIp} → ${parsed.dstIp}  TTL ${parsed.ttl}", Mx.Phosphor)
                        if (parsed.proto == 6) {
                            DetailLine("TCP: ${parsed.sport} → ${parsed.dport}  seq ${parsed.seq}  ack ${parsed.ack}  win ${parsed.win}", Mx.Phosphor)
                        } else if (parsed.proto == 17) {
                            DetailLine("UDP: ${parsed.sport} → ${parsed.dport}  payload ${parsed.payLen} B", Mx.Phosphor)
                        }
                    }
                    DetailLine("${sel.proto}: ${sel.info}", protoColor(sel.proto))
                    if (sel.flag != null) DetailLine("! ${sel.flag}", Mx.Amber)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        hexdump(sel.raw), color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                TextButton(help = "sniff.flowfilter", 
                    onClick = {
                        val remote = if (sel.out) sel.dst else sel.src
                        val rport = if (sel.out) sel.dport else sel.sport
                        filter = "ip:$remote port:$rport"
                        selected = null
                    },
                    contentPadding = PaddingValues(horizontal = 6.dp)
                ) { Text("[filter flow]", color = Mx.Phosphor, fontSize = 12.sp) }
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
private fun DetailLine(s: String, c: Color) {
    Text(s, color = c, fontSize = 12.sp)
}

@Composable
private fun PktRow(p: Pkt, t0: Long, onClick: () -> Unit) {
    val c = if (p.flag != null) Mx.Amber else protoColor(p.proto)
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).helpClick("sniff.packet") { onClick() }.background(Mx.Panel.copy(alpha = 0.9f))
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(c))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${p.no}", fontSize = 11.sp, color = Mx.Dim, modifier = Modifier.width(38.dp))
                Text("${if (p.out) "↑" else "↓"} ${p.proto}", fontSize = 11.sp, color = c, modifier = Modifier.width(60.dp))
                Text(
                    "${p.src}:${p.sport} → ${p.dst}:${p.dport}", fontSize = 11.sp, color = Mx.Phosphor,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
                )
            }
            Text(
                (if (p.flag != null) "! " else "") + p.info,
                fontSize = 11.sp, color = if (p.flag != null) Mx.Amber else Mx.Dim, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            Text(
                "+${"%.3f".format((p.time - t0) / 1000.0)}s · ${p.length} B · ${p.app}",
                fontSize = 11.sp, color = Mx.Dim, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
    Spacer(Modifier.height(2.dp))
}
