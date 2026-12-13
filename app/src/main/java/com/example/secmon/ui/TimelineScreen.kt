package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.Evidence
import com.example.secmon.model.Connection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun colorOf(c: Connection): Color =
    if (c.flagged && c.endedAt == null) Mx.Bad else if (c.endedAt != null) Mx.Dim else if (c.approved) Mx.Phosphor else Mx.Amber

/** All connections newest first, grouped by day, filterable, with approve/block and a hash-chained evidence export. */
@Composable
fun TimelineScreen() {
    val ctx = LocalContext.current
    val all by AppGraph.sessions.connections.collectAsState()
    var filter by remember { mutableStateOf("all") }
    var open by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }

    val shown = all.filter {
        when (filter) {
            "flagged" -> it.flagged
            "review" -> !it.approved && it.endedAt == null
            "active" -> it.endedAt == null
            "ended" -> it.endedAt != null
            else -> true
        }
    }.sortedByDescending { it.lastSeen }
    val day = SimpleDateFormat("EEE d MMM", Locale.US)
    val hm = SimpleDateFormat("HH:mm:ss", Locale.US)

    Column(Modifier.fillMaxSize().background(Mx.Bg).statusBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Timeline", color = Mx.Text, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ProButton("Export evidence", {
                status = try {
                    val o = Evidence.build(ctx, shown)
                    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("evidence", o.text))
                    "Saved ${o.records} records and copied. SHA-256 ${o.sha.take(16)}...\n${o.path}"
                } catch (e: Throwable) {
                    "Export failed: ${e.javaClass.simpleName} ${e.message ?: ""}"
                }
            }, help = "timeline.export")
        }
        if (status.isNotEmpty()) Text(status, color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))

        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in listOf("all", "flagged", "review", "active", "ended")) {
                val sel = filter == f
                Text(
                    f, color = if (sel) Color.Black else Mx.Dim, fontSize = 12.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) Mx.Phosphor else Mx.Panel)
                        .helpClick("nav.timeline") { filter = f }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (shown.isEmpty()) {
            Text(
                if (filter == "all") "Nothing here yet. Connections, approvals and flags land here as SecMon notices them — turn on Wireless on the Home tab to start listening."
                else "Nothing under \"$filter\" yet. Try \"all\" to see everything SecMon has recorded.",
                color = Mx.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var lastDay = ""
            val rows = ArrayList<Pair<String?, Connection?>>()
            for (c in shown) {
                val d = day.format(Date(c.lastSeen))
                if (d != lastDay) { rows.add(d to null); lastDay = d }
                rows.add(null to c)
            }
            items(rows, key = { it.second?.id ?: ("day-" + it.first) }) { (header, c) ->
                if (c == null) {
                    SectionTitle(header ?: "")
                } else {
                    val col = colorOf(c)
                    val isOpen = open == c.id
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Mx.Panel)
                            .helpClick("nav.timeline") { open = if (isOpen) null else c.id }.padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(col))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(c.peer, color = Mx.Text, fontSize = 14.sp, maxLines = 1)
                                Text("${c.source.name.lowercase()}  ${hm.format(Date(c.startedAt))}", color = Mx.Dim, fontSize = 11.sp)
                            }
                            Pill(if (c.endedAt != null) "ended" else if (c.flagged) "flagged" else if (c.approved) "approved" else "review", col)
                        }
                        if (c.flagReason != null) Text(c.flagReason, color = Mx.Bad, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                        if (isOpen) {
                            Spacer(Modifier.height(8.dp))
                            for ((k, v) in c.details.entries.sortedBy { it.key }) {
                                Text("$k: $v", color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            }
                            Text("seen ${c.accessCount} times, last ${hm.format(Date(c.lastSeen))}", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                            if (c.endedAt == null) Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!c.approved) ProButton("Approve", { AppGraph.sessions.approve(c.id) })
                                ProButton("End", { AppGraph.sessions.end(c.id) }, color = Mx.Amber)
                                ProButton("Block", { AppGraph.sessions.block(c.id) }, color = Mx.Bad)
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
