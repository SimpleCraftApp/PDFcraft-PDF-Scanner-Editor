package com.simplecraft.pdfcraft.structural

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import com.simplecraft.pdfcraft.ui.theme.*
import com.simplecraft.pdfcraft.ui.components.*
import com.simplecraft.pdfcraft.ui.shell.ShellIcon
import com.simplecraft.pdfcraft.R
import androidx.compose.ui.Alignment
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.*
import java.io.File

@Suppress("DEPRECATION")
@Composable
internal fun DeviceGate(label: String, success: () -> Unit) {
    com.simplecraft.pdfcraft.ProtectScreen()
    val manager = LocalContext.current.getSystemService(KeyguardManager::class.java)
    var waiting by remember { mutableStateOf(false) }
    var cancelled by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    val prompt = rememberLauncherForActivityResult(StartActivityForResult()) {
        waiting = false
        cancelled = it.resultCode != Activity.RESULT_OK
        if (!cancelled) success()
    }
    val appGate = label == "Unlock PDFcraft"
    val colors = MaterialTheme.colorScheme
    Surface(if (appGate) Modifier.fillMaxSize() else Modifier.fillMaxWidth(), color = colors.background) {
        Box(if (appGate) Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()) else Modifier,
            contentAlignment = Alignment.Center) {
            Surface(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(if (appGate) 20.dp else 0.dp),
                shape = MaterialTheme.shapes.large, color = colors.surfaceVariant) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    ShellIcon(if (label.contains("vault")) R.drawable.ic_herb_vault else R.drawable.ic_shell_lock,
                        tint = colors.primary)
                    Text(if (appGate) "PDFcraft" else "Device verification", style = DocumentTypography.screenTitle)
                    Text(when {
                        !manager.isDeviceSecure -> "Set a screen lock in Android settings to continue."
                        cancelled -> "Verification cancelled. Your access has not changed."
                        appGate -> "Verify your identity to return to your documents."
                        else -> "Use your Android screen lock to continue."
                    }, style = DocumentTypography.body, color = colors.onSurfaceVariant)
                    if (manager.isDeviceSecure) Button(enabled = !waiting, interactionSource = source,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                            val intent = manager.createConfirmDeviceCredentialIntent(label, "Verify your screen lock")
                            if (intent == null) cancelled = true else {
                                waiting = true
                                prompt.launch(intent)
                            }
                        }) { Text(label, Modifier.press(source)) }
                }
            }
        }
    }
}

@Composable
internal fun SecurityScreen(tool: String, close: () -> Unit) {
    com.simplecraft.pdfcraft.ProtectScreen()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    fun runTask(task: suspend () -> String) {
        if (job != null) return
        message = ""
        job = scope.launch {
            try { message = task() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: StructuralException) { message = problem(failure.error) }
            catch (_: Exception) { message = "Operation failed. Check access, authentication and file integrity." }
            finally { job = null }
        }
    }
    BackHandler { job?.cancel(); close() }
    Column(Modifier.widthIn(max = 640.dp).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = { job?.cancel(); close() }) { Text("Back") }
        if (job != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton(onClick = { job?.cancel() }) { Text("Cancel") }
        }
        if (message.isNotBlank()) WorkflowNote(message)
        when (tool) {
            "lock" -> {
                val prefs = context.getSharedPreferences("security", Context.MODE_PRIVATE)
                val enabled = prefs.getBoolean("locked", false)
                DeviceGate(if (enabled) "Disable app lock" else "Require device unlock after leaving PDFcraft") {
                    if (prefs.edit().putBoolean("locked", !enabled).commit()) close()
                }
            }
            "vault" -> VaultScreen(job == null, ::runTask, { job?.cancel(); message = "" })
            else -> PdfSecurityPanel(tool, job == null, ::runTask)
        }
    }
}

