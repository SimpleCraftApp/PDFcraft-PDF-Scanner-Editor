package com.simplecraft.pdfcraft

import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.compose.runtime.*

internal class CapturePolicy(private val window: Window) {
    private var owners = 0
    private var privateByChoice = false
    private var paused = true
    private var generation = 0

    fun foreground(active: Boolean) { paused = !active; update() }
    fun preference(enabled: Boolean) {
        if (privateByChoice != enabled) { privateByChoice = enabled; update() }
    }
    fun acquire() { owners++; update() }
    fun release() { check(owners > 0); owners--; update() }

    private fun update() {
        val ticket = ++generation
        if (requiresProtection(paused, privateByChoice, owners)) window.addFlags(FLAG_SECURE)
        else {
            // Let the replacement frame retire protected pixels. A new owner cancels this clear.
            val decor = window.decorView
            decor.postOnAnimation {
                decor.postOnAnimation {
                    if (generation == ticket && decor.isAttachedToWindow) window.clearFlags(FLAG_SECURE)
                }
            }
        }
    }
}

internal fun requiresProtection(paused: Boolean, preference: Boolean, owners: Int) =
    paused || preference || owners > 0

internal val LocalCapturePolicy = staticCompositionLocalOf<CapturePolicy?> { null }

@Composable
internal fun ProtectScreen() {
    val policy = LocalCapturePolicy.current
    DisposableEffect(policy) {
        policy?.acquire()
        onDispose { policy?.release() }
    }
}
