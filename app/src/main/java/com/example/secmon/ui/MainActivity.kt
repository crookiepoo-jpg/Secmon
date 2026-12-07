package com.example.secmon.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import com.example.secmon.AppGraph

class MainActivity : ComponentActivity() {
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (AppGraph.scanOn.value) {
            AppGraph.scanner.stop()
            AppGraph.scanner.start()
        }
        AppGraph.audit()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.init(applicationContext)
        setContent {
            MatrixTheme {
                HomeScreen(onRequestPermissions = { permLauncher.launch(AppGraph.scanner.neededPermissions()) })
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
