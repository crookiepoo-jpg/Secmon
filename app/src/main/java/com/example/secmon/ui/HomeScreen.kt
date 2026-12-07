package com.example.secmon.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.AppGraph
import com.example.secmon.model.ConnState
import com.example.secmon.model.Connection

// Status colors stay fixed so they never get confused with the green theme.
val Green = Color(0xFF2ECC71)
val Blue = Color(0xFF3498DB)
val Red = Color(0xFFE74C3C)

fun ConnState.color() = when (this) {
    ConnState.ACTIVE_UNASSESSED -> Green
    ConnState.APPROVED_ACCESSED -> Blue
    ConnState.ENDED -> Red
}

fun ConnState.label() = when (this) {
    ConnState.ACTIVE_UNASSESSED -> "ACTIVE"
    ConnState.APPROVED_ACCESSED -> "APPROVED"
    ConnState.ENDED -> "ENDED"
}

@Composable
fun HomeScreen() {
    val conns by AppGraph.sessions.connections.collectAsState()
    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    fun run() {
        if (input.isBlank()) return
        output = AppGraph.registry.execute(input, AppGraph.consoleSession)
        input = ""
    }

    Box(Modifier.fillMaxSize().background(Mx.Bg)) {
        MatrixRain(Modifier.fillMaxSize())
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp)
        ) {
            Text("> SECMON_", style = MaterialTheme.typography.titleLarge, color = Mx.Phosphor)
            Text("connection monitor", fontSize = 12.sp, color = Mx.Dim)
            Spacer(Modifier.height(12.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConnState.entries.forEach { st ->
                    Column(
                        Modifier.weight(1f)
                            .background(Mx.Panel.copy(alpha = 0.9f))
                            .border(1.dp, st.color())
                            .padding(10.dp)
                    ) {
                        Text(st.label(), fontSize = 10.sp, color = st.color())
                        Text("${conns.count { it.state == st }}", style = MaterialTheme.typography.titleLarge, color = st.color())
                    }
                }
            }

            LazyColumn(Modifier.weight(1f).padding(top = 8.dp)) {
                items(conns.sortedByDescending { it.startedAt }, key = { it.id }) { ConnRow(it) }
            }

            if (output.isNotEmpty()) {
                Text(
                    output,
                    fontSize = 12.sp,
                    color = Mx.Phosphor,
                    modifier = Modifier.fillMaxWidth().background(Mx.Panel.copy(alpha = 0.92f)).padding(8.dp)
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                prefix = { Text("$ ", color = Mx.Phosphor) },
                placeholder = { Text("sec integrity check", color = Mx.Dim) },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = Mx.Phosphor,
                    unfocusedTextColor = Mx.Phosphor,
                    focusedBorderColor = Mx.Phosphor,
                    unfocusedBorderColor = Mx.Line,
                    cursorColor = Mx.Phosphor,
                    focusedContainerColor = Mx.Panel.copy(alpha = 0.92f),
                    unfocusedContainerColor = Mx.Panel.copy(alpha = 0.92f)
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { run() }),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done
                )
            )
        }
    }
}

@Composable
fun ConnRow(c: Connection) {
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Row(
            Modifier.fillMaxWidth().background(Mx.Panel.copy(alpha = 0.9f)).padding(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(Modifier.padding(top = 4.dp).size(10.dp).clip(CircleShape).background(c.state.color()))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("${c.source} · ${c.peer}", fontSize = 14.sp, color = Mx.Phosphor)
                Text("[${c.state.label()}] id ${c.id}", fontSize = 11.sp, color = c.state.color())
                c.flagReason?.let { Text("! $it", fontSize = 11.sp, color = Mx.Amber) }
            }
            if (c.endedAt == null && !c.approved) {
                TextButton(onClick = { AppGraph.sessions.approve(c.id) }) {
                    Text("[approve]", color = Mx.Phosphor, fontSize = 12.sp)
                }
            }
        }
    }
}
