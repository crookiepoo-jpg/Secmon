package com.example.secmon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.forensic.CaseStore
import com.example.secmon.forensic.Vault

private fun fmt(n: Long): String = when {
    n >= 1_048_576 -> "%.1f MB".format(n / 1_048_576.0)
    n >= 1024 -> "%.0f KB".format(n / 1024.0)
    else -> "$n B"
}

/** The vault: everything the app has saved, catalogued, compressed once, encrypted, and searchable. */
@Composable
fun VaultPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val ver by Vault.version.collectAsState()
    var kind by remember { mutableStateOf("all") }
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf<Long?>(null) }
    var msg by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }

    val stats = remember(ver) { Vault.stats() }
    val items = remember(ver, kind, query) { Vault.list(kind, null, query) }

    fun bg(label: String, f: () -> String) {
        if (working) return
        working = true; msg = "$label..."
        Thread {
            msg = try { f() } catch (e: Throwable) { "$label failed: ${e.javaClass.simpleName} ${e.message ?: ""}" }
            working = false
        }.also { it.isDaemon = true }.start()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) bg("Import") {
            val item = Vault.importUri(ctx, uri)
            if (item == null) "Already in the vault, nothing added."
            else "Imported ${item.name} as ${item.kind}."
        }
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).imePadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Vault", color = Mx.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ProButton("Close", onClose, color = Mx.Dim)
        }
        Text("Everything the app saves lives here: stored once, compressed, encrypted with a key that cannot leave the phone, and listed below.", color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))

        ProCard {
            val saved = if (stats.raw > 0) (100 - (stats.stored * 100 / stats.raw)).coerceIn(0, 99) else 0
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column { Text("${stats.items}", color = Mx.Text, fontSize = 24.sp, fontWeight = FontWeight.Bold); Text("items", color = Mx.Dim, fontSize = 11.sp) }
                Column { Text(fmt(stats.stored), color = Mx.Phosphor, fontSize = 24.sp, fontWeight = FontWeight.Bold); Text("on disk", color = Mx.Dim, fontSize = 11.sp) }
                Column { Text("$saved%", color = Mx.Info, fontSize = 24.sp, fontWeight = FontWeight.Bold); Text("space saved", color = Mx.Dim, fontSize = 11.sp) }
            }
            Text("${stats.objects} unique files, ${fmt(stats.raw)} before compression. Encryption: AES-256-GCM, ${Vault.keyHardware()}.", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        }

        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProButton("Save snapshot", { bg("Snapshot") { "Saved ${Vault.snapshot(ctx)} items." } }, help = "vault.panel")
            ProButton("Verify all", {
                bg("Verifying") { val (n, bad) = Vault.verify(); if (bad.isEmpty()) "All $n stored files decrypt and match their hash." else "PROBLEMS in ${bad.size} of $n:\n" + bad.take(5).joinToString("\n") }
            }, color = Mx.Info, help = "vault.verify")
            ProButton("Prune old", { bg("Pruning") { val n = Vault.prune(90, "snapshot") + Vault.prune(90, "crash"); "Removed $n snapshots and crash logs older than 90 days." } }, color = Mx.Amber, help = "vault.prune")
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProButton("Import file", { picker.launch(arrayOf("*/*")) }, color = Mx.Info, help = "vault.import")
            ProButton("Import from Downloads", {
                bg("Import") {
                    val (imported, skipped) = Vault.importFromDownloads(ctx)
                    if (imported == 0 && skipped == 0) "Nothing in Download/SecMon to import."
                    else "Imported $imported file(s), skipped $skipped already here."
                }
            }, color = Mx.Info, help = "vault.import")
        }
        Text("Moving from another phone? Export there, copy the files into Download/SecMon here, then Import. Files are re-encrypted under this phone's key.", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        if (msg.isNotEmpty()) Text(msg, color = Mx.Phosphor, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 8.dp))

        Row(Modifier.padding(top = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (k in listOf("all", "artifact", "bundle", "report", "evidence", "snapshot", "crash")) {
                val sel = kind == k
                val n = if (k == "all") stats.items else (stats.byKind[k] ?: 0)
                Text(
                    "$k $n", color = if (sel) Color.Black else Mx.Dim, fontSize = 12.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) Mx.Phosphor else Mx.Panel).semantics { role = Role.Button; selected = sel; contentDescription = "Show $k items, $n" }.helpClick("vault.panel") { kind = k }.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Mx.Panel).border(1.dp, Mx.Line, RoundedCornerShape(12.dp)).padding(12.dp)) {
            if (query.isEmpty()) Text("search name, note, case ID or hash", color = Mx.Dim, fontSize = 14.sp)
            BasicTextField(query, { query = it.take(60) }, textStyle = TextStyle(color = Mx.Text, fontSize = 14.sp), cursorBrush = SolidColor(Mx.Phosphor), modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search vault by name, note, case ID or hash" })
        }

        if (items.isEmpty()) Text(
            if (query.isNotBlank() || kind != "all") "No items match. Clear the search or pick another kind."
            else "Nothing saved yet. Open a case and collect, tap Save snapshot, or Import files from another phone.",
            color = Mx.Dim, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp)
        )
        for (item in items) {
            val isOpen = open == item.id
            Column(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(Mx.Panel).helpClick("vault.panel") { open = if (isOpen) null else item.id }.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = Mx.Text, fontSize = 13.sp, maxLines = 1)
                        Text("${CaseStore.iso(item.created)}  ${fmt(item.size)}", color = Mx.Dim, fontSize = 11.sp)
                    }
                    Pill(item.kind, when (item.kind) { "bundle" -> Mx.Info; "report" -> Mx.Violet; "artifact" -> Mx.Phosphor; "crash" -> Mx.Bad; else -> Mx.Dim })
                }
                if (isOpen) {
                    if (item.caseId.isNotEmpty()) Text("case ${item.caseId}", color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 6.dp))
                    if (item.note.isNotEmpty()) Text(item.note, color = Mx.Dim, fontSize = 11.sp)
                    Text("sha256 ${item.sha}", color = Mx.Dim, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProButton("Export", { bg("Export") { "Saved to " + Vault.export(ctx, item.id) } }, help = "vault.export")
                        if (confirm == item.id) ProButton("Really delete", { Vault.delete(item.id); confirm = null; open = null }, color = Mx.Bad)
                        else ProButton("Delete", { confirm = item.id }, color = Mx.Amber)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
