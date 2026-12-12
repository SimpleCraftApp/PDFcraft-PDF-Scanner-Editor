package com.simplecraft.pdfcraft.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography

@Composable
fun SectionHeading(text: String) {
    Text(text, modifier = Modifier.semantics { heading() }, style = DocumentTypography.section, color = MaterialTheme.colorScheme.onSurface)
}

@Composable
fun SettingRow(title: String, description: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val haptic = com.simplecraft.pdfcraft.ui.theme.feedback()
    Row(
        Modifier.fillMaxWidth().heightIn(min = DocumentSpacing.touchTarget)
            .toggleable(value = checked, role = Role.Switch, onValueChange = { value ->
                haptic(android.view.HapticFeedbackConstants.CLOCK_TICK)
                onCheckedChange(value)
            }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = DocumentTypography.body)
            Text(description, style = DocumentTypography.metadata, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = DocumentSpacing.touchTarget)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label)
    }
}
