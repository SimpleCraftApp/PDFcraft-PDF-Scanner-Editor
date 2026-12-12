package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.animation.core.*
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.simplecraft.pdfcraft.ui.theme.*
import androidx.annotation.DrawableRes
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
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
internal fun Toolbar(title: String, up: (() -> Unit)?, search: (() -> Unit)? = null, wordmark: Boolean = false,
    multi: (() -> Unit)? = null, settings: (() -> Unit)? = null) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.toolbar).padding(horizontal = Space.compact),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Start,
        ) {
            if (up != null) ToolbarAction(R.drawable.ic_shell_back, "Back", up)
            if (wordmark && up == null && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.1f) {
                ShellIcon(R.drawable.ic_herb_leaf, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                title,
                Modifier.weight(1f).semantics { heading() },
                style = if (wordmark) Type.wordmark else Type.screenTitle,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            if (search != null) ToolbarAction(R.drawable.ic_shell_search, "Search files", search)
            if (multi != null) ToolbarAction(R.drawable.ic_shell_select, "Select documents", multi)
            if (settings != null) ToolbarAction(R.drawable.ic_shell_settings, "Settings", settings)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun ToolbarAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    IconButton(onClick = onClick, modifier = Modifier.size(Space.touchTarget), interactionSource = source) {
        Box(Modifier.press(source)) { ShellIcon(icon, label) }
    }
}

@Composable
internal fun PrimaryNavigation(selected: Destination, rail: Boolean, onSelect: (Destination) -> Unit) {
    if (rail) {
        Column(Modifier.width(88.dp).fillMaxHeight().verticalScroll(rememberScrollState()).selectableGroup()) {
            primaryDestinations.forEach { destination ->
                NavigationItem(destination, selected == destination, Modifier.fillMaxWidth()) { onSelect(destination) }
            }
        }
    } else {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
                val width = maxWidth / primaryDestinations.size
                val direction = if (androidx.compose.ui.platform.LocalLayoutDirection.current ==
                    androidx.compose.ui.unit.LayoutDirection.Rtl) -1f else 1f
                val offset = animateDpAsState(width * primaryDestinations.indexOf(selected).coerceAtLeast(0),
                    if (LocalReducedMotion.current) snap() else Motion.settle(), label = "Destination")
                Box(Modifier.matchParentSize()) {
                    Box(Modifier.graphicsLayer { translationX = direction * offset.value.toPx() }
                        .width(width).fillMaxHeight().padding(4.dp)
                        .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(Space.corner)))
                }
                Row(Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                    primaryDestinations.forEach { destination ->
                        NavigationItem(destination, selected == destination, Modifier.weight(1f), false) { onSelect(destination) }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationItem(destination: Destination, selected: Boolean, modifier: Modifier, rail: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val icon = when (destination) {
        Destination.RECENT -> R.drawable.ic_shell_recent
        Destination.SAVED -> R.drawable.ic_shell_saved
        Destination.FILES -> R.drawable.ic_shell_folder
        Destination.TOOLS -> R.drawable.ic_shell_tools
        Destination.SETTINGS -> R.drawable.ic_shell_settings
    }
    val source = remember { MutableInteractionSource() }
    val haptic = feedback()
    val lift = animateDpAsState(if (selected) (-2).dp else 0.dp,
        if (LocalReducedMotion.current) snap() else androidx.compose.animation.core.spring(dampingRatio = .85f, stiffness = 850f),
        label = "Selected tab")
    Column(
        modifier.heightIn(min = Space.navigation)
            .selectable(selected, interactionSource = source, indication = LocalIndication.current, role = Role.Tab) {
                if (!selected) haptic(android.view.HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            .padding(vertical = Space.compact, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
    ) {
        Box(
            Modifier.graphicsLayer { translationY = lift.value.toPx() }.press(source).background(
                if (selected && rail) colors.secondaryContainer else Color.Transparent,
                RoundedCornerShape(Space.corner),
            ).padding(horizontal = Space.compact, vertical = 3.dp),
        ) {
            ShellIcon(icon, tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
        }
        Text(
            destination.label, color = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
            style = Type.caption.copy(fontWeight = if (selected) androidx.compose.ui.text.font.FontWeight.SemiBold
                else androidx.compose.ui.text.font.FontWeight.Medium),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun StateMessage(title: String, detail: String, action: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.item),
        verticalArrangement = Arrangement.spacedBy(Space.compact),
    ) {
        HorizontalDivider(Modifier.width(32.dp), color = MaterialTheme.colorScheme.primary)
        Text(title, Modifier.semantics { heading() }, style = Type.section)
        Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = Type.body)
        action?.invoke()
    }
}