@Composable
private fun VaultScreen(ready: Boolean, runTask: (suspend () -> String) -> Unit, stop: () -> Unit) {
    val context = LocalContext.current
    val store = remember { PrivateStore(context.applicationContext) }
    val lifecycle = (context as androidx.activity.ComponentActivity).lifecycle
    var unlocked by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(emptyList<File>()) }
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var page by remember { mutableIntStateOf(0) }
    var pages by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<File?>(null) }
    var pending by remember { mutableStateOf<Uri?>(null) }
    var folder by remember { mutableStateOf<Uri?>(null) }
    var exporting by remember { mutableStateOf<File?>(null) }
    var deleting by remember { mutableStateOf<File?>(null) }
    fun lock() {
        stop()
        image = null
        selected = null
        deleting = null
        files = emptyList()
        unlocked = false
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) lock() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(unlocked) { if (unlocked) { delay(25000); lock() } }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { pending = it; lock() }
    val directory = rememberLauncherForActivityResult(OpenDocumentTree()) { folder = it; lock() }
    WorkflowNote("Vault copies use this device’s lock and Keystore. Losing the key, clearing app data or uninstalling can make them unrecoverable. Keep your originals.")
    if (!unlocked) {
        DeviceGate("Unlock private vault") {
            unlocked = true
            files = store.entries()
        }
        return
    }
    TextButton(onClick = { lock() }) { Text("Lock now") }
    val incoming = pending
    val target = folder
    val outgoing = exporting
    if (incoming != null) {
        Button(enabled = ready, onClick = {
            runTask {
                store.importPdf(incoming)
                pending = null
                files = store.entries()
                "Encrypted copy verified."
            }
        }) { Text("Confirm import") }
        TextButton(onClick = { pending = null }) { Text("Discard selection") }
        return
    }
    if (target != null && outgoing != null) {
        Button(enabled = ready, onClick = {
            runTask {
                store.export(outgoing, TreeDestination(context, target))
                folder = null
                exporting = null
                "Unencrypted copy exported."
            }
        }) { Text("Export unencrypted PDF outside vault") }
        TextButton(onClick = { folder = null; exporting = null }) { Text("Cancel export") }
        return
    }
    Button(enabled = ready, onClick = { picker.launch(arrayOf("application/pdf")) }) { Text("Import PDF") }
    fun view(file: File, index: Int) = runTask {
        val result = store.view(file, index)
        selected = file
        image = result.first
        page = index
        pages = result.second
        "Page " + (index + 1) + " of " + pages
    }
    image?.let {
        Image(it.asImageBitmap(), "Private page", Modifier.fillMaxWidth())
        Row {
            TextButton(enabled = ready && page > 0, onClick = { view(checkNotNull(selected), page - 1) }) { Text("Previous") }
            TextButton(enabled = ready && page + 1 < pages, onClick = { view(checkNotNull(selected), page + 1) }) { Text("Next") }
        }
    }
    files.forEach { file ->
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text("Document " + file.name.take(8), style = DocumentTypography.section)
        Row {
            TextButton(enabled = ready, onClick = { view(file, 0) }) { Text("View") }
            TextButton(enabled = ready, onClick = { exporting = file; directory.launch(null) }) { Text("Export") }
            TextButton(enabled = ready, onClick = { deleting = file }) { Text("Delete") }
        }
    }
    deleting?.let { file ->
        HerbDialog(properties = androidx.compose.ui.window.DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn), onDismissRequest = { deleting = null }, title = { Text("Delete this vault copy permanently?") },
            confirmButton = { TextButton(onClick = {
                deleting = null
                runTask {
                    check(file.delete())
                    image = null
                    files = store.entries()
                    "Vault copy deleted."
                }
            }) { Text("Delete") } })
    }
}

