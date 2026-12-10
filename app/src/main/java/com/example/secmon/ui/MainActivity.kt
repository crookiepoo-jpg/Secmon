package com.example.secmon.ui

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.example.secmon.AppGraph
import com.example.secmon.core.DebugLog
import com.example.secmon.geo.LocationTracker
import com.example.secmon.net.SnifferVpnService

class MainActivity : ComponentActivity() {
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        DebugLog.d("perm", it.entries.joinToString { e -> e.key.substringAfterLast('.') + "=" + e.value })
        if (AppGraph.scanOn.value) {
            AppGraph.scanner.stop()
            AppGraph.scanner.start()
        }
        LocationTracker.start(applicationContext)
        AppGraph.audit()
    }

    private val vpnLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        DebugLog.d("vpn", "permission result " + r.resultCode)
        if (r.resultCode == Activity.RESULT_OK) startCapture()
    }

    private fun requestCapture() {
        val i = VpnService.prepare(this)
        if (i != null) vpnLauncher.launch(i) else startCapture()
    }

    private fun startCapture() {
        DebugLog.d("vpn", "start capture")
        startService(Intent(this, SnifferVpnService::class.java).setAction(SnifferVpnService.ACTION_START))
    }

    private fun stopCapture() {
        DebugLog.d("vpn", "stop capture")
        startService(Intent(this, SnifferVpnService::class.java).setAction(SnifferVpnService.ACTION_STOP))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(applicationContext)
        setContent {
            MatrixTheme {
                var page by remember { mutableStateOf("home") }
                BackHandler(enabled = page != "home") { page = "home" }
                androidx.compose.runtime.SideEffect { com.example.secmon.core.PerfAudit.screen = page }
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                if (page == "log") {
                    DebugScreen(onBack = { page = "home" })
                } else if (page == "map") {
                    MapScreen(
                        onBack = { page = "home" },
                        onRequestPermissions = { permLauncher.launch(AppGraph.scanner.neededPermissions()) }
                    )
                } else if (page == "home") {
                    HomeScreen(
                        onRequestPermissions = { permLauncher.launch(AppGraph.scanner.neededPermissions()) },
                        onOpenSniffer = { page = "sniffer" },
                        onOpenMap = { page = "map" },
                        onOpenLog = { page = "log" }
                    )
                } else {
                    SnifferScreen(
                        onBack = { page = "home" },
                        onStart = { requestCapture() },
                        onStop = { stopCapture() }
                    )
                }
                com.example.secmon.ui.HelpOverlay()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (AppGraph.scanOn.value) AppGraph.nfc.enable(this)
    }

    override fun onPause() {
        AppGraph.nfc.disable(this)
        super.onPause()
    }
}
