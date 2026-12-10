package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.core.AdbHelper
import com.example.secmon.model.Source

/** ADB hookup helper: auto-finds the pairing and connect ports and gives one-tap copy and approve. */
@Composable
fun AdbPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pair by AdbHelper.pairing.collectAsState()
    val conn by AdbHelper.connect.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()
    var note by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        AdbHelper.start(ctx)
        onDispose { AdbHelper.stop() }
    }

    fun copy(label: String, text: String) {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
        note = "Copied: $text"
    }

    val pending = conns.filter { it.source == Source.ADB && it.endedAt == null && !it.approved }
    val btn = PaddingValues(horizontal = 6.dp)

    Column(
        Modifier.fillMaxWidth().heightIn(max = 260.dp).background(Mx.Panel.copy(alpha = 0.95f))
            .border(1.dp, Mx.Line).verticalScroll(rememberScrollState()).padding(8.dp)
    ) {
        Text("> ADB HOOKUP_", color = Mx.Phosphor, fontSize = 14.sp)
        Text(
            if (pair != null) "pairing port: ${pair!!.host}:${pair!!.port}  (live)"
            else "pairing port: not showing. Open Wireless debugging, tap Pair device with pairing code, keep that dialog open.",
            color = if (pair != null) Mx.Phosphor else Mx.Amber, fontSize = 12.sp
        )
        Text(
            if (conn != null) "connect port: ${conn!!.host}:${conn!!.port}" else "connect port: wireless debugging is off",
            color = if (conn != null) Mx.Phosphor else Mx.Amber, fontSize = 12.sp
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(help = "adb.devsettings", onClick = {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, contentPadding = btn) { Text("[open dev settings]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.pair", onClick = { pair?.let { copy("adb pair", "adb pair ${it.host}:${it.port}") } ?: run { note = "No pairing dialog found yet." } },
                contentPadding = btn) { Text("[copy pair cmd]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.connect", onClick = { conn?.let { copy("adb connect", "adb connect ${it.host}:${it.port}") } ?: run { note = "Wireless debugging not found." } },
                contentPadding = btn) { Text("[copy connect cmd]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.script", onClick = { copy("hookup", "bash ~/secmon/scripts/adbhook.sh") }, contentPadding = btn) {
                Text("[copy script cmd]", color = Mx.Phosphor, fontSize = 12.sp)
            }
        }
        if (pending.isNotEmpty()) {
            TextButton(help = "adb.approve", onClick = {
                pending.forEach { AppGraph.sessions.approve(it.id) }
                note = "Approved ${pending.size} ADB item(s)."
            }, contentPadding = btn) { Text("[approve ADB (${pending.size})]", color = Mx.Phosphor, fontSize = 13.sp) }
        } else {
            Text("No unapproved ADB items.", color = Mx.Dim, fontSize = 11.sp)
        }
        if (note.isNotEmpty()) Text(note, color = Mx.Phosphor, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
        TextButton(help = "close", onClick = onClose, contentPadding = btn) { Text("[close]", color = Mx.Dim, fontSize = 12.sp) }
    }
}
