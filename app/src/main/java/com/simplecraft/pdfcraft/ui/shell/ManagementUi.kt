package com.simplecraft.pdfcraft.ui.shell

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.MainActivity
import com.simplecraft.pdfcraft.documents.*
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing as Space
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class ManagementAction(val label: String) {
    SHARE("Share"), OPEN_WITH("Open with"), FAVOURITE("Add to favourites"), UNFAVOURITE("Remove favourite"),
    COLLECTION("Add to collection"), REMOVE_COLLECTION("Remove from collection"), TAG("Add tag"),
    DELETE("Delete files permanently"), TRASH("Move to Android trash"), HIDE("Remove from index"), RENAME("Rename"), COPY("Copy to folder"),
    MOVE("Move to folder"), EXPORT("Export copy"), REMOVE_RECENT("Remove from recents"),
}
private enum class Form { ACTIONS, RENAME, TRANSFER, DELETE, HIDE, COLLECTION, TAG, COLLECTION_NAME, COLLECTION_DELETE,
    FOLDER_ACTIONS, FOLDER_REVOKE, FOLDER_CREATE, HISTORY, DUPLICATES, REPORT }

internal class ManagementUi(
    val documents: (List<DocumentRecord>, Long?) -> Unit,
    val share: (String) -> Unit,
    val collection: (CollectionRecord?) -> Unit,
    val collectionDelete: (CollectionRecord) -> Unit,
    val folder: (FolderRecord) -> Unit,
    val clearHistory: () -> Unit,
    val duplicates: () -> Unit,
    val removeTag: (String, String) -> Unit,
    val removeCollection: (String, Long) -> Unit,
    val operationStatus: (() -> Unit)?,
)

