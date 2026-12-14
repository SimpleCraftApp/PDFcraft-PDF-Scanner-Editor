package com.simplecraft.pdfcraft.ui.shell

import com.simplecraft.pdfcraft.documents.ViewMode

internal enum class Destination(val route: String, val label: String) {
    FILES("files", "Files"),
    RECENT("recent", "Recent"),
    SAVED("saved", "Saved"),
    TOOLS("tools", "Tools"),
    SETTINGS("settings", "Settings"),
}

internal val primaryDestinations = Destination.entries.filterNot { it == Destination.SETTINGS }

internal enum class Panel(val route: String, val parent: Destination, val title: String, val showsNavigation: Boolean = true) {
    SEARCH("files/search", Destination.FILES, "Search files", false),
    READER("settings/reader", Destination.SETTINGS, "Reader preferences"),
    STORAGE("settings/storage", Destination.SETTINGS, "Storage & data"),
    PRIVACY("settings/privacy", Destination.SETTINGS, "Privacy & security"),
    ABOUT("settings/about", Destination.SETTINGS, "About PDFcraft"),
    LICENCES("settings/about/licences", Destination.SETTINGS, "Open-source licences"),
    APPEARANCE("settings/appearance", Destination.SETTINGS, "Appearance"),
    CATALOGUE("settings/catalogue", Destination.SETTINGS, "Component catalogue", showsNavigation = false),
}

internal data class ShellNavigation(
    val destination: Destination = Destination.FILES,
    val panel: Panel? = null,
) {
    val route: String get() = panel?.route ?: destination.route

    fun select(destination: Destination): ShellNavigation =
        if (this.destination == destination && panel == null) this else ShellNavigation(destination)

    fun open(panel: Panel) = ShellNavigation(panel.parent, panel)

    fun back(): ShellNavigation? = when {
        panel == Panel.LICENCES -> ShellNavigation(Destination.SETTINGS, Panel.ABOUT)
        panel != null -> ShellNavigation(destination)
        destination != Destination.FILES -> ShellNavigation()
        else -> null
    }

    companion object {
        // Stable internal routes can also serve a future, validated external link mapping.
        fun restore(route: String, debug: Boolean): ShellNavigation {
            val panel = Panel.entries.firstOrNull { it.route == route }
            if (panel != null) {
                return if (panel == Panel.CATALOGUE && !debug) {
                    ShellNavigation(Destination.SETTINGS)
                } else {
                    ShellNavigation(panel.parent, panel)
                }
            }
            return ShellNavigation(Destination.entries.firstOrNull { it.route == route } ?: Destination.FILES)
        }
    }
}

internal fun toolColumns(widthDp: Float, fontScale: Float) =
    (widthDp / (78 * fontScale.coerceAtLeast(1f))).toInt().coerceIn(1, 6)

internal fun libraryModes(destination: Destination) = when (destination) {
    Destination.SAVED -> listOf(ViewMode.FAVOURITES, ViewMode.BOOKMARKS, ViewMode.COLLECTION)
    Destination.RECENT -> listOf(ViewMode.RECENT, ViewMode.ADDED, ViewMode.MODIFIED)
    else -> listOf(ViewMode.ALL, ViewMode.FOLDER, ViewMode.LARGE)
}

internal fun useNavigationRail(width: Float, height: Float): Boolean =
    width >= 600 || (width >= 520 && height < 480)

internal fun backContentAlpha(progress: Float, reduceMotion: Boolean, systemMotion: Boolean): Float =
    if (reduceMotion || !systemMotion) 1f else 1f - 0.14f * progress.coerceIn(0f, 1f)
