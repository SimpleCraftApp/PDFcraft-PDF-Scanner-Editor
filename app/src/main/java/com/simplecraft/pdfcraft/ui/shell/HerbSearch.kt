package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography

@Composable
internal fun HerbSearch(value: String, hint: String, back: (() -> Unit)? = null, change: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    var active by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    val focusAmount = androidx.compose.animation.core.animateFloatAsState(if (active) 1f else 0f,
        if (com.simplecraft.pdfcraft.ui.theme.LocalReducedMotion.current) androidx.compose.animation.core.snap()
        else androidx.compose.animation.core.tween(110), label = "Search focus")
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).background(colors.surfaceVariant, shape)
        .border(1.dp, colors.primary.copy(alpha = focusAmount.value), shape),
        verticalAlignment = Alignment.CenterVertically) {
        if (back != null) IconButton(onClick = back) { ShellIcon(R.drawable.ic_shell_back, "Leave search") }
        else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            ShellIcon(R.drawable.ic_shell_search, tint = colors.primary)
        }
        BasicTextField(value, change, Modifier.weight(1f).focusRequester(focus)
            .onFocusChanged { active = it.isFocused }.semantics { contentDescription = hint },
            singleLine = true, textStyle = DocumentTypography.body.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard.clearFocus() }),
            decorationBox = { input ->
                Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, style = DocumentTypography.body, color = colors.onSurfaceVariant)
                    input()
                }
            })
        if (value.isNotEmpty()) IconButton(onClick = { change(""); focus.requestFocus() }) {
            ShellIcon(R.drawable.ic_shell_clear, "Clear search")
        } else Spacer(Modifier.width(12.dp))
    }
    if (back != null) LaunchedEffect(Unit) { focus.requestFocus() }
}
