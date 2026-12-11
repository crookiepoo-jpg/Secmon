package com.example.secmon.ui

import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.secmon.core.AdbPair
import com.example.secmon.core.DebugLog

/**
 * Full-screen warning shown over the lock screen when something other than the owner connects to ADB.
 * Started by scripts/adbshield.sh: am start -n com.example.secmon/.ui.AlertActivity --es ip x --ei port n
 */
class AlertActivity : ComponentActivity() {
    private var ip by mutableStateOf("unknown")
    private var port by mutableStateOf(0)
    private var state by mutableStateOf("")

    private fun read(i: android.content.Intent?) {
        ip = i?.getStringExtra("ip") ?: "unknown"
        port = i?.getIntExtra("port", 0) ?: 0
        state = i?.getStringExtra("state") ?: ""
        DebugLog.d("shield", "alert from $ip port $port $state")
        val v = getSystemService(Vibrator::class.java)
        if (v != null && Build.VERSION.SDK_INT >= 26) {
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 700), -1))
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )
        read(intent)
        setContent {
            val pulse by rememberInfiniteTransition(label = "p").animateFloat(
                0.15f, 0.55f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "a"
            )
            Box(Modifier.fillMaxSize().background(Color(0xFF080000))) {
                Box(Modifier.fillMaxSize().background(Color(0xFFFF1A1A).copy(alpha = pulse * 0.35f)))
                Column(
                    Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Canvas(Modifier.size(260.dp)) { drawSkull() }
                    Text("UNAUTHORIZED ADB ACCESS", color = Color(0xFFFF3B30), fontSize = 22.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp))
                    Text("A device that is not you tried to reach this phone.", color = Color.White, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                    Text("from $ip" + (if (port > 0) "  port $port" else "") + (if (state.isNotEmpty()) "  $state" else ""), color = Mx.Amber, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
                    Text("Logged. Nothing was approved.", color = Mx.Dim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(help = "adb.shield", onClick = { AdbPair.closeTcp(this@AlertActivity) }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Text("[lock down 5555]", color = Mx.Amber, fontSize = 14.sp)
                        }
                        TextButton(help = "adb.shield", onClick = { finish() }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Text("[dismiss]", color = Color.White, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        read(intent)
    }
}

/** Skull and crossbones, drawn from basic shapes inside a square. */
private fun DrawScope.drawSkull() {
    val s = size.minDimension
    val bone = Color(0xFFF0EBDD)
    val dark = Color(0xFF080000)
    val w = s * 0.075f
    fun p(x: Float, y: Float) = Offset(x * s, y * s)
    // crossbones with a knob pair on each end
    for ((a, b) in listOf(Pair(p(0.10f, 0.52f), p(0.90f, 0.98f)), Pair(p(0.90f, 0.52f), p(0.10f, 0.98f)))) {
        drawLine(bone, a, b, w, StrokeCap.Round)
        for (e in listOf(a, b)) {
            val dx = if (e.x < s / 2) -1f else 1f
            drawCircle(bone, w * 0.75f, Offset(e.x + dx * w * 0.2f, e.y - w * 0.6f))
            drawCircle(bone, w * 0.75f, Offset(e.x + dx * w * 0.2f, e.y + w * 0.6f))
        }
    }
    // cranium and jaw
    drawCircle(bone, s * 0.27f, p(0.50f, 0.34f))
    drawRoundRect(bone, p(0.33f, 0.46f), Size(s * 0.34f, s * 0.20f), CornerRadius(s * 0.04f))
    // eye sockets
    drawCircle(dark, s * 0.075f, p(0.41f, 0.36f))
    drawCircle(dark, s * 0.075f, p(0.59f, 0.36f))
    // nose
    val nose = Path().apply {
        moveTo(0.50f * s, 0.42f * s); lineTo(0.465f * s, 0.505f * s); lineTo(0.535f * s, 0.505f * s); close()
    }
    drawPath(nose, dark)
    // teeth
    for (i in 0..4) {
        val x = 0.395f + i * 0.0525f
        drawLine(dark, p(x, 0.56f), p(x, 0.65f), s * 0.008f)
    }
    drawLine(dark, p(0.35f, 0.56f), p(0.65f, 0.56f), s * 0.008f)
}
