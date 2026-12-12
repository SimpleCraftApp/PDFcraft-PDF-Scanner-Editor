package com.simplecraft.pdfcraft.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.simplecraft.pdfcraft.ui.theme.*

@Composable
internal fun OptionsPanel(label: String, expanded: Boolean, toggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val motion = if (LocalReducedMotion.current) Modifier else Modifier.animateContentSize(tween(Motion.transition))
    Surface(Modifier.fillMaxWidth().then(motion), shape = RoundedCornerShape(DocumentSpacing.corner),
        color = MaterialTheme.colorScheme.surfaceVariant) {
        Column(Modifier.padding(horizontal = DocumentSpacing.item)) {
            TextButton(onClick = toggle) { Text(if (expanded) "Hide $label" else "Show $label") }
            if (expanded) {
                content()
                Spacer(Modifier.height(DocumentSpacing.item))
            }
        }
    }
}

@Composable
internal fun WorkflowNote(message: String) {
    Surface(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(DocumentSpacing.corner)) {
        Text(message, Modifier.padding(DocumentSpacing.item), style = DocumentTypography.body)
    }
}
