package com.simplecraft.pdfcraft.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.simplecraft.pdfcraft.ui.theme.*

@Composable
internal fun OptionsPanel(label: String, expanded: Boolean, toggle: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val feedback = feedback()
    val rotation = androidx.compose.animation.core.animateFloatAsState(if (expanded) 180f else 0f,
        if (LocalReducedMotion.current) androidx.compose.animation.core.snap() else Motion.settle(),
        label = "Disclosure")
    val motion = if (LocalReducedMotion.current) Modifier else Modifier.animateContentSize(Motion.settle())
    val source = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().then(motion), shape = RoundedCornerShape(DocumentSpacing.corner),
        color = MaterialTheme.colorScheme.surfaceVariant) {
        Column {
            Row(
                Modifier.fillMaxWidth().heightIn(min = DocumentSpacing.touchTarget)
                    .clickable(interactionSource = source, indication = LocalIndication.current,
                        role = Role.Button, onClick = { feedback(android.view.HapticFeedbackConstants.CLOCK_TICK); toggle() })
                    .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                    .padding(horizontal = DocumentSpacing.item, vertical = DocumentSpacing.compact),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label.replaceFirstChar { it.titlecase() }, Modifier.weight(1f), style = DocumentTypography.label)
                Box(Modifier.press(source).graphicsLayer { rotationZ = rotation.value }) {
                    com.simplecraft.pdfcraft.ui.shell.ShellIcon(com.simplecraft.pdfcraft.R.drawable.ic_herb_chevron,
                        tint = colors.primary)
                }
            }
            if (expanded) {
                HorizontalDivider(color = colors.outlineVariant)
                Column(Modifier.padding(DocumentSpacing.item), content = content)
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
