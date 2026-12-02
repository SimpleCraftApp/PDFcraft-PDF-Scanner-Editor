package com.simplecraft.pdfcraft.ui.shell

import android.animation.ValueAnimator
import android.app.Activity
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
import androidx.core.net.toUri
import com.simplecraft.pdfcraft.documents.*
import com.simplecraft.pdfcraft.ui.theme.AppearanceStore
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing
import com.simplecraft.pdfcraft.ui.theme.LocalReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun AppShell(appearance: AppearanceStore, debug: Boolean, version: String, session: DocumentSession) {
    var route by rememberSaveable { mutableStateOf(Destination.HOME.route) }
    val navigation = ShellNavigation.restore(route, debug)
    val holder = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val repository = session.repository
    val intakeBusy by session.intakeBusy.collectAsState()
    var details by rememberSaveable { mutableStateOf<String?>(null) }
    var folders by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var selection by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val currentFolder = folders.lastOrNull()
    var checking by remember { mutableStateOf<String?>(null) }
    var checkingJob by remember { mutableStateOf<Job?>(null) }
    val back = navigation.back()
    val folderBack = navigation.destination == Destination.FILES && navigation.panel == null && currentFolder != null
    val reducedMotion = LocalReducedMotion.current
    var backProgress by remember { mutableFloatStateOf(0f) }

    fun notify(message: String?) {
        if (message != null) scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    fun deliver(result: IntakeResult) {
        result.documentId?.let {
            checkingJob?.cancel()
            checking = null
            details = it
        }
        notify(result.message)
    }

    LaunchedEffect(session) { session.intake.collect(::deliver) }

    val navigateBack: () -> Unit = {
        when {
            details != null -> {
                checkingJob?.cancel()
                details = null
            }
            selection.isNotEmpty() -> selection = arrayListOf()
            folderBack -> folders = ArrayList(folders.dropLast(1))
            back != null -> route = back.route
        }
    }
    PredictiveBackHandler(enabled = details != null || folderBack || back != null || selection.isNotEmpty()) { events ->
        try {
            events.collect { backProgress = it.progress }
            navigateBack()
        } finally {
            backProgress = 0f
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val response = result.data
        if (result.resultCode == Activity.RESULT_OK && response != null) {
            if ((response.clipData?.itemCount ?: 0) > MAX_PICKED) {
                notify("Select up to $MAX_PICKED PDFs at once.")
            } else {
                val uris = pickerUris(response)
                val persist = response.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0
                session.importPicked(uris, persist)
            }
        }
    }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data?.let(::validatedUri)
            if (uri == null) notify("This folder could not be selected.")
            else session.addFolder(uri)
        }
    }
    val editPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data?.let(::validatedUri)
            if (uri == null) notify("The folder could not be selected.") else session.authoriseEdits(uri)
        }
    }
    fun pick(multiple: Boolean) {
        try {
            picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = PDF_MIME
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            })
        } catch (_: ActivityNotFoundException) {
            notify("The Android file picker is unavailable.")
        }
    }
    val openPdf: () -> Unit = { pick(false) }
    val selectPdfs: () -> Unit = { pick(true) }
    val addFolder: () -> Unit = {
        try {
            treePicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
            })
        } catch (_: ActivityNotFoundException) {
            notify("The Android folder picker is unavailable.")
        }
    }
    val openRecord: (String) -> Unit = { id ->
        checkingJob?.cancel()
        details = id
        checking = id
        checkingJob = scope.launch {
            try { notify(repository.open(id).message) }
            finally { if (checking == id) checking = null }
        }
    }
    val refresh: () -> Unit = {
        val folder = currentFolder
        scope.launch {
            val source = folder?.let { repository.folder(it).first().getOrNull()?.source }
            repository.refresh(source?.let(::setOf))
        }
    }
    val management = rememberManagementUi(
        session, ::notify,
        authoriseEdits = { initial ->
            try {
                editPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
                    initial?.let { putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, it.toUri()) }
                })
            } catch (_: ActivityNotFoundException) {
                notify("The Android folder picker is unavailable.")
            }
        },
        openRecord = openRecord,
    )

    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = useNavigationRail(maxWidth.value, maxHeight.value)
        val showNav = details == null && navigation.panel?.showsNavigation != false
        val select: (Destination) -> Unit = { selection = arrayListOf(); route = navigation.select(it).route }
        val search: (() -> Unit)? = if (details == null && navigation.panel == null &&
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
                        title = (if (details != null) "Document details" else navigation.panel?.title) ?: if (navigation.destination == Destination.HOME) {
                            "PDFcraft"
                        } else navigation.destination.label,
                        up = if (details != null || navigation.panel != null || folderBack || selection.isNotEmpty()) navigateBack else null,
                        search = search,
                        wordmark = details == null && navigation.destination == Destination.HOME,
                    )
                    if (intakeBusy) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = DocumentSpacing.screen),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Checking PDF access…", Modifier.weight(1f))
                            TextButton(onClick = session::cancelIntake) { Text("Cancel") }
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer {
                        alpha = backContentAlpha(backProgress, reducedMotion, ValueAnimator.areAnimatorsEnabled())
                    }) {
                        val currentDetails = details
                        if (currentDetails != null) {
                            key(currentDetails) { DetailsPage(currentDetails, session, checking == currentDetails, openPdf, management) }
                        } else {
                            val key = if (navigation.panel == Panel.SEARCH) Destination.FILES.route else navigation.route
                            holder.SaveableStateProvider(key) {
                                when (navigation.panel) {
                                    Panel.APPEARANCE -> AppearancePage(appearance)
                                    Panel.CATALOGUE -> CataloguePage()
                                    Panel.SEARCH, null -> when (navigation.destination) {
                                        Destination.HOME -> HomePage(
                                            repository, openPdf, openRecord, browseFiles = { select(Destination.FILES) },
                                            allTools = { select(Destination.TOOLS) },
                                        )
                                        Destination.FILES -> FilesPage(
                                            navigation.panel == Panel.SEARCH, currentFolder, repository,
                                            openPdf, selectPdfs, addFolder, refresh,
                                            enterFolder = {
                                                if (it !in folders) folders = ArrayList(folders + it)
                                                if (navigation.panel == Panel.SEARCH) route = Destination.FILES.route
                                            },
                                            openRecord = openRecord,
                                            session = session,
                                            management = management,
                                            selectedIds = selection,
                                            selectIds = { selection = ArrayList(it) },
                                            closeSearch = { if (navigation.panel == Panel.SEARCH) route = Destination.FILES.route },
                                        )
                                        Destination.TOOLS -> ToolsPage(openPdf)
                                        Destination.SETTINGS -> SettingsPage(appearance.value, debug, version) {
                                            route = navigation.open(it).route
                                        }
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
