package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.core.DebugLog
import com.example.secmon.core.SelfHealer
import com.example.secmon.core.UpdateChannel
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Hidden developer page: tap the SECMON title five times on the home screen. */
@Composable
fun DebugScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val ver by DebugLog.version.collectAsState()
    val health by SelfHealer.status.collectAsState()
    val feed by UpdateChannel.lastResult.collectAsState()
    var level by remember { mutableStateOf("ALL") }
    var note by remember { mutableStateOf("") }
    var perf by remember { mutableStateOf<String?>(null) }

    val all = remember(ver) { DebugLog.entries() }
    val shown = remember(ver, level) {
        all.filter {
            when (level) {
                "ERR" -> it.level == 'E' || it.level == 'F'
                "WARN" -> it.level == 'E' || it.level == 'F' || it.level == 'W'
                "THIS RUN" -> it.level != 'H'
                else -> true
            }
        }.asReversed()
    }

    fun colorOf(l: Char) = when (l) {
        'E', 'F' -> Red
        'W' -> Mx.Amber
        'H' -> Mx.Dim.copy(alpha = 0.55f)
        else -> Mx.Dim
    }

    fun ping() {
        note = "testing map server..."
        thread {
            val t0 = System.currentTimeMillis()
            try {
                val c = URL("https://overpass-api.de/api/status").openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 10_000
                c.setRequestProperty("User-Agent", "SecMon/0.9 (android security monitor)")
                val code = c.responseCode
                val body = runCatching { c.inputStream.bufferedReader().use { it.readText() }.take(200).replace('\n', ' ') }.getOrDefault("")
                c.disconnect()
                val msg = "map server answered $code in ${System.currentTimeMillis() - t0} ms: $body"
                DebugLog.d("selftest", msg)
                note = msg
            } catch (e: Exception) {
                DebugLog.e("selftest", "map server unreachable", e)
                note = "map server unreachable: ${e.message}"
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(help = "back", onClick = onBack, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("< back", color = Mx.Dim, fontSize = 12.sp)
                }
                TextButton(help = "diag.copy", onClick = {
                    val cm = ctx.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("secmon log", DebugLog.report(ctx, true)))
                    note = "Copied (addresses and coordinates removed). Paste it into the chat."
                }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("[copy]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(help = "diag.report", onClick = { openUrl(ctx, DebugLog.issueUrl(ctx)) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[report]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "diag.share", onClick = {
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "SecMon log").putExtra(Intent.EXTRA_TEXT, DebugLog.report(ctx, true))
                    ctx.startActivity(Intent.createChooser(i, "Share log"))
                }, contentPadding = PaddingValues(horizontal = 6.dp)) { Text("[share]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(help = "diag.save", onClick = { thread { note = DebugLog.save(ctx) } }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[save]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "diag.perf", onClick = {
                    perf = "measuring..."
                    thread { perf = com.example.secmon.core.PerfAudit.report(ctx).text }
                }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[perf]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "diag.testmap", onClick = { ping() }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[test map]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "diag.updates", onClick = { UpdateChannel.check(ctx); note = "Checking for updates..." }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[updates]", color = Mx.Phosphor, fontSize = 12.sp)
                }
                TextButton(help = "diag.clear", onClick = { DebugLog.clear(); note = "Cleared." }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text("[clear]", color = Red, fontSize = 12.sp)
                }
            }
            Text("> DIAGNOSTICS_", color = Mx.Phosphor, fontSize = 18.sp, modifier = Modifier.padding(vertical = 4.dp))
            Text("health: $health", color = Mx.Dim, fontSize = 11.sp)
            Text("update feed: $feed", color = Mx.Dim, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (l in listOf("ALL", "THIS RUN", "WARN", "ERR")) {
                    TextButton(help = "diag.level", onClick = { level = l }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(l, color = if (level == l) Mx.Phosphor else Mx.Dim, fontSize = 11.sp)
                    }
                }
            }
            Text("${shown.size} lines", color = Mx.Dim, fontSize = 11.sp)
            if (note.isNotEmpty()) Text(note, color = Mx.Phosphor, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
            val pr = perf
            if (pr != null) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)
                        .background(Mx.Panel.copy(alpha = 0.9f)).border(1.dp, Mx.Line).padding(8.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(pr, color = Mx.Phosphor, fontSize = 11.sp)
                    Row {
                        TextButton(help = "close", onClick = { perf = null }) { Text("[close]", color = Mx.Dim, fontSize = 12.sp) }
                        TextButton(help = "diag.perfreset", onClick = {
                            com.example.secmon.core.PerfAudit.reset(); perf = "window reset. Use the app, then tap [perf]."
                        }) { Text("[reset]", color = Red, fontSize = 12.sp) }
                    }
                }
            } else LazyColumn(
                Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)
                    .background(Mx.Panel.copy(alpha = 0.9f)).border(1.dp, Mx.Line).padding(8.dp)
            ) {
                items(shown) { e ->
                    Text(DebugLog.line(e), color = colorOf(e.level), fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
                }
            }
        }
    }
}
