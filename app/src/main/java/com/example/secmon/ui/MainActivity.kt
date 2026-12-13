package com.example.secmon.ui

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.consumeWindowInsets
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
        // Edge-to-edge: screens pad for status bars, BottomBar pads for the nav bar.
        enableEdgeToEdge()
        AppGraph.init(applicationContext)
        com.example.secmon.core.DeviceBook.start(applicationContext)
        com.example.secmon.forensic.Forensics.start(applicationContext)
        com.example.secmon.forensic.Vault.init(applicationContext)
        com.example.secmon.forensic.Vault.autoSnapshot(applicationContext)
        setContent {
            MatrixTheme {
                var page by remember { mutableStateOf("dash") }
                BackHandler(enabled = page != "dash") { page = "dash" }
                androidx.compose.runtime.SideEffect { com.example.secmon.core.PerfAudit.screen = page }
                val perms = { permLauncher.launch(AppGraph.scanner.neededPermissions()) }
                val full = page == "map" || page == "sniffer" || page == "log"
                // NOTE: do NOT gate the bottom bar on WindowInsets.isImeVisible. On
                // 3-button-nav devices (e.g. Galaxy A42) the IME inset bottom includes
                // the navigation-bar height even with the keyboard closed, so
                // isImeVisible stays true forever and the bar never appears, making
                // the Map tab unreachable. The bar stays up; the keyboard overlays it.
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(com.example.secmon.ui.Mx.Bg)) {
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(
                            if (!full) Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars) else Modifier.weight(1f)
                        ) {
                            androidx.compose.animation.Crossfade(page, label = "page") { p ->
                                when (p) {
                                    "log" -> DebugScreen(onBack = { page = "dash" })
                                    "map" -> MapScreen(onBack = { page = "dash" }, onRequestPermissions = perms)
                                    "sniffer" -> SnifferScreen(onBack = { page = "dash" }, onStart = { requestCapture() }, onStop = { stopCapture() })
                                    "radar" -> ScanPage(onNavigate = { page = it })
                                    "timeline" -> TimelineScreen()
                                    "home" -> HomeScreen(
                                        onRequestPermissions = perms,
                                        onOpenSniffer = { page = "sniffer" },
                                        onOpenMap = { page = "map" },
                                        onOpenLog = { page = "log" }
                                    )
                                    else -> DashboardScreen(onNavigate = { page = it }, onRequestPermissions = perms)
                                }
                            }
                        }
                        if (!full) BottomBar(page) { page = it }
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