@Composable
internal fun rememberManagementUi(
    session: DocumentSession,
    notify: (String?) -> Unit,
    authoriseEdits: (String?) -> Unit,
    openRecord: (String) -> Unit,
): ManagementUi {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val manager = session.management
    val collections by collectResult(manager.collections)
    val report by manager.operationReport.collectAsState()
    val duplicates by manager.duplicates.collectAsState()
    var form by remember { mutableStateOf<Form?>(null) }
    var selected by remember { mutableStateOf(emptyList<DocumentRecord>()) }
    var fromCollection by remember { mutableStateOf<Long?>(null) }
    var editingCollection by remember { mutableStateOf<CollectionRecord?>(null) }
    var selectedFolder by remember { mutableStateOf<FolderRecord?>(null) }
    var transfer by remember { mutableStateOf(FileOperation.COPY) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingTrash by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val ids = selected.map { it.id }

    fun feedback(result: Result<String>) { notify(result.getOrElse { it.message ?: "Could not finish." }) }
    fun close() { form = null }
    val createPdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PDF_MIME)) { uri ->
        val id = exportId
        exportId = null
        val valid = uri?.let(::validatedUri)
        if (id != null && valid != null) session.mutate { feedback(export(id, valid)) }
    }
    val trash = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val trashed = pendingTrash.toList()
        pendingTrash = arrayListOf()
        if (result.resultCode == Activity.RESULT_OK && trashed.isNotEmpty()) {
            scope.launch {
                val saved = manager.hide(trashed)
                notify(if (saved.isSuccess) "Moved to Android trash." else "Android completed the trash request. Refresh the index.")
            }
        }
    }

    fun systemTrash(records: List<DocumentRecord>) {
        if (Build.VERSION.SDK_INT < 30 || records.isEmpty()) return
        val uris = records.mapNotNull(::trashUri)
        if (uris.size != records.size) return
        scope.launch {
            try {
                val sender = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    MediaStore.createTrashRequest(context.contentResolver, uris, true).intentSender
                }
                pendingTrash = ArrayList(records.map { it.id })
                trash.launch(IntentSenderRequest.Builder(sender).build())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pendingTrash = arrayListOf()
                notify("Android trash is unavailable for these PDFs.")
            }
        }
    }

    fun send(asView: Boolean, requestedIds: List<String> = ids) {
        scope.launch {
            try {
                val (uris, missing) = manager.sharingUris(requestedIds)
                if (uris.isEmpty()) {
                    notify("None of the selected PDFs is currently accessible.")
                    return@launch
                }
                if (missing > 0) notify("$missing unavailable PDF(s) were omitted.")
                val first = uris.first()
                val request = Intent(when {
                    asView -> Intent.ACTION_VIEW
                    uris.size == 1 -> Intent.ACTION_SEND
                    else -> Intent.ACTION_SEND_MULTIPLE
                }).apply {
                    if (asView) setDataAndType(first, PDF_MIME) else {
                        type = PDF_MIME
                        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, first)
                        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                    }
                    clipData = ClipData("PDF documents", arrayOf(PDF_MIME), ClipData.Item(first)).also { clip ->
                        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                    }
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(request, if (asView) "Open PDF with" else "Share PDFs").apply {
                    putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
                }
                context.startActivity(chooser)
            } catch (e: CancellationException) {
                throw e
            } catch (_: ActivityNotFoundException) {
                notify("No compatible app is installed.")
            } catch (_: Exception) {
                notify("Android could not share these documents.")
            }
        }
    }

    fun act(action: ManagementAction) {
        when (action) {
            ManagementAction.SHARE, ManagementAction.OPEN_WITH -> { close(); send(action == ManagementAction.OPEN_WITH) }
            ManagementAction.FAVOURITE -> { close(); scope.launch { feedback(manager.favourite(ids, true)) } }
            ManagementAction.UNFAVOURITE -> { close(); scope.launch { feedback(manager.favourite(ids, false)) } }
            ManagementAction.COLLECTION -> form = Form.COLLECTION
            ManagementAction.REMOVE_COLLECTION -> {
                close()
                fromCollection?.let { group -> scope.launch { feedback(manager.assignCollection(group, ids, false)) } }
            }
            ManagementAction.TAG -> form = Form.TAG
            ManagementAction.DELETE -> form = Form.DELETE
            ManagementAction.TRASH -> { close(); systemTrash(selected) }
            ManagementAction.HIDE -> form = Form.HIDE
            ManagementAction.RENAME -> form = Form.RENAME
            ManagementAction.COPY, ManagementAction.MOVE -> {
                transfer = if (action == ManagementAction.COPY) FileOperation.COPY else FileOperation.MOVE
                form = Form.TRANSFER
            }
            ManagementAction.EXPORT -> {
                close()
                selected.singleOrNull()?.let { record ->
                    exportId = record.id
                    val suggested = record.metadata.name.takeIf(::validPdfName) ?: "Document.pdf"
                    try { createPdf.launch(suggested) }
                    catch (_: ActivityNotFoundException) { exportId = null; notify("The Android save picker is unavailable.") }
                }
            }
            ManagementAction.REMOVE_RECENT -> { close(); ids.singleOrNull()?.let { scope.launch { feedback(manager.history(it)) } } }
        }
    }

    when (form) {
        null -> Unit
        Form.ACTIONS -> ActionSheet("Manage ${ids.size} PDF(s)", ::close) {
            val single = selected.singleOrNull()
            val available = selected.any { it.location.availability == Availability.AVAILABLE }
            val actions = buildList {
                if (available) {
                    add(ManagementAction.SHARE)
                    if (single != null) add(ManagementAction.OPEN_WITH)
                    add(ManagementAction.COPY)
                    if (single != null) add(ManagementAction.EXPORT)
                    add(ManagementAction.MOVE)
                    add(ManagementAction.RENAME)
                }
                if (selected.any { !it.favourite }) add(ManagementAction.FAVOURITE)
                if (selected.any { it.favourite }) add(ManagementAction.UNFAVOURITE)
                add(ManagementAction.COLLECTION)
                if (fromCollection != null) add(ManagementAction.REMOVE_COLLECTION)
                add(ManagementAction.TAG)
                if (single?.lastOpened != null) add(ManagementAction.REMOVE_RECENT)
                add(ManagementAction.HIDE)
                if (Build.VERSION.SDK_INT >= 30 && selected.isNotEmpty() && selected.all { trashUri(it) != null }) add(ManagementAction.TRASH)
                if (available) add(ManagementAction.DELETE)
            }
            items(actions) { action -> ActionRow(action.label) { act(action) } }
        }
        Form.RENAME -> RenameDialog(selected, onDismiss = ::close) { names, keepBoth ->
            close()
            session.mutate { runBatch(ids, FileOperation.RENAME, names = names, keepBoth = keepBoth) }
        }
        Form.TRANSFER -> TransferDialog(session.repository, transfer, ::close) { target, keepBoth ->
            close()
            session.mutate { runBatch(ids, transfer, destination = target, keepBoth = keepBoth) }
        }
        Form.DELETE -> Confirm(
            "Permanently delete ${ids.size} PDF(s)?",
            "Supported providers will delete the actual files. PDFcraft cannot undo this.",
            "Delete files", ::close,
        ) {
            close()
            session.mutate { runBatch(ids, FileOperation.DELETE) }
        }
        Form.HIDE -> Confirm(
            "Remove ${ids.size} PDF(s) from the index?", "The original files will stay where they are.",
            "Remove from index", ::close,
        ) { close(); scope.launch { feedback(manager.hide(ids)) } }
        Form.COLLECTION -> ActionSheet("Add to collection", ::close) {
            val groups = collections?.getOrNull().orEmpty()
            if (groups.isEmpty()) item { Text("Create a collection from the Collections view first.") }
            items(groups, key = { it.id }) { group ->
                ActionRow(group.name) { close(); scope.launch { feedback(manager.assignCollection(group.id, ids, true)) } }
            }
        }
        Form.TAG -> SingleInput("Add tag", "Tag", "", "Add", ::close) { label ->
            close()
            scope.launch { feedback(manager.tag(label, ids, true)) }
        }
        Form.COLLECTION_NAME -> {
            val editing = editingCollection
            SingleInput(if (editing == null) "Create collection" else "Rename collection",
                "Collection name", editing?.name.orEmpty(), "Save", ::close) { label ->
                close()
                scope.launch { feedback(manager.saveCollection(editing?.id, label)) }
            }
        }
        Form.COLLECTION_DELETE -> editingCollection?.let { group ->
            Confirm("Delete ${group.name}?", "Only the collection is removed. Its documents and tags will stay.",
                "Delete collection", ::close) {
                close()
                scope.launch { feedback(manager.deleteCollection(group.id)) }
            }
        }
        Form.FOLDER_ACTIONS -> selectedFolder?.let { folder ->
            ActionSheet(folder.name, ::close) {
                item { ActionRow("Refresh folder") { close(); scope.launch { session.repository.refresh(setOf(folder.source)) } } }
                item { ActionRow("Choose folder for edit access") { close(); authoriseEdits(folder.uri) } }
                if (folder.availability == Availability.AVAILABLE) item {
                    ActionRow("Create subfolder") { form = Form.FOLDER_CREATE }
                }
                if (folder.parent.isBlank()) item { ActionRow("Remove folder access") { form = Form.FOLDER_REVOKE } }
            }
        }
        Form.FOLDER_REVOKE -> selectedFolder?.let { folder ->
            Confirm("Remove access to ${folder.name}?", "PDFcraft will release its folder grant. Files on the provider are kept.",
                "Remove access", ::close) { close(); session.mutate { feedback(removeFolder(folder.id)) } }
        }
        Form.FOLDER_CREATE -> selectedFolder?.let { folder ->
            SingleInput("Create subfolder", "Folder name", "", "Create", ::close) { name ->
                close(); session.mutate { feedback(createFolder(folder.id, name)) }
            }
        }
        Form.HISTORY -> Confirm("Clear recent history?", "This clears last-opened dates. Your files and favourites are kept.",
            "Clear history", ::close) { close(); scope.launch { feedback(manager.history(null)) } }
        Form.DUPLICATES -> ActionSheet("Duplicate PDFs", ::close) {
            item {
                Text("Checks same-size candidates, then compares their bytes. Originals are kept.")
                if (duplicates.running) {
                    Text("Checked ${duplicates.examined} PDF(s)")
                    TextButton(onClick = session::cancelDuplicates) { Text("Cancel check") }
                } else TextButton(onClick = session::findDuplicates) { Text("Check for duplicates") }
                if (!duplicates.running && duplicates.examined > 0 && duplicates.groups.isEmpty()) Text("No identical files found in the checked candidates.")
                if (duplicates.skipped > 0) Text("${duplicates.skipped} PDF(s) could not be compared.")
                if (duplicates.limited) Text("Results reached the search or display limit.")
                if (duplicates.cancelled) Text("Check cancelled. Completed groups are shown.")
            }
            duplicates.groups.forEachIndexed { index, group ->
                item { HorizontalDivider(); Text("Identical group ${index + 1} · ${group.size} PDFs") }
                items(group, key = { it.id }) { document ->
                    DocumentRow(document, Modifier.fillMaxWidth()) { close(); openRecord(document.id) }
                }
            }
        }
        Form.REPORT -> report?.let { result ->
            ActionSheet("File operation", ::close) {
                item {
                    Text("${result.completed} succeeded · ${result.processed} of ${result.requested} processed")
                    if (result.cancelled) Text("Cancelled. Completed operations were kept.")
                    if (result.running) {
                        LinearProgressIndicator(progress = { result.processed.toFloat() / result.requested.coerceAtLeast(1) })
                        TextButton(onClick = session::cancelMutation) { Text("Cancel remaining") }
                    }
                }
                items(result.issues) { issue ->
                    Text(issue.name, style = MaterialTheme.typography.titleSmall)
                    Text(issue.message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    LaunchedEffect(report?.running) {
        if (report?.running == true) form = Form.REPORT
    }
    return ManagementUi(
        share = { send(false, listOf(it)) },
        documents = { records, collectionId ->
            if (records.isNotEmpty()) { selected = records.take(MAX_BATCH); fromCollection = collectionId; form = Form.ACTIONS }
        },
        collection = { editingCollection = it; form = Form.COLLECTION_NAME },
        collectionDelete = { editingCollection = it; form = Form.COLLECTION_DELETE },
        folder = { selectedFolder = it; form = Form.FOLDER_ACTIONS },
        clearHistory = { form = Form.HISTORY },
        duplicates = { form = Form.DUPLICATES },
        removeTag = { id, tag -> scope.launch { feedback(manager.tag(tag, listOf(id), false)) } },
        removeCollection = { id, collectionId -> scope.launch { feedback(manager.assignCollection(collectionId, listOf(id), false)) } },
        operationStatus = if (report != null) ({ form = Form.REPORT }) else null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionSheet(title: String, dismiss: () -> Unit, items: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surface,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp)) {
            com.simplecraft.pdfcraft.ui.components.SectionHeading(title)
            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), content = items)
            TextButton(onClick = dismiss) { Text("Close") }
        }
    }
}

@Composable
private fun ActionRow(label: String, click: () -> Unit) {
    TextButton(onClick = click, modifier = Modifier.fillMaxWidth()) { Text(label, Modifier.weight(1f)) }
}

private fun trashUri(record: DocumentRecord): Uri? {
    val uri = record.location.uri.toUri()
    return uri.takeIf {
        record.location.availability == Availability.AVAILABLE && validatedUri(it) != null &&
            it.authority == MediaStore.AUTHORITY && it.pathSegments.size == 3 &&
            it.pathSegments[1] in setOf("file", "downloads") &&
            (it.lastPathSegment?.toLongOrNull() ?: 0) > 0
    }
}

@Composable
private fun Confirm(title: String, message: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    HerbDialog(onDismissRequest = dismiss, title = { Text(title, style = com.simplecraft.pdfcraft.ui.theme.DocumentTypography.screenTitle) }, text = { Text(message) },
        confirmButton = { Button(onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun SingleInput(title: String, label: String, initial: String, action: String, dismiss: () -> Unit, confirm: (String) -> Unit) {
    var text by rememberSaveable(initial) { mutableStateOf(initial) }
    HerbDialog(onDismissRequest = dismiss, title = { Text(title, style = com.simplecraft.pdfcraft.ui.theme.DocumentTypography.screenTitle) }, text = {
        OutlinedTextField(text, { text = it.take(256) }, label = { Text(label) }, singleLine = true)
    }, confirmButton = { TextButton(onClick = { confirm(text.trim()) }, enabled = text.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun RenameDialog(records: List<DocumentRecord>, onDismiss: () -> Unit, save: (Map<String, String>, Boolean) -> Unit) {
    var prefix by rememberSaveable { mutableStateOf("") }
    var suffix by rememberSaveable { mutableStateOf("") }
    var find by rememberSaveable { mutableStateOf("") }
    var replace by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf(false) }
    var keep by rememberSaveable { mutableStateOf(false) }
    var single by rememberSaveable { mutableStateOf(records.singleOrNull()?.metadata?.name.orEmpty()) }
    val preview = if (records.size == 1) listOf(single) else RenamePlan(prefix, suffix, find, replace, number).preview(records.map { it.metadata.name })
    val duplicates = records.zip(preview).map { (document, name) ->
        document.location.parent to indexText(name)
    }.toSet().size != preview.size
    val valid = preview.all(::validPdfName) && (!duplicates || keep)
    HerbDialog(onDismissRequest = onDismiss, title = { Text("Rename ${records.size} PDF(s)") }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.compact)) {
            if (records.size == 1) OutlinedTextField(single, { single = it.take(256) }, label = { Text("Filename") }, singleLine = true)
            else {
                OutlinedTextField(prefix, { prefix = it.take(80) }, label = { Text("Prefix") }, singleLine = true)
                OutlinedTextField(suffix, { suffix = it.take(80) }, label = { Text("Suffix") }, singleLine = true)
                OutlinedTextField(find, { find = it.take(80) }, label = { Text("Find") }, singleLine = true)
                OutlinedTextField(replace, { replace = it.take(80) }, label = { Text("Replace with") }, singleLine = true)
                ManagementCheck("Add sequential numbers", number) { number = it }
                Text("Filename preview")
                preview.take(8).forEach { Text(it) }
                if (preview.size > 8) Text("And ${preview.size - 8} more")
            }
            ManagementCheck("Keep both by adding a number to conflicting names", keep) { keep = it }
            if (!valid) Text(if (duplicates) "The preview contains duplicate names." else "Enter valid filenames ending in .pdf.")
            else if (!keep) Text("Existing names are skipped. No file is overwritten.")
        }
    }, confirmButton = {
        TextButton(enabled = valid, onClick = { save(records.map { it.id }.zip(preview).toMap(), keep) }) { Text("Rename") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun TransferDialog(repository: DocumentRepository, type: FileOperation, dismiss: () -> Unit, apply: (String, Boolean) -> Unit) {
    var parent by remember { mutableStateOf<FolderRecord?>(null) }
    var keep by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    val root = parent?.id.orEmpty()
    val results by collectResult(remember(root, page) { repository.folders(root, page * PAGE_SIZE) })
    val folders = results?.getOrNull()
    HerbDialog(onDismissRequest = dismiss, title = { Text("${type.label} to folder") }, text = {
        LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(Space.compact)) {
            item {
                Text(parent?.name ?: "Authorised locations")
                Text("Choose an editable folder. Existing files are kept.")
                if (type == FileOperation.COPY) ManagementCheck("Keep both on name conflicts", keep) { keep = it }
                if (parent != null) TextButton(onClick = { parent = null; page = 0 }) { Text("Authorised locations") }
            }
            if (folders == null) item { Text(if (results?.isFailure == true) "Folders unavailable." else "Loading folders…") }
            else items(folders.folders, key = { it.id }) { folder ->
                TextButton(onClick = { parent = folder; page = 0 }, enabled = folder.availability == Availability.AVAILABLE) {
                    Text(folder.name)
                }
            }
            if (folders != null && folders.total > PAGE_SIZE) item {
                Row {
                    TextButton(onClick = { page-- }, enabled = page > 0) { Text("Previous") }
                    TextButton(onClick = { page++ }, enabled = (page + 1) * PAGE_SIZE < folders.total) { Text("Next") }
                }
            }
        }
    }, confirmButton = {
        TextButton(onClick = { parent?.let { apply(it.id, keep) } }, enabled = parent != null) { Text(type.label) }
    }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
internal fun ManagementCheck(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, change)
        Text(label)
    }
}
