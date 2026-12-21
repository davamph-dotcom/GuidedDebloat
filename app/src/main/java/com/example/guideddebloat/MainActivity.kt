package com.example.guideddebloat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.Color
import com.example.guideddebloat.shizuku.ShizukuManager
import com.example.guideddebloat.ui.App
import com.example.guideddebloat.ui.FileTransferInbox
import com.example.guideddebloat.ui.MainViewModel
import com.example.guideddebloat.ui.theme.GuidedDebloatTheme

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        AppLog.init(this)
        ShizukuManager.init(this)
        FileTransferInbox.accept(this, intent)
        // Suite v7.1: sfondo edge-to-edge come TrascriviLibera; insets e
        // contrasto icone barra di sistema gestiti in App.kt.
        enableEdgeToEdge()
        setContent {
            GuidedDebloatTheme(vm.background, vm.themeMode, vm.palette, vm.glassIntensity) {
                Surface(color = Color.Transparent) { App(vm) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        FileTransferInbox.accept(this, intent)
    }

    override fun onResume() { super.onResume(); ShizukuManager.refresh() }
    override fun onDestroy() { ShizukuManager.release(); super.onDestroy() }
}
