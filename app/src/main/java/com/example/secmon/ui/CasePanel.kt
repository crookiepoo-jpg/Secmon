package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.forensic.Acquire
import com.example.secmon.forensic.Bundler
import com.example.secmon.forensic.CaseStore
import com.example.secmon.forensic.Report
import com.example.secmon.forensic.Share
import java.io.File

@Composable
private fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Mx.Panel).border(1.dp, Mx.Line, RoundedCornerShape(12.dp)).padding(12.dp)) {
        if (value.isEmpty()) Text(hint, color = Mx.Dim, fontSize = 14.sp)
        BasicTextField(value, onChange, textStyle = TextStyle(color = Mx.Text, fontSize = 14.sp), cursorBrush = SolidColor(Mx.Phosphor), modifier = Modifier.fillMaxWidth())
    }
}

/** Case files: open a case, add notes, collect evidence from this phone, verify the custody chain, build the signed bundle and the report. */
@Composable
fun CasePanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val activeId by CaseStore.activeId.collectAsState()
    val ver by CaseStore.version.collectAsState()
    val busy by Acquire.busy.collectAsState()
    val acq by Acquire.status.collectAsState()
    var name by remember { mutableStateOf("") }
    var examiner by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }

    val c = remember(activeId, ver) { activeId?.let { CaseStore.get(it) } }
    val custody = remember(activeId, ver) { c?.let { CaseStore.custodyLog(it.id).takeLast(6).reversed() } ?: emptyList() }
    val hits = remember(activeId, query, ver) { if (c != null && query.length >= 2) CaseStore.search(c.id, query).take(12) else emptyList() }

    fun bg(label: String, f: () -> String) {
        if (working) return
        working = true; msg = "$label..."
        Thread {
            msg = try { f() } catch (e: Throwable) { "$label failed: ${e.javaClass.simpleName} ${e.message ?: ""}" }
            working = false
        }.also { it.isDaemon = true }.start()
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight(0.9f).imePadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Case file", color = Mx.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ProButton("Close", onClose, color = Mx.Dim)
        }
        if (c == null) {
            Text("Open a case to start recording. Every connection, approval and flag is then written into it with a tamper-evident chain of custody.", color = Mx.Dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp))
            Field(name, { name = it.take(80) }, "Case name")
            Spacer(Modifier.height(8.dp))
            Field(examiner, { examiner = it.take(60) }, "Examiner name")
            Spacer(Modifier.height(10.dp))
            ProButton("Open case", { CaseStore.open(name, examiner); msg = "Case opened." }, help = "case.panel")
            val old = remember(ver) { CaseStore.all().take(5) }
            if (old.isNotEmpty()) {
                SectionTitle("Earlier cases")
                for (o in old) Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(o.name, color = Mx.Text, fontSize = 13.sp); Text(o.id, color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace) }
                    if (o.closed == null) ProButton("Resume", { CaseStore.setActive(o.id) })
                    else Pill("closed", Mx.Dim)
                }
            }
        } else {
            ProCard {
                Text(c.name, color = Mx.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(c.id, color = Mx.Dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                Text("${c.examiner}   opened ${CaseStore.iso(c.opened)}", color = Mx.Dim, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp))
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("${CaseStore.count("events", c.id)} events", Mx.Info)
                    Pill("${CaseStore.count("artifacts", c.id)} artifacts", Mx.Violet)
                    Pill("${CaseStore.count("custody", c.id)} custody", Mx.Phosphor)
                }
            }

            SectionTitle("Collect")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProButton(if (busy) "Collecting..." else "Collect (no ADB)", { Acquire.start(ctx, false) { msg = it } }, help = "case.acquire")
                ProButton("Collect + ADB", { Acquire.start(ctx, true) { msg = it } }, color = Mx.Info, help = "case.acquire")
            }
            if (busy || acq.isNotEmpty()) Text(if (busy) "Working on: $acq" else acq, color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))

            SectionTitle("Add a note")
            Field(note, { note = it.take(500) }, "What did you observe?")
            Spacer(Modifier.height(8.dp))
            ProButton("Add note", { if (note.isNotBlank()) { CaseStore.note(note.trim(), c.examiner); note = ""; msg = "Note added." } })

            SectionTitle("Prove it")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProButton("Verify chain", { msg = CaseStore.verifyChain(c.id).second; CaseStore.custody(c.examiner, "chain verified", msg) }, help = "case.verify")
                ProButton(if (working) "Working..." else "Build signed bundle", {
                    bg("Building bundle") {
                        val r = Bundler.build(ctx, c.id)
                        "Bundle ${r.zip.name}\nSHA-256 ${r.zipSha.take(32)}...\nsigned by ${r.hw}\n" + (r.download?.let { "Saved to $it" } ?: "Saved in the app only (could not reach Downloads)")
                    }
                }, color = Mx.Info, help = "case.bundle")
            }
            Spacer(Modifier.height(8.dp))
            ProButton("Save report (HTML)", {
                bg("Report") {
                    val (ok, m) = CaseStore.verifyChain(c.id)
                    val info = com.example.secmon.forensic.Signer.ensure()
                    val v = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
                    val f = File(ctx.filesDir, "cases/${c.id}/report-${System.currentTimeMillis() / 1000}.html")
                    f.parentFile?.mkdirs()
                    f.writeText(Report.html(c, info.hardware, v, ok, m))
                    CaseStore.custody(c.examiner, "report saved", "${f.name} sha256=${com.example.secmon.forensic.Acquire.fileSha(f)}")
                    val where = Share.toDownloads(ctx, f, "text/html")
                    com.example.secmon.forensic.Vault.ingest(ctx, f, "report", f.name, c.id, "court-style report", deleteSource = true)
                    "Report saved to $where and kept in the vault"
                }
            }, color = Mx.Violet, help = "case.report")

            SectionTitle("Search this case")
            Field(query, { query = it.take(60) }, "address, app, device name, note...")
            for (h in hits) Column(Modifier.padding(vertical = 4.dp)) {
                Text(h.subject, color = Mx.Text, fontSize = 13.sp, maxLines = 1)
                Text("${CaseStore.iso(h.ts)}  ${h.kind}", color = Mx.Dim, fontSize = 11.sp)
            }

            SectionTitle("Chain of custody (latest)")
            for (r in custody) Column(Modifier.padding(vertical = 3.dp)) {
                Text("${r.action}  ${CaseStore.iso(r.ts)}", color = Mx.Text, fontSize = 12.sp, maxLines = 1)
                Text(r.hash.take(24), color = Mx.Dim, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProButton("Copy case ID", { ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("case", c.id)) }, color = Mx.Dim)
                ProButton("Close case", { CaseStore.close(c.id, c.examiner); msg = "Case closed. Build the bundle first if you have not." }, color = Mx.Amber)
            }
        }
        if (msg.isNotEmpty()) Text(msg, color = Mx.Phosphor, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 12.dp))
    }
}
