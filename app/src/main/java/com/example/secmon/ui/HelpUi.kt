package com.example.secmon.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.core.Help

/**
 * Drop-in replacement for the Material TextButton in this package. Same call shape, plus:
 * pass help = "topic.id" and a long-press opens that help topic (tap still does the action).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    help: String? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier.defaultMinSize(minHeight = 40.dp).clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = {
                    if (help != null) Help.used(help)
                    onClick()
                },
                onLongClick = if (help != null) ({ Help.show(help) }) else null
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content
    )
}

/** Tap does the action; long-press shows the help topic. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.helpClick(topic: String, onClick: () -> Unit): Modifier =
    this.combinedClickable(
        onClick = {
            Help.used(topic)
            onClick()
        },
        onLongClick = { Help.show(topic) }
    )

@Composable
private fun Sec(label: String, body: String, mono: Boolean = false) {
    Text(label, color = Mx.Phosphor, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
    Text(body, color = Mx.Dim, fontSize = 12.sp)
}

/** Sits above every screen: the topic sheet and the full help index. */
@Composable
fun HelpOverlay() {
    val ctx = LocalContext.current
    val cur by Help.current.collectAsState()
    val idx by Help.indexOpen.collectAsState()
    BackHandler(enabled = cur != null || idx) {
        if (cur != null) Help.current.value = null else Help.indexOpen.value = false
    }
    if (idx) HelpIndex()
    val t = cur?.let { Help.topic(it) } ?: return
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f))
            .pointerInput(Unit) { detectTapGestures(onTap = { Help.current.value = null }) }
    ) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(max = 560.dp)
                .background(Mx.Panel).border(1.dp, Mx.Phosphor)
                .pointerInput(Unit) { detectTapGestures(onTap = {}) }
                .navigationBarsPadding().padding(12.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(t.title, color = Mx.Phosphor, fontSize = 15.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { Help.current.value = null }) { Text("[x]", color = Mx.Dim, fontSize = 12.sp) }
            }
            Text(
                "${t.area}  |  since ${if (t.since.startsWith("before")) t.since else "v" + t.since}",
                color = Mx.Dim, fontSize = 11.sp
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(t.what, color = Mx.Phosphor, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                Sec("HOW IT WORKS", t.tech)
                Text("COMMAND LINE", color = Mx.Phosphor, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
                Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.35f)).padding(8.dp)) {
                    for (c in t.cli) Text("$ $c", color = Mx.Phosphor, fontSize = 12.sp)
                }
                Text("Termux: bash ~/secmon/scripts/sec.sh <command>", color = Mx.Dim, fontSize = 11.sp)
                if (t.history.isNotEmpty()) Sec("HISTORY", t.history.joinToString("\n") { "- $it" })
                Sec("ON THIS PHONE", Help.usage(t.id))
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("secmon cli", t.cli.joinToString("\n")))
                }) { Text("[copy cli]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText("secmon help", Help.render(t)))
                }) { Text("[copy all]", color = Mx.Phosphor, fontSize = 12.sp) }
                TextButton(onClick = { Help.indexOpen.value = true; Help.current.value = null }) {
                    Text("[all topics]", color = Mx.Phosphor, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun HelpIndex() {
    var area by remember { mutableStateOf("Learn") }
    val areas = remember { Help.areas() }
    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("> HELP_", color = Mx.Phosphor, fontSize = 18.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = { Help.indexOpen.value = false }) { Text("[close]", color = Mx.Dim, fontSize = 12.sp) }
            }
            Text("Long-press any button, chip or card anywhere in the app for help on it.", color = Mx.Dim, fontSize = 11.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                for (a in areas) {
                    TextButton(onClick = { area = a }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(a, color = if (a == area) Mx.Phosphor else Mx.Dim, fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
            val list = remember(area) { Help.topics.filter { it.area == area } }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().background(Mx.Panel.copy(alpha = 0.9f)).border(1.dp, Mx.Line)) {
                items(list) { tp ->
                    Column(
                        Modifier.fillMaxWidth().helpClick(tp.id) { Help.show(tp.id) }
                            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(tp.title, color = Mx.Phosphor, fontSize = 13.sp)
                        Text(tp.what, color = Mx.Dim, fontSize = 11.sp, maxLines = 2)
                    }
                }
            }
        }
    }
}
