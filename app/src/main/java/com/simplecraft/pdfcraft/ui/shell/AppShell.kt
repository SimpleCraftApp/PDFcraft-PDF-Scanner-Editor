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
import com.simplecraft.pdfcraft.BuildConfig
import com.simplecraft.pdfcraft.ocr.OcrScreen
import com.simplecraft.pdfcraft.ocr.OcrSource
import com.simplecraft.pdfcraft.structural.CompressionScreen
import com.simplecraft.pdfcraft.structural.ContentEditingScreen
import com.simplecraft.pdfcraft.structural.ContentDraft
import com.simplecraft.pdfcraft.structural.EditEntry
import com.simplecraft.pdfcraft.structural.PdfEditingScreen
import com.simplecraft.pdfcraft.conversion.ConversionQueueState
import com.simplecraft.pdfcraft.conversion.ConversionRoute
import com.simplecraft.pdfcraft.conversion.ConversionScreen
import com.simplecraft.pdfcraft.structural.Manipulation
import com.simplecraft.pdfcraft.structural.ManipulationScreen
import com.simplecraft.pdfcraft.structural.OrganiserScreen
import com.simplecraft.pdfcraft.structural.ToolState
import com.simplecraft.pdfcraft.reader.ReaderPage
import com.simplecraft.pdfcraft.scanner.ScanScreen
import com.simplecraft.pdfcraft.ui.theme.AppearanceStore
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing
import com.simplecraft.pdfcraft.ui.theme.LocalReducedMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun AppShell(appearance: AppearanceStore, debug: Boolean, version: String, session: DocumentSession) {
    var route by rememberSaveable { mutableStateOf(Destination.FILES.route) }
    val navigation = ShellNavigation.restore(route, debug)
    val holder = rememberSaveableStateHolder()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val repository = session.repository
    val intakeBusy by session.intakeBusy.collectAsState()
    val readerState by session.reader.state.collectAsState()
    val jobs = if (BuildConfig.STRUCTURAL_TOOLS) session.manipulation else null
    val toolState = if (jobs != null) jobs.state.collectAsState().value else ToolState()
    val conversions = if (BuildConfig.STRUCTURAL_TOOLS) session.conversion else null
    val conversionState = if (conversions != null) conversions.state.collectAsState().value else ConversionQueueState()
    var conversionPage by rememberSaveable { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<EditEntry?>(null) }
    var editUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var editPage by remember { mutableIntStateOf(0) }
    val contentDraft = if (BuildConfig.STRUCTURAL_TOOLS) session.contentDraft else null
    var security by remember { mutableStateOf<PdfTool?>(null) }
    val contentOpen = contentDraft != null || security != null
    var ocrOpen by remember { mutableStateOf(false) }
    var ocrSource by remember { mutableStateOf<OcrSource?>(null) }
    var ocrPage by remember { mutableStateOf<Int?>(null) }
    var readerId by rememberSaveable { mutableStateOf<String?>(null) }
    var bookmarkRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var scannerOpen by rememberSaveable { mutableStateOf(false) }
    var organiserReader by rememberSaveable { mutableStateOf<String?>(null) }
    var organiserRoute by rememberSaveable { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf<String?>(null) }
    var folders by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var selection by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val currentFolder = folders.lastOrNull().takeIf { navigation.destination == Destination.FILES }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var settingsOrigin by rememberSaveable { mutableStateOf(Destination.FILES.route) }
    var notice by rememberSaveable { mutableStateOf<String?>(null) }
    val back = navigation.back()
    val folderBack = navigation.destination == Destination.FILES && navigation.panel == null && currentFolder != null
    val reducedMotion = LocalReducedMotion.current
    var backProgress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(jobs) { jobs?.recover() }

    fun startTool(tool: Manipulation, ids: List<String> = emptyList()) {
        val manager = jobs ?: return
        if (conversionState.route != null && conversions?.close() == false) return
        if (tool == Manipulation.ORGANISE) {
            if (toolState.tool != Manipulation.ORGANISE) {
                organiserReader = readerId
                organiserRoute = route
            }
            if (organiserReader == null || readerId != organiserReader) session.reader.hide()
        } else {
            session.reader.hide()
            organiserReader = null
            organiserRoute = null
        }
        readerId = null
        details = null
        route = Destination.TOOLS.route
        selection = arrayListOf()
        manager.open(tool, ids)
    }
    fun startConversion(action: ConversionRoute, ids: List<String> = emptyList(), page: Int? = null) {
        if (conversions == null || toolState.tool != null) return
        scannerOpen = false
        session.reader.hide()
        readerId = null
        details = null
        route = Destination.TOOLS.route
        selection = arrayListOf()
        conversionPage = page
        conversions.open(action, ids)
    }
    fun restoreOrganiserEntry() {
        route = organiserRoute ?: Destination.TOOLS.route
        readerId = organiserReader
        organiserReader = null
        organiserRoute = null
    }
    fun startEditing(entry: EditEntry, id: String? = null, page: Int = 0) {
        if (jobs == null || toolState.tool != null || conversionState.route != null) return
        scope.launch {
            editUri = id?.let { repository.readerEntry(it).getOrNull()?.first?.location?.uri?.toUri() }
            editPage = if (editUri == null) 0 else page
            session.reader.hide()
            readerId = null
            details = null
            route = Destination.TOOLS.route
            editing = entry
        }
    }
    fun startOcr(id: String? = null, page: Int? = null) {
        if (!BuildConfig.OCR_TOOLS || toolState.tool != null || conversionState.route != null || editing != null) return
        scope.launch {
            val record = id?.let { repository.readerEntry(it).getOrNull()?.first }
            ocrSource = record?.let { OcrSource(it.location.uri.toUri(), it.metadata.name, true) }
            ocrPage = page.takeIf { record != null }
            session.reader.hide()
            scannerOpen = false
            readerId = null
            details = null
            route = Destination.TOOLS.route
            ocrOpen = true
        }
    }
    fun startContent(id: String? = null, page: Int = 0) {
        if (jobs == null || contentOpen || toolState.tool != null || conversionState.route != null || editing != null || ocrOpen) return
        scope.launch {
            val uri = id?.let { repository.readerEntry(it).getOrNull()?.first?.location?.uri?.toUri() }
            session.reader.hide()
            readerId = null
            details = null
            route = Destination.TOOLS.route
            session.contentDraft = ContentDraft(uri, if (uri == null) 0 else page)
        }
    }
    val onTool: (PdfTool) -> Unit = { candidate ->
        if (candidate.capability == ToolCapability.SCAN) scannerOpen = true
        else if (candidate.capability == ToolCapability.OCR) startOcr()
        else if (candidate.capability == ToolCapability.SECURITY) security = candidate
        else if (candidate.capability == ToolCapability.CONTENT) startContent()
        else if (candidate.capability == ToolCapability.REVIEW) ToolRegistry.editing(candidate.id)?.let { startEditing(it) }
        else if (candidate.capability == ToolCapability.CONVERT) ToolRegistry.conversion(candidate.id)?.let { startConversion(it) }
        else ToolRegistry.manipulation(candidate.id)?.let { startTool(it) }
    }

    fun notify(message: String?) {
        if (message != null) scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    fun readDocument(id: String) {
        bookmarkRequest = null
        details = null
        session.reader.show(id, 0)
        readerId = id
    }

    fun deliver(result: IntakeResult) {
        result.documentId?.let(::readDocument)
        notify(result.message)
    }

    LaunchedEffect(session) { session.intake.collect(::deliver) }
    LaunchedEffect(session) { session.scanOpen.collect { scannerOpen = true } }
    LaunchedEffect(session, readerId, details, organiserReader, scannerOpen) {
        val id = readerId
        if (!scannerOpen && id != null && details == null) session.reader.show(id, 0)
        else if (organiserReader == null) session.reader.hide()
    }

    val navigateBack: () -> Unit = {
        when {
            scannerOpen -> scannerOpen = false
            details != null -> details = null
            readerId != null -> {
                session.reader.hide()
                readerId = null
            }
            conversionState.route != null -> conversions?.close()
            toolState.tool == Manipulation.ORGANISE -> {
                if (jobs?.organiserBack() == true) restoreOrganiserEntry()
            }
            toolState.tool != null -> jobs?.close()
            selection.isNotEmpty() || selecting -> {
                selection = arrayListOf()
                selecting = false
            }
            navigation.panel == Panel.LICENCES && notice != null -> notice = null
            navigation.destination == Destination.SETTINGS && navigation.panel == null -> route = settingsOrigin
            folderBack -> folders = ArrayList(folders.dropLast(1))
            back != null -> route = back.route
        }
    }
    PredictiveBackHandler(enabled = !contentOpen && !ocrOpen && editing == null && (scannerOpen || readerId != null || details != null || toolState.tool != null || conversionState.route != null ||
        folderBack || back != null || selecting || selection.isNotEmpty())) { events ->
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
    val openRecord: (String) -> Unit = ::readDocument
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
        val showNav = navigation.destination != Destination.SETTINGS && !contentOpen && !ocrOpen && editing == null && !scannerOpen && readerId == null && details == null && toolState.tool == null && conversionState.route == null && navigation.panel?.showsNavigation != false
        val select: (Destination) -> Unit = { selecting = false; selection = arrayListOf(); route = navigation.select(it).route }
        val search: (() -> Unit)? = if (readerId == null && details == null && navigation.panel == null &&
            navigation.destination == Destination.FILES
        ) {
            { route = navigation.open(Panel.SEARCH).route }
        } else null

        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                if (rail && showNav) {
                    PrimaryNavigation(navigation.destination, rail = true, onSelect = select)
                    VerticalDivider(color = colors.outlineVariant)
                }
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if ((navigation.panel != Panel.SEARCH || details != null || contentOpen || toolState.tool != null || conversionState.route != null || editing != null || ocrOpen || scannerOpen) && (scannerOpen || readerId == null || details != null)) Toolbar(
                        title = when {
                            contentOpen -> security?.label ?: "Edit PDF content"
                            ocrOpen -> "Offline OCR"
                            editing != null -> editing?.label ?: "Review PDF"
                            scannerOpen -> "Document scanner"
                            details != null -> "Document details"
                            readerId != null -> readerState.name ?: "PDF reader"
                            conversionState.route != null -> "Convert documents"
                            toolState.tool != null -> toolState.tool.title
                            else -> navigation.panel?.title ?: if (navigation.destination == Destination.FILES) "PDFcraft"
                            else navigation.destination.label
                        },
                        settings = if (showNav && navigation.panel == null && !selecting && selection.isEmpty()) ({
                            settingsOrigin = route
                            route = Destination.SETTINGS.route
                        }) else null,
                        multi = if (showNav && search != null && !selecting && selection.isEmpty()) ({ selecting = true }) else null,
                        up = if (navigation.destination == Destination.SETTINGS && !contentOpen || !contentOpen && !ocrOpen && editing == null && (scannerOpen || readerId != null || details != null || toolState.tool != null || conversionState.route != null || navigation.panel != null || folderBack || selecting || selection.isNotEmpty())) navigateBack else null,
                        search = search.takeIf { !selecting && selection.isEmpty() && !contentOpen && !ocrOpen && editing == null && !scannerOpen && toolState.tool == null && conversionState.route == null },
                        wordmark = showNav && !scannerOpen && readerId == null && details == null && navigation.destination == Destination.FILES,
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
                    Box(Modifier.weight(1f).fillMaxWidth()
                        .panelArrival(navigation.panel, reducedMotion)
                        .graphicsLayer {
                        alpha = backContentAlpha(backProgress, reducedMotion, ValueAnimator.areAnimatorsEnabled())
                    }) {
                        val currentDetails = details
                        val currentReader = readerId
                        val currentEditor = editing
                        if (BuildConfig.STRUCTURAL_TOOLS && security != null) {
                            com.simplecraft.pdfcraft.structural.SecurityScreen(checkNotNull(security).id) { security = null }
                        } else if (contentDraft != null) {
                            ContentEditingScreen(contentDraft) { session.contentDraft = null }
                        } else if (ocrOpen) {
                            OcrScreen(ocrSource, ocrPage, session.reader) { ocrOpen = false; ocrSource = null; ocrPage = null }
                        } else if (currentEditor != null) {
                            PdfEditingScreen(currentEditor, editUri, editPage) { editing = null; editUri = null }
                        } else if (scannerOpen) {
                            ScanScreen(session.scanner,
                                open = { scannerOpen = false; openRecord(it) },
                                organise = if (jobs != null && toolState.tool == null) ({ id ->
                                    scannerOpen = false
                                    startTool(Manipulation.ORGANISE, listOf(id))
                                }) else null,
                                compress = if (jobs != null && toolState.tool == null) ({ id ->
                                    scannerOpen = false
                                    startTool(Manipulation.COMPRESS, listOf(id))
                                }) else null,
                                convert = if (conversions != null && toolState.tool == null) ({ id ->
                                    startConversion(ConversionRoute.PDF_PNG, listOf(id))
                                }) else null,
                                recognize = if (BuildConfig.OCR_TOOLS) ({ startOcr(it) }) else null,
                                files = { scannerOpen = false; readerId = null; details = null; route = Destination.FILES.route })
                        } else if (currentDetails != null) {
                            key(currentDetails) { DetailsPage(currentDetails, session, openPdf, management,
                                organise = if (jobs != null) ({ startTool(Manipulation.ORGANISE, listOf(currentDetails)) }) else null,
                                compress = if (jobs != null) ({ startTool(Manipulation.COMPRESS, listOf(currentDetails)) }) else null,
                                convert = if (conversions != null && toolState.tool == null) ({ startConversion(ConversionRoute.PDF_PNG, listOf(currentDetails)) }) else null)
                            }
                        } else if (currentReader != null) {
                            key(currentReader) {
                                ReaderPage(readerState, session.reader,
                                    showBookmarks = bookmarkRequest == currentReader,
                                    consumeBookmarks = { bookmarkRequest = null },
                                    onClose = navigateBack,
                                    onDetails = { session.reader.hide(); details = currentReader },
                                    onShare = { management.share(currentReader) },
                                    onChoose = openPdf,
                                    onRotate = if (jobs != null) ({ startTool(Manipulation.ROTATE, listOf(currentReader)) }) else null,
                                    onOrganise = if (jobs != null) ({ startTool(Manipulation.ORGANISE, listOf(currentReader)) }) else null,
                                    onCompress = if (jobs != null) ({ startTool(Manipulation.COMPRESS, listOf(currentReader)) }) else null,
                                    onConvert = if (conversions != null && toolState.tool == null) ({ page -> startConversion(ConversionRoute.PDF_PNG, listOf(currentReader), page) }) else null,
                                    onEdit = if (jobs != null) ({ page -> startEditing(EditEntry.ANNOTATE, currentReader, page) }) else null,
                                    onOcr = if (BuildConfig.OCR_TOOLS) ({ page -> startOcr(currentReader, page) }) else null,
                                    onContent = if (jobs != null) ({ page -> startContent(currentReader, page) }) else null,
                                )
                            }
                        } else if (conversions != null && conversionState.route != null) {
                            ConversionScreen(conversions, conversionState, checkNotNull(conversionState.route), conversionPage,
                                openPdf = { if (conversions.close()) openRecord(it) },
                                organise = { startTool(Manipulation.ORGANISE, listOf(it)) },
                                compress = { startTool(Manipulation.COMPRESS, listOf(it)) })
                        } else if (jobs != null && toolState.tool != null) {
                            key(toolState.tool) {
                                if (toolState.tool == Manipulation.ORGANISE && toolState.result == null) {
                                    OrganiserScreen(jobs, toolState, repository, discard = { jobs.close(); restoreOrganiserEntry() })
                                } else if (toolState.tool == Manipulation.COMPRESS) {
                                    CompressionScreen(jobs, toolState, repository, openRecord, files = {
                                        jobs.close()
                                        route = Destination.FILES.route
                                    })
                                } else {
                                    ManipulationScreen(jobs, toolState, repository, openRecord,
                                        files = {
                                            jobs.close()
                                            organiserReader = null
                                            organiserRoute = null
                                            route = Destination.FILES.route
                                        }, back = navigateBack,
                                        organise = { startTool(Manipulation.ORGANISE, listOf(it)) },
                                        compress = { startTool(Manipulation.COMPRESS, listOf(it)) })
                                }
                            }
                        } else {
                            val key = navigation.route
                            holder.SaveableStateProvider(key) {
                                when (navigation.panel) {
                                    Panel.READER -> ReaderOptionsPage(session.reader)
                                    Panel.STORAGE -> StoragePage(management.clearHistory)
                                    Panel.PRIVACY -> PrivacyPage(appearance, onTool)
                                    Panel.ABOUT -> AboutPage(version) { route = Panel.LICENCES.route }
                                    Panel.LICENCES -> LicencePage(notice) { notice = it }
                                    Panel.APPEARANCE -> AppearancePage(appearance)
                                    Panel.CATALOGUE -> CataloguePage()
                                    Panel.SEARCH, null -> when (navigation.destination) {
                                        Destination.RECENT, Destination.SAVED, Destination.FILES -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) { FilesPage(
                                            search = navigation.panel == Panel.SEARCH, folderId = currentFolder, repository = repository,
                                            selectPdfs = selectPdfs, addFolder = addFolder, refresh = refresh,
                                            enterFolder = {
                                                if (it !in folders) folders = ArrayList(folders + it)
                                                if (navigation.panel == Panel.SEARCH) route = Destination.FILES.route
                                            },
                                            openRecord = openRecord,
                                            session = session,
                                            management = management,
                                            destination = navigation.destination,
                                            openBookmarks = { id -> readDocument(id); bookmarkRequest = id },
                                            selecting = selecting,
                                            create = if (conversions != null) ({ startConversion(ConversionRoute.IMAGES) }) else null,
                                            selectedIds = selection,
                                            selectIds = { selection = ArrayList(it); if (it.isNotEmpty()) selecting = false },
                                            closeSearch = { if (navigation.panel == Panel.SEARCH) route = Destination.FILES.route },
                                            manipulate = if (jobs != null) ({ ids ->
                                                startTool(if (ids.size > 1) Manipulation.MERGE else Manipulation.EXTRACT, ids)
                                            }) else null,
                                            organise = if (jobs != null) ({ id -> startTool(Manipulation.ORGANISE, listOf(id)) }) else null,
                                            compress = if (jobs != null) ({ ids -> startTool(Manipulation.COMPRESS, ids) }) else null,
                                            convert = if (conversions != null) ({ ids -> startConversion(ConversionRoute.PDF_PNG, ids) }) else null,
                                            scan = { scannerOpen = true },
                                        ) }
                                        Destination.TOOLS -> ToolsPage(openPdf, onTool)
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

/** Never retain the outgoing composition or delay focus, input or authentication. */
@Composable
private fun Modifier.panelArrival(panel: Panel?, reduced: Boolean): Modifier {
    if (panel == null || reduced || !ValueAnimator.areAnimatorsEnabled()) return this
    val progress = remember(panel) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, androidx.compose.animation.core.tween(155))
    }
    return graphicsLayer {
        alpha = .9f + .1f * progress.value
        translationY = 6f * density * (1f - progress.value)
    }
}
