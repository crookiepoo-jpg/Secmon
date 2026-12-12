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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.example.secmon.core.AdbAuth
import com.example.secmon.core.AdbHelper
import com.example.secmon.core.AdbPair
import com.example.secmon.model.Source

/** ADB hookup helper: auto-finds the pairing and connect ports and gives one-tap copy and approve. */
@Composable
fun AdbPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val pair by AdbHelper.pairing.collectAsState()
    val conn by AdbHelper.connect.collectAsState()
    val conns by AppGraph.sessions.connections.collectAsState()
    var note by remember { mutableStateOf("") }
    val ask by AdbAuth.status.collectAsState()
    val asking by AdbAuth.busy.collectAsState()

    val pairMsg by AdbPair.status.collectAsState()
    val pairing by AdbPair.busy.collectAsState()
    var code by remember { mutableStateOf("") }
    val shell by AdbPair.shellOut.collectAsState()
    val shellBusy by AdbPair.shellBusy.collectAsState()
    var cmd by remember { mutableStateOf("") }
    val tgt by AdbPair.target.collectAsState()
    var tgtText by remember { mutableStateOf("") }
    val foundList by AdbPair.found.collectAsState()
    val sweeping by AdbPair.scanning.collectAsState()
    val btAddr by AdbPair.btAddr.collectAsState()
    val notifPerm = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    // The pairing dialog closes when SecMon comes to the front, so the code is typed into a notification instead.
    LaunchedEffect(pair) {
        val h = pair
        if (h != null) AdbPair.showNote(ctx, h) else AdbPair.cancelNote(ctx)
    }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    // Auto hookup: as soon as the panel opens, ask Android to show its approve dialog.
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1200)
        AdbAuth.prompt(ctx, AdbHelper.connect.value?.host, AdbHelper.connect.value?.port)
    }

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
        Modifier.fillMaxWidth().heightIn(max = 520.dp).background(Mx.Panel.copy(alpha = 0.95f))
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
            TextButton(help = "adb.prompt", onClick = {
                AdbAuth.prompt(ctx, conn?.host, conn?.port)
            }, contentPadding = btn) { Text(if (asking) "[asking...]" else "[show approve dialog]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.pair", onClick = { pair?.let { copy("adb pair", "adb pair ${it.host}:${it.port}") } ?: run { note = "No pairing dialog found yet." } },
                contentPadding = btn) { Text("[copy pair cmd]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.connect", onClick = { conn?.let { copy("adb connect", "adb connect ${it.host}:${it.port}") } ?: run { note = "Wireless debugging not found." } },
                contentPadding = btn) { Text("[copy connect cmd]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.script", onClick = { copy("hookup", "bash ~/secmon/scripts/adbhook.sh") }, contentPadding = btn) {
                Text("[copy script cmd]", color = Mx.Phosphor, fontSize = 12.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("pairing code", color = Mx.Dim, fontSize = 12.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Mx.Phosphor, unfocusedTextColor = Mx.Phosphor,
                    focusedBorderColor = Mx.Phosphor, unfocusedBorderColor = Mx.Line, cursorColor = Mx.Phosphor
                ),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword
                )
            )
            TextButton(help = "adb.pairnow", onClick = {
                val h = pair
                if (h == null) note = "No pairing dialog open. Tap [open dev settings] > Wireless debugging > Pair device with pairing code."
                else if (code.length < 6) note = "Type the 6-digit code first."
                else AdbPair.pair(ctx, h.host, h.port, code, conn)
            }, contentPadding = btn) { Text(if (pairing) "[pairing...]" else "[pair now]", color = Mx.Phosphor, fontSize = 13.sp) }
            TextButton(help = "adb.closetcp", onClick = { AdbPair.closeTcp(ctx) }, contentPadding = btn) {
                Text("[close 5555]", color = Mx.Dim, fontSize = 11.sp)
            }
        }
        if (pairMsg.isNotEmpty()) Text(pairMsg, color = if (pairing) Mx.Amber else Mx.Phosphor, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
        Text("ADB shell: " + (tgt?.toString() ?: "this phone"), color = Mx.Phosphor, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(
                value = tgtText,
                onValueChange = { tgtText = it.trim(); AdbPair.target.value = AdbPair.parseTarget(tgtText) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("target ip[:port] (blank = this phone)", color = Mx.Dim, fontSize = 12.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Mx.Phosphor, unfocusedTextColor = Mx.Phosphor,
                    focusedBorderColor = Mx.Phosphor, unfocusedBorderColor = Mx.Line, cursorColor = Mx.Phosphor
                )
            )
            TextButton(help = "adb.find", onClick = { AdbPair.sweep(ctx) }, contentPadding = btn) {
                Text(if (sweeping) "[scanning]" else "[find devices]", color = Mx.Phosphor, fontSize = 12.sp)
            }
        }
        if (foundList.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                for (f in foundList) TextButton(help = "adb.find", onClick = { tgtText = f; AdbPair.target.value = AdbPair.parseTarget(f) }, contentPadding = btn) {
                    Text("[$f]", color = Mx.Amber, fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            val quick = listOf(
                "[apps]" to "pm list packages -3 -i",
                "[sockets]" to "cat /proc/net/tcp6",
                "[access]" to "settings get secure enabled_accessibility_services",
                "[patch]" to "getprop ro.build.version.security_patch",
                "[who]" to "id"
            )
            for ((label, c) in quick) {
                TextButton(help = "adb.run", onClick = { cmd = c; AdbPair.exec(ctx, c) }, contentPadding = btn) {
                    Text(label, color = Mx.Phosphor, fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(help = "adb.locate", onClick = { AdbPair.locate(ctx, tgt) }, contentPadding = btn) { Text("[locate]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.ping", onClick = {
                cmd = "cmd notification post -S bigtext -t SecMon secmon 'Found me'"; AdbPair.exec(ctx, cmd)
            }, contentPadding = btn) { Text("[notify it]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "adb.ping", onClick = {
                cmd = "input keyevent KEYCODE_VOLUME_UP KEYCODE_VOLUME_DOWN"; AdbPair.exec(ctx, cmd)
            }, contentPadding = btn) { Text("[volume blip]", color = Mx.Phosphor, fontSize = 12.sp) }
            val bt = btAddr
            if (bt != null) TextButton(help = "adb.trackbt", onClick = {
                com.example.secmon.geo.BleTracker.start(ctx, bt, bt, null, null)
                note = "Tracking $bt. Open [map] to follow it."
            }, contentPadding = btn) { Text("[track $bt]", color = Mx.Amber, fontSize = 12.sp) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                singleLine = true,
                modifier = Modifier.weight(1f),
                placeholder = { Text("shell command", color = Mx.Dim, fontSize = 12.sp) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Mx.Phosphor, unfocusedTextColor = Mx.Phosphor,
                    focusedBorderColor = Mx.Phosphor, unfocusedBorderColor = Mx.Line, cursorColor = Mx.Phosphor
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { if (cmd.isNotBlank()) AdbPair.exec(ctx, cmd.trim()) }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done)
            )
            TextButton(help = "adb.run", onClick = { if (cmd.isNotBlank()) AdbPair.exec(ctx, cmd.trim()) }, contentPadding = btn) {
                Text(if (shellBusy) "[...]" else "[run]", color = Mx.Phosphor, fontSize = 13.sp)
            }
        }
        if (shell.isNotEmpty()) {
            Text(
                shell, color = Mx.Phosphor, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).background(Mx.Panel).verticalScroll(rememberScrollState()).padding(4.dp)
            )
            TextButton(help = "adb.run", onClick = { copy("adb output", shell) }, contentPadding = btn) {
                Text("[copy output]", color = Mx.Dim, fontSize = 11.sp)
            }
        }
        if (ask.isNotEmpty()) Text(ask, color = if (asking) Mx.Amber else Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp))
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