@Composable
private fun PdfSecurityPanel(tool: String, ready: Boolean, runTask: (suspend () -> String) -> Unit) {
    val tick = feedback()
    val context = LocalContext.current
    val transaction = remember { StructuralTransaction(context) }
    val content = remember { ContentJobs(context) }
    val raster = tool == "redact" || tool == "sanitise"
    val action = when (tool) { "protect" -> 0; "change" -> 1; else -> 2 }
    var sources by remember { mutableStateOf(emptyList<Uri>()) }
    var old by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var print by remember { mutableStateOf(false) }
    var copy by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<Fingerprint?>(null) }
    var pages by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var image by remember { mutableStateOf<Bitmap?>(null) }
    var marks by remember { mutableStateOf(emptyList<Removal>()) }
    var query by remember { mutableStateOf("") }
    var objects by remember { mutableStateOf(emptyList<ContentObject>()) }
    val picker = rememberLauncherForActivityResult(OpenMultipleDocuments()) { list ->
        sources = list.distinct().takeIf { it.size <= if (tool == "protect") 16 else 1 }.orEmpty()
        confirmed = false
        image = null
        snapshot = null
        objects = emptyList()
        marks = emptyList()
        page = 0
        pages = 0
    }
    val save = rememberLauncherForActivityResult(OpenDocumentTree()) { tree ->
        if (tree != null && confirmed && ready) runTask {
            val destination = TreeDestination(context, tree)
            var completed = 0
            try {
                for (uri in sources) {
                    if (raster) rasterCopy(context, uri, checkNotNull(snapshot), marks, destination)
                    else {
                        val credentials = listOf(old, user, owner).joinToString(31.toChar().toString()).toByteArray()
                        val policy = (if (print) 1 else 0) + (if (copy) 2 else 0)
                        transaction.execute(listOf(securityInput(context, uri)), Operation.Security(action, policy),
                            listOf("Security copy " + (completed + 1) + ".pdf"), credentials, destination)
                    }
                    completed++
                }
                "Verified copies saved: " + completed
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: StructuralException) { "Saved " + completed + ". " + problem(failure.error) }
            finally { old = ""; user = ""; owner = ""; confirmed = false }
        }
    }
    Button(enabled = ready, onClick = { picker.launch(arrayOf("application/pdf")) }) {
        Text(if (tool == "protect") "Choose up to 16 PDFs" else "Choose one PDF")
    }
    if (sources.isEmpty()) return
    Text("Selected PDFs: " + sources.size)
    if (!raster) {
        val transform = if (visible) VisualTransformation.None else PasswordVisualTransformation()
        if (action != 0) OutlinedTextField(old, { if (it.length <= 80 && it.all { c -> c in ' '..'~' }) { old = it; confirmed = false } },
            label = { Text(if (tool == "inspect") "Password if required" else "Current owner password") },
            visualTransformation = transform, singleLine = true, enabled = ready)
        if (tool == "inspect") {
            Button(enabled = ready, onClick = {
                runTask {
                    val report = transaction.inspect(securityInput(context, sources.single()), old.toByteArray()).requireSuccess()
                    old = ""
                    val flags = mapOf(ENCRYPTED to "encrypted", SIGNATURE to "signature", FORMS to "forms",
                        METADATA_OMITTED to "document info", PAGE_ANNOTATIONS to "annotations", ATTACHMENTS to "attachments",
                        COMPLEX_CATALOG to "complex catalog")
                    "Pages: " + report.pages + ". Detected: " +
                        flags.filterKeys { report.features and it != 0 }.values.joinToString().ifEmpty { "no listed flags" }
                }
            }) { Text("Inspect security flags") }
            return
        }
        if (action != 2) {
            WorkflowNote("AES-256. Use two different passwords, each 12–80 printable ASCII characters without spaces. Keep the owner password for future changes.")
            OutlinedTextField(user, { user = it; confirmed = false }, label = { Text("Opening password") },
                visualTransformation = transform, singleLine = true, enabled = ready)
            OutlinedTextField(owner, { owner = it; confirmed = false }, label = { Text("Owner password") },
                visualTransformation = transform, singleLine = true, enabled = ready)
            TextButton(enabled = ready, onClick = { user = generatedPassword(); owner = generatedPassword(); visible = true; confirmed = false }) {
                Text("Generate both passwords")
            }
            TextButton(onClick = { visible = !visible }) { Text(if (visible) "Hide passwords" else "Show passwords") }
            Text("Reader-enforced permissions can be ignored by other software. Editing is restricted.")
            if (ready) SettingRow("Allow printing", "Full print resolution", print) { print = it; confirmed = false }
            if (ready) SettingRow("Allow copying", "Text and image extraction", copy) { copy = it; confirmed = false }
        }
    } else {
        WorkflowNote("Image-only rebuild of every page. Removes searchable text, interactive forms, links, attachments, scripts, metadata and revision history. Visible marks can remain. Resolution is limited to 1800 pixels per page.")
        fun load(index: Int) = runTask {
            val uri = sources.single()
            val (hash, report) = content.inspect(uri)
            if (snapshot != null && hash != snapshot) fail(StructuralError.SOURCE_CHANGED)
            if (report.features and SIGNATURE != 0) fail(StructuralError.SIGNED_DOCUMENT)
            val next = content.previewSource(uri, index, hash)
            objects = try { content.inspectPage(uri, index, hash).objects }
                catch (_: StructuralException) { emptyList() }
            image = next
            snapshot = hash
            page = index
            pages = report.pages
            confirmed = false
            "Page " + (index + 1) + " of " + pages
        }
        if (image == null) Button(enabled = ready, onClick = { load(0) }) { Text("Review pages") }
        image?.let { bitmap ->
            Row {
                TextButton(enabled = ready && page > 0, onClick = { load(page - 1) }) { Text("Previous") }
                TextButton(enabled = ready && page + 1 < pages, onClick = { load(page + 1) }) { Text("Next") }
            }
            val proof = remember(bitmap, marks) {
                checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, true)).also { preview ->
                    marks.filter { it.page == page }.forEach { it.burn(preview) }
                }
            }
            Image(proof.asImageBitmap(), "Page preview", Modifier.fillMaxWidth()
                .aspectRatio(bitmap.width.toFloat() / bitmap.height).pointerInput(bitmap, ready) {
                    if (tool != "redact" || !ready) return@pointerInput
                    var start = Offset.Zero
                    var end = Offset.Zero
                    detectDragGestures(onDragStart = { start = it; end = it }, onDragEnd = {
                        fun x(value: Float) = (value * 10000 / size.width).toInt().coerceIn(0, 10000)
                        fun y(value: Float) = (value * 10000 / size.height).toInt().coerceIn(0, 10000)
                        val left = x(minOf(start.x, end.x))
                        val right = x(maxOf(start.x, end.x))
                        val top = y(minOf(start.y, end.y))
                        val bottom = y(maxOf(start.y, end.y))
                        if (left < right && top < bottom && marks.size < 256) {
                            marks = marks + Removal(page, left, top, right, bottom)
                            tick(android.view.HapticFeedbackConstants.CLOCK_TICK)
                            confirmed = false
                        }
                    }) { change, _ -> end = change.position; change.consume() }
                })
            if (tool == "redact") {
                Text("Drag over sensitive areas. Review every page for repeated content. Only covered pixels are removed.")
                OutlinedTextField(query, { query = it.take(120) }, label = { Text("Find supported text or OCR words on this page") })
                var digits by remember { mutableStateOf(false) }
                Row {
                    Checkbox(digits, { digits = it })
                    Text("Find runs with four or more consecutive digits")
                }
                val number = remember { Regex("[0-9]{4,}") }
                val hits = objects.filter {
                    if (digits) number.containsMatchIn(it.text) else query.isNotBlank() && it.text.contains(query, true)
                }
                TextButton(enabled = ready && hits.isNotEmpty() && marks.size + hits.size <= 256, onClick = {
                    marks = marks + hits.map { item ->
                        Removal(page, (item.x - 40).coerceIn(0, 9999), (item.top - 40).coerceIn(0, 9999),
                            (item.x + item.width + 40).coerceAtMost(10000),
                            (item.top + item.height + item.height / 3 + 40).coerceAtMost(10000))
                    }
                    confirmed = false
                }) { Text("Mark matching runs (" + hits.size + ")") }
                TextButton(enabled = ready && marks.isNotEmpty(), onClick = { marks = marks.dropLast(1); confirmed = false }) {
                    Text("Undo last mark (" + marks.size + ")")
                }
            }
        }
    }
    val valid = when {
        raster -> snapshot != null && (tool != "redact" || marks.isNotEmpty())
        action == 2 -> old.isNotBlank()
        else -> (action == 0 || old.isNotBlank()) && user != owner &&
            listOf(user, owner).all { it.length in 12..80 && it.all { c -> c in '!'..'~' } }
    }
    Row {
        Checkbox(confirmed, { confirmed = it }, enabled = ready && valid)
        Text(when {
            raster -> "I reviewed the selection and accept permanent removal and image-only output."
            action == 2 -> "I authorise creating an unencrypted copy."
            else -> "I have saved both passwords and approve these settings."
        })
    }
    Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = ready && confirmed && valid, onClick = { save.launch(null) }) { Text("Save new copy") }
}
