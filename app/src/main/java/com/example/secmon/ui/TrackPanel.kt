package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.geo.BleTracker
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Bottom panel on the map while a Bluetooth LE device is being tracked. */
@Composable
fun TrackPanel(s: BleTracker.State, myLat: Double?, myLon: Double?, onStop: () -> Unit, onFocus: () -> Unit) {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    // If nothing is heard for 12 s, restart the filtered scan (Android sometimes drops long scans).
    LaunchedEffect(s.addr) {
        while (true) {
            delay(12_000)
            val cur = BleTracker.state.value ?: break
            if (System.currentTimeMillis() - cur.heardAt > 12_000) com.example.secmon.AppGraph.scanner.trackBle(cur.addr)
        }
    }
    val buzz by BleTracker.buzz.collectAsState()
    val st = ((s.smooth + 95f) / 55f).coerceIn(0f, 1f)
    val mark = if (s.trend > 0) "rising" else if (s.trend < 0) "falling" else "steady"
    Column(Modifier.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("> TRACKING ${s.label}", color = Mx.Phosphor, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
            TextButton(help = "ble.stop", onClick = onStop, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("[stop]", color = Mx.Amber, fontSize = 12.sp)
            }
        }
        Row(Modifier.fillMaxWidth().height(10.dp).background(Mx.Line)) {
            Box(Modifier.fillMaxWidth(st).fillMaxHeight().background(lerp(Color(0xFF2E7DFF), Color(0xFFFF3B30), st)))
        }
        Text("${s.smooth.roundToInt()} dBm smoothed (raw ${s.raw}), $mark, ${s.samples.size} trail points", color = Mx.Dim, fontSize = 11.sp)
        if (s.info.isNotEmpty()) Text(s.info, color = Mx.Dim, fontSize = 11.sp)
        Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
            for (g in BleTracker.guidance(s, myLat, myLon, now)) Text(g, color = Mx.Phosphor, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(help = "ble.focus", onClick = onFocus, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text("[show fix]", color = Mx.Phosphor, fontSize = 12.sp)
            }
            TextButton(help = "ble.buzz", onClick = { BleTracker.setBuzz(!buzz) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(if (buzz) "[buzz:ON]" else "[buzz:off]", color = if (buzz) Mx.Phosphor else Mx.Dim, fontSize = 12.sp)
            }
            TextButton(
                help = "ble.copy",
                onClick = {
                    val la = s.estLat
                    val lo = s.estLon
                    if (la != null && lo != null) {
                        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(
                            ClipData.newPlainText("ble fix", "%.6f,%.6f".format(la, lo))
                        )
                    }
                },
                contentPadding = PaddingValues(horizontal = 6.dp)
            ) { Text("[copy fix]", color = Mx.Phosphor, fontSize = 12.sp) }
        }
    }
}
