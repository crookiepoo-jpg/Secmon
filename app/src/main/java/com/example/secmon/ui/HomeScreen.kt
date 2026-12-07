package com.example.secmon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.model.ConnState
import com.example.secmon.model.Connection

val Green = Color(0xFF2ECC71); val Blue = Color(0xFF3498DB); val Red = Color(0xFFE74C3C)
fun ConnState.color() = when (this) {
    ConnState.ACTIVE_UNASSESSED -> Green; ConnState.APPROVED_ACCESSED -> Blue; ConnState.ENDED -> Red
}

@Composable
fun HomeScreen() {
    val conns by AppGraph.sessions.connections.collectAsState()
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    fun run() {
        output = AppGraph.registry.execute(input, AppGraph.consoleSession); input = ""
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)) {
        Text("Connection monitor", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ConnState.entries.forEach { st ->
                val n = conns.count { it.state == st }
                Surface(color = st.color().copy(alpha = 0.15f), shape = MaterialTheme.shapes.small, modifier = Modifier.weight(1f)) {
                    Column(Modifier.padding(10.dp)) {
                        Text(when (st) { ConnState.ACTIVE_UNASSESSED -> "Active"; ConnState.APPROVED_ACCESSED -> "Approved"; else -> "Past" }, fontSize = 11.sp)
                        Text("$n", style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
            items(conns.sortedByDescending { it.startedAt }, key = { it.id }) { ConnRow(it) }
        }
        if (output.isNotEmpty()) Text(output, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp))
        OutlinedTextField(
            value = input, onValueChange = { input = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("sec integrity check") },
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { run() }),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done)
        )
    }
}

@Composable
fun ConnRow(c: Connection) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 5.dp).size(10.dp).clip(CircleShape).background(c.state.color()))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${c.source} · ${c.peer}", style = MaterialTheme.typography.bodyMedium)
            Text(c.state.name.lowercase().replace('_', ' ') + " · id ${c.id}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            c.flagReason?.let { Text("⚠ $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
        }
        if (c.endedAt == null && !c.approved) TextButton(onClick = { AppGraph.sessions.approve(c.id) }) { Text("Approve") }
    }
    HorizontalDivider()
}
