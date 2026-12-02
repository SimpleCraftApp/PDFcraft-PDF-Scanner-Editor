package com.simplecraft.pdfcraft.ui.shell

internal enum class Destination(val route: String, val label: String) {
    HOME("home", "Home"),
    FILES("files", "Files"),
    TOOLS("tools", "Tools"),
    SETTINGS("settings", "Settings"),
}

internal enum class Panel(val route: String, val parent: Destination, val title: String, val showsNavigation: Boolean = true) {
    SEARCH("files/search", Destination.FILES, "Search files"),
    APPEARANCE("settings/appearance", Destination.SETTINGS, "Appearance"),
    CATALOGUE("settings/catalogue", Destination.SETTINGS, "Component catalogue", showsNavigation = false),
}

internal data class ShellNavigation(
    val destination: Destination = Destination.HOME,
    val panel: Panel? = null,
) {
    val route: String get() = panel?.route ?: destination.route

    fun select(destination: Destination): ShellNavigation =
        if (this.destination == destination && panel == null) this else ShellNavigation(destination)

    fun open(panel: Panel) = ShellNavigation(panel.parent, panel)

    fun back(): ShellNavigation? = when {
        panel != null -> ShellNavigation(destination)
        destination != Destination.HOME -> ShellNavigation()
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
            return ShellNavigation(Destination.entries.firstOrNull { it.route == route } ?: Destination.HOME)
        }
    }
}

internal fun useNavigationRail(width: Float, height: Float): Boolean =
    width >= 600 || (width >= 520 && height < 480)

internal fun backContentAlpha(progress: Float, reduceMotion: Boolean, systemMotion: Boolean): Float =
    if (reduceMotion || !systemMotion) 1f else 1f - 0.14f * progress.coerceIn(0f, 1f)
