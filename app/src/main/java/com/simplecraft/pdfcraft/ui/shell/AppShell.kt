package com.simplecraft.pdfcraft.ui.shell

import android.animation.ValueAnimator
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.simplecraft.pdfcraft.ui.theme.AppearanceStore
import com.simplecraft.pdfcraft.ui.theme.LocalReducedMotion
import kotlinx.coroutines.launch

@Composable
internal fun AppShell(appearance: AppearanceStore, debug: Boolean, version: String) {
    var route by rememberSaveable { mutableStateOf(Destination.HOME.route) }
    val navigation = ShellNavigation.restore(route, debug)
    val holder = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val back = navigation.back()
    val reducedMotion = LocalReducedMotion.current
    var backProgress by remember { mutableFloatStateOf(0f) }
    val navigateBack = { back?.let { route = it.route }; Unit }

    PredictiveBackHandler(enabled = back != null) { events ->
        try {
            events.collect { backProgress = it.progress }
            navigateBack()
        } finally {
            backProgress = 0f
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val view = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                context.startActivity(view)
            } catch (_: ActivityNotFoundException) {
                scope.launch { snackbar.showSnackbar("No PDF viewer is installed.") }
            } catch (_: SecurityException) {
                scope.launch { snackbar.showSnackbar("Android could not share this file with a PDF viewer.") }
            }
        }
    }
    val openPdf: () -> Unit = {
        try {
            picker.launch(arrayOf("application/pdf"))
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbar.showSnackbar("The Android file picker is unavailable.") }
        }
    }

    val colors = MaterialTheme.colorScheme
    val documents = InitialDocuments
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = useNavigationRail(maxWidth.value, maxHeight.value)
        val showNav = navigation.panel?.showsNavigation != false
        val select: (Destination) -> Unit = { route = navigation.select(it).route }
        val search: (() -> Unit)? = if (navigation.panel == null &&
            (navigation.destination == Destination.HOME || navigation.destination == Destination.FILES)
        ) {
            { route = navigation.open(Panel.SEARCH).route }
        } else null

        Scaffold(
            containerColor = colors.surface,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (rail && showNav) {
                    PrimaryNavigation(navigation.destination, rail = true, onSelect = select)
                    VerticalDivider(color = colors.outlineVariant)
                }
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Toolbar(
                        title = navigation.panel?.title ?: if (navigation.destination == Destination.HOME) {
                            "PDFcraft"
                        } else navigation.destination.label,
                        up = if (navigation.panel != null) navigateBack else null,
                        search = search,
                        wordmark = navigation.destination == Destination.HOME,
                    )
                    Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                        alpha = backContentAlpha(backProgress, reducedMotion, ValueAnimator.areAnimatorsEnabled())
                    }) {
                        val key = if (navigation.panel == Panel.SEARCH) Destination.FILES.route else navigation.route
                        holder.SaveableStateProvider(key) {
                            when (navigation.panel) {
                                Panel.APPEARANCE -> AppearancePage(appearance)
                                Panel.CATALOGUE -> CataloguePage()
                                Panel.SEARCH, null -> when (navigation.destination) {
                                    Destination.HOME -> HomePage(documents, openPdf) { select(Destination.TOOLS) }
                                    Destination.FILES -> FilesPage(navigation.panel == Panel.SEARCH, documents, openPdf)
                                    Destination.TOOLS -> ToolsPage(openPdf)
                                    Destination.SETTINGS -> SettingsPage(appearance.value, debug, version) {
                                        route = navigation.open(it).route
                                    }
                                }
                            }
                        }
                    }
                    if (!rail && showNav) PrimaryNavigation(navigation.destination, rail = false, onSelect = select)
                }
            }
        }
    }
}
