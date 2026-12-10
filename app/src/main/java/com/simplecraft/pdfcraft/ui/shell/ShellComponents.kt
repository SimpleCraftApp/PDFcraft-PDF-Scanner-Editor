package com.simplecraft.pdfcraft.ui.shell

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography as Type

@Composable
internal fun ShellIcon(@DrawableRes icon: Int, label: String? = null, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), label, Modifier.size(Space.icon), tint)
}

@Composable
internal fun Toolbar(title: String, up: (() -> Unit)?, search: (() -> Unit)? = null, wordmark: Boolean = false) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.toolbar).padding(horizontal = Space.screen),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.compact),
        ) {
            if (up != null) IconButton(onClick = up) { ShellIcon(R.drawable.ic_shell_back, "Back") }
            Text(
                title,
                Modifier.weight(1f).semantics { heading() },
                style = if (wordmark) Type.wordmark else Type.screenTitle,
            )
            if (search != null) IconButton(onClick = search) {
                ShellIcon(R.drawable.ic_shell_search, "Search files")
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
internal fun PrimaryNavigation(selected: Destination, rail: Boolean, onSelect: (Destination) -> Unit) {
    if (rail) {
        Column(Modifier.width(88.dp).fillMaxHeight().verticalScroll(rememberScrollState()).selectableGroup()) {
            Destination.entries.forEach { destination ->
                NavigationItem(destination, selected == destination, Modifier.fillMaxWidth()) { onSelect(destination) }
            }
        }
    } else {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                Destination.entries.forEach { destination ->
                    NavigationItem(destination, selected == destination, Modifier.weight(1f)) { onSelect(destination) }
                }
            }
        }
    }
}

@Composable
private fun NavigationItem(destination: Destination, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val icon = when (destination) {
        Destination.HOME -> R.drawable.ic_shell_home
        Destination.FILES -> R.drawable.ic_shell_folder
        Destination.TOOLS -> R.drawable.ic_shell_tools
        Destination.SETTINGS -> R.drawable.ic_shell_settings
    }
    Column(
        modifier.heightIn(min = Space.navigation)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = Space.compact, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.background(
                if (selected) colors.primary.copy(alpha = 0.13f) else Color.Transparent,
                RoundedCornerShape(Space.corner),
            ).padding(horizontal = Space.compact, vertical = 3.dp),
        ) {
            ShellIcon(icon, tint = if (selected) colors.primary else colors.onSurfaceVariant)
        }
        Text(
            destination.label, color = if (selected) colors.primary else colors.onSurfaceVariant,
            style = Type.caption, textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun ToolRow(tool: PdfTool, open: () -> Unit) {
    val available = tool.capability != ToolCapability.PLANNED
    val behavior = if (available) Modifier.clickable(role = Role.Button, onClick = open)
    else Modifier.semantics(mergeDescendants = true) { disabled() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touchTarget).then(behavior)
            .padding(vertical = Space.compact),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.item),
    ) {
        ShellIcon(tool.icon, tint = if (available) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(tool.label, Modifier.weight(1f), style = Type.body)
        if (available) ShellIcon(R.drawable.ic_shell_forward)
        else Text(if (tool.requiresQualification) "Qualification build only" else "Planned",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = Type.caption)
    }
}

@Composable
internal fun StateMessage(title: String, detail: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.item),
        verticalArrangement = Arrangement.spacedBy(Space.compact),
    ) {
        Text(title, style = Type.section)
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = Type.body)
        action?.invoke()
    }
}
