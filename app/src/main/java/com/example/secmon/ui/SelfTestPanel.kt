package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.core.SelfTest

/** Runs the self-test and shows each feature as OK, WARN or FAIL with the fix. */
@Composable
fun SelfTestPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var rows by remember { mutableStateOf<List<SelfTest.Check>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var openRow by remember { mutableStateOf(-1) }
    var dives by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val btn = PaddingValues(horizontal = 6.dp)

    fun run(deep: Boolean) {
        if (busy) return
        busy = true
        Thread {
            val r = try { SelfTest.run(ctx, deep) } catch (e: Throwable) { listOf(SelfTest.Check("app", "selftest", SelfTest.S.FAIL, "crashed: ${e.message}")) }
            rows = r
            busy = false
        }.also { it.isDaemon = true }.start()
    }

    val grant = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { run(false) }
    LaunchedEffect(Unit) { run(false) }

    val fails = rows.count { it.s == SelfTest.S.FAIL }
    val warns = rows.count { it.s == SelfTest.S.WARN }
    Column(Modifier.fillMaxWidth().heightIn(max = 460.dp).background(Mx.Panel.copy(alpha = 0.95f)).border(1.dp, Mx.Line).padding(8.dp)) {
        Text("> SELF TEST_", color = Mx.Phosphor, fontSize = 14.sp)
        Text(
            if (busy) "checking..." else if (rows.isEmpty()) "" else "$fails failed, $warns warnings, ${rows.size} checks",
            color = if (fails > 0) Color(0xFFFF4D3D) else if (warns > 0) Mx.Amber else Mx.Phosphor, fontSize = 12.sp
        )
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (rows.isNotEmpty()) Text("Tap any line for the deep dive.", color = Mx.Dim, fontSize = 10.sp)
            for ((idx, c) in rows.withIndex()) {
                val col = when (c.s) {
                    SelfTest.S.OK -> Mx.Phosphor
                    SelfTest.S.WARN -> Mx.Amber
                    SelfTest.S.FAIL -> Color(0xFFFF4D3D)
                    SelfTest.S.INFO -> Mx.Dim
                }
                val key = "${c.area}/${c.name}"
                Column(Modifier.fillMaxWidth().clickable {
                    if (openRow == idx) openRow = -1 else {
                        openRow = idx
                        if (!dives.containsKey(key)) {
                            dives = dives + (key to "reading live values...")
                            Thread {
                                val d = try { SelfTest.dive(ctx, c) } catch (e: Throwable) { "deep dive failed: ${e.message}" }
                                dives = dives + (key to d)
                            }.also { it.isDaemon = true }.start()
                        }
                    }
                }) {
                    Text((if (openRow == idx) "v " else "> ") + "${c.s.name}  ${c.area} / ${c.name}", color = col, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                    Text(c.detail, color = Mx.Dim, fontSize = 11.sp)
                    if (c.fix.isNotEmpty() && (c.s == SelfTest.S.FAIL || c.s == SelfTest.S.WARN)) Text("fix: ${c.fix}", color = Mx.Phosphor, fontSize = 11.sp)
                    if (openRow == idx) Text(
                        dives[key] ?: "", color = Mx.Phosphor, fontSize = 10.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).background(Mx.Panel).border(1.dp, Mx.Line).padding(6.dp)
                    )
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(help = "home.test", onClick = { run(false) }, contentPadding = btn) { Text(if (busy) "[...]" else "[recheck]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "home.test", onClick = { run(true) }, contentPadding = btn) { Text("[deep test]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "home.test", onClick = {
                val m = SelfTest.missingPermissions(ctx)
                if (m.isNotEmpty()) grant.launch(m.toTypedArray())
            }, contentPadding = btn) { Text("[grant missing]", color = Mx.Amber, fontSize = 12.sp) }
            TextButton(help = "home.test", onClick = {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }, contentPadding = btn) { Text("[app settings]", color = Mx.Phosphor, fontSize = 12.sp) }
            TextButton(help = "home.test", onClick = {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("selftest", SelfTest.render(rows)))
            }, contentPadding = btn) { Text("[copy report]", color = Mx.Dim, fontSize = 12.sp) }
            TextButton(help = "close", onClick = onClose, contentPadding = btn) { Text("[close]", color = Mx.Dim, fontSize = 12.sp) }
        }
    }
}
