package com.simplecraft.pdfcraft.ui.theme

import androidx.compose.animation.core.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView

internal val LocalHaptics = staticCompositionLocalOf { true }

@Composable
internal fun feedback(): (Int) -> Unit {
    val view = LocalView.current
    val enabled = LocalHaptics.current
    return { kind -> if (enabled) view.performHapticFeedback(kind) }
}

internal object Motion {
    const val transition = 220
    const val pressed = .97f
    fun <T> settle(): SpringSpec<T> = spring(dampingRatio = .9f, stiffness = 650f)
}

@Composable
internal fun Modifier.press(source: MutableInteractionSource): Modifier {
    if (LocalReducedMotion.current) return this
    val down by source.collectIsPressedAsState()
    val scale = animateFloatAsState(if (down) Motion.pressed else 1f,
        animationSpec = if (down) tween(55, easing = LinearOutSlowInEasing) else Motion.settle(), label = "Press")
    return graphicsLayer {
        val pressedScale = scale.value
        scaleX = pressedScale
        scaleY = pressedScale
    }
}
