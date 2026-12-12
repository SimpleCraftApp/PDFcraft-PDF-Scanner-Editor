package com.simplecraft.pdfcraft.ui.components

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.window.DialogProperties
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography

/** Preserve the native dialog window, focus trap, Back handling and caller security policy. */
@Composable
internal fun HerbDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismissRequest,
        properties = properties,
        containerColor = colors.surface,
        shape = MaterialTheme.shapes.large,
        title = title?.let { heading -> { ProvideTextStyle(DocumentTypography.screenTitle) { heading() } } },
        text = text?.let { content -> { ProvideTextStyle(DocumentTypography.body) { content() } } },
        confirmButton = confirmButton,
        dismissButton = dismissButton?.let { cancel ->
            { CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) { cancel() } }
        },
    )
}
