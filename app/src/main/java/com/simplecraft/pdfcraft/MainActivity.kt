package com.simplecraft.pdfcraft

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.luminance
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.simplecraft.pdfcraft.ui.shell.AppShell
import com.simplecraft.pdfcraft.ui.theme.PdfcraftTheme
import com.simplecraft.pdfcraft.ui.theme.rememberAppearanceStore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val store = rememberAppearanceStore(this)
            PdfcraftTheme(store.value) {
                val darkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.45f
                SideEffect {
                    val style = if (darkSurface) SystemBarStyle.dark(Color.TRANSPARENT)
                    else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    enableEdgeToEdge(style, style)
                    window.isNavigationBarContrastEnforced = false
                }
                AppShell(store, BuildConfig.DEBUG, BuildConfig.VERSION_NAME)
            }
        }
    }
}
