package com.simplecraft.pdfcraft

import android.graphics.Color
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import com.simplecraft.pdfcraft.documents.DocumentSession
import com.simplecraft.pdfcraft.ui.shell.AppShell
import com.simplecraft.pdfcraft.ui.theme.PdfcraftTheme
import com.simplecraft.pdfcraft.ui.theme.rememberAppearanceStore

class MainActivity : ComponentActivity() {
    private val capture by lazy { CapturePolicy(window) }
    private var unlocked by androidx.compose.runtime.mutableStateOf(false)
    private val documents by lazy { ViewModelProvider(this)[DocumentSession::class.java] }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        capture.foreground(false)
        enableEdgeToEdge()
        if (savedInstanceState == null) deliverDocument(intent)
        setContent {
            val store = rememberAppearanceStore(this)
            androidx.compose.runtime.CompositionLocalProvider(LocalCapturePolicy provides capture) {
                PdfcraftTheme(store.value) {
                    val darkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.45f
                    SideEffect {
                        capture.preference(store.value.privateScreens)
                        val style = if (darkSurface) SystemBarStyle.dark(Color.TRANSPARENT)
                        else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                        enableEdgeToEdge(style, style)
                        window.isNavigationBarContrastEnforced = false
                    }
                    if (BuildConfig.STRUCTURAL_TOOLS && !unlocked &&
                        getSharedPreferences("security", MODE_PRIVATE).getBoolean("locked", false)) {
                        com.simplecraft.pdfcraft.structural.DeviceGate("Unlock PDFcraft") { unlocked = true }
                    } else AppShell(store, BuildConfig.DEBUG, BuildConfig.VERSION_NAME, documents)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        capture.foreground(true)
    }

    override fun onPause() {
        capture.foreground(false)
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        documents.start()
    }

    override fun onStop() {
        unlocked = false
        documents.stop(retainReader = isChangingConfigurations)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        deliverDocument(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        documents.reader.trimMemory()
    }

    private fun deliverDocument(source: Intent) {
        documents.receive(source)
        // Consume this delivery once. Keep the reader route in saved UI state.
        setIntent(Intent(Intent.ACTION_MAIN))
    }
}
