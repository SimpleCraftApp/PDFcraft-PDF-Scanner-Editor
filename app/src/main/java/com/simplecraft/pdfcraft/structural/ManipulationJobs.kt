package com.simplecraft.pdfcraft.structural

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import com.simplecraft.pdfcraft.documents.DocumentRecord
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.Origin
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfDocument
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.RenderRegion
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class ToolSource(val uri: Uri, val name: String, val bytes: Long?, val report: StructuralReport? = null,
    val error: StructuralError? = null) {
    val pages get() = report?.pages ?: 0
}
internal data class ToolOutput(val name: String, val bytes: Long, val uri: Uri, val indexId: String?, val file: File)
internal data class ToolResult(val id: UUID, val tool: Manipulation, val outputs: List<ToolOutput>, val notes: List<String>)
internal data class CompressionRow(val input: ToolSource, val preset: CompressionPreset,
    val output: ToolOutput? = null, val outcome: CompressionOutcome? = null,
    val inventory: ImageInventory? = null, val message: String? = null)
internal data class ToolState(val tool: Manipulation? = null, val sources: List<ToolSource> = emptyList(),
    val phase: Phase? = null, val checking: Boolean = false, val message: String? = null, val result: ToolResult? = null,
    val compressionRows: List<CompressionRow> = emptyList(), val currentDocument: Int = 0)

internal class ManipulationJobs(private val context: Context, private val repository: DocumentRepository,
    private val scope: CoroutineScope) {
    private val transaction = StructuralTransaction(context)
    private val root = File(context.filesDir, "documents/Generated")
    private val marker = AtomicFile(File(context.filesDir, "structural-export.json"))
    private val _state = MutableStateFlow(ToolState())
    val state = _state.asStateFlow()
    private val _organiser = MutableStateFlow(OrganiserView())
    val organiser = _organiser.asStateFlow()
    private var assembly: PageAssembly? = null
    private var active: Job? = null
    private val preferences = context.getSharedPreferences("structural-results", Context.MODE_PRIVATE)

    fun open(tool: Manipulation, indexed: List<String> = emptyList()) {
        if (active?.isActive == true) return
        assembly = null
        _organiser.value = OrganiserView()
        _state.value = ToolState(tool)
        if (indexed.isNotEmpty()) {
            if (tool == Manipulation.ORGANISE) organiserIndexed(indexed.first()) else addIndexed(indexed)
        }
    }

    fun close() {
        if (active?.isActive == true) return
        _state.value.result?.let { result -> preferences.edit { putString("acknowledged", result.id.toString()) } }
        _state.value = ToolState()
        assembly = null
        _organiser.value = OrganiserView()
    }

    fun organiserBack(): Boolean {
        if (active?.isActive == true) return false
        if (_state.value.result != null && assembly != null) {
            returnToAssembly()
            return false
        }
        if (assembly?.dirty == true) {
            _organiser.update { it.copy(confirmExit = true) }
            return false
        }
        close()
        return true
    }

    fun confirmOrganiserExit(show: Boolean) { _organiser.update { it.copy(confirmExit = show) } }

    fun returnToAssembly() {
        _state.value.result?.let { result -> preferences.edit { putString("acknowledged", result.id.toString()) } }
        _state.update { it.copy(result = null, message = null) }
    }

    fun changeAssembly(action: PageAssembly.() -> Unit) {
        if (active?.isActive == true) return
        assembly?.apply(action)
        publishAssembly()
    }

    private fun publishAssembly() {
        val layout = assembly ?: return
        _organiser.update { it.copy(pages = layout.pages, selection = layout.selected, dirty = layout.dirty,
            undo = layout.canUndo, redo = layout.canRedo) }
    }

    fun organiserIndexed(id: String) = updateSources {
        val record = repository.readerEntry(id).getOrNull()?.first ?: fail(StructuralError.SOURCE)
        inspectOrganiserSource(record.toToolSource(), null)
    }

    fun organiserPicker(uri: Uri, image: ImagePlacement?) = updateSources {
        inspectOrganiserSource(pickerSource(uri, if (image == null) "PDF" else "Image"), image)
    }

    private suspend fun inspectOrganiserSource(source: ToolSource, image: ImagePlacement?) {
        val current = _organiser.value
        val existing = current.sources.firstOrNull { image == null && it.source.uri == source.uri && it.image == null }
        if (existing != null) {
            _organiser.update { it.copy(pending = existing) }
            return
        }
        val lowMemory = context.getSystemService(ActivityManager::class.java).isLowRamDevice
        val maxDocuments = if (lowMemory) 4 else MAX_INPUTS
        val maxBytes = if (lowMemory) 128L * 1024 * 1024 else MAX_BYTES
        if (current.sources.size >= maxDocuments) fail(StructuralError.SIZE_LIMIT)
        val (before, count, raster) = if (image == null) {
            val (signature, report) = transaction.snapshot(input(source))
            when {
                report.features and SIGNATURE != 0 -> fail(StructuralError.SIGNED_DOCUMENT)
                report.features and ENCRYPTED != 0 -> fail(StructuralError.UNSUPPORTED_SECURITY)
                report.features and (COMPLEX_CATALOG or PAGE_ANNOTATIONS) != 0 -> fail(StructuralError.PRESERVATION)
            }
            Triple(signature, report.pages, null)
        } else {
            if (assembly == null || !image.valid()) fail(StructuralError.INVALID_REQUEST)
            val (signature, preview) = inspectImage(context, transaction, input(source))
            Triple(signature, 1, preview)
        }
        if (current.sources.sumOf { it.fingerprint.bytes } + before.bytes > maxBytes ||
            current.sources.sumOf { it.count } + count > MAX_PAGES) fail(StructuralError.SIZE_LIMIT)
        val item = OrganiserSource(current.sources.size, source, before, count, image, raster?.dimensions, raster?.bitmap)
        if (assembly == null) {
            assembly = PageAssembly(item.key, item.count)
            _organiser.update { it.copy(sources = listOf(item)) }
            publishAssembly()
        } else _organiser.update { it.copy(pending = item) }
    }

    fun dismissOrganiserInsert() { _organiser.update { it.copy(pending = null) } }

    fun insertOrganiserSource(ranges: List<IntRange>, slot: Int, image: ImagePlacement? = null): Boolean {
        val chosen = _organiser.value.pending ?: return false
        val pending = if (image == null) chosen else chosen.copy(image = image)
        if (pending.image?.valid() == false) return false
        if (ranges.isEmpty() || ranges.any { it.first < 0 || it.last >= pending.count || it.isEmpty() }) return false
        val origins = ranges.flatMap { range -> range.map { AssemblyOrigin.Source(pending.key, it) } }
        if (assembly?.insert(origins, slot) != true) return false
        _organiser.update { state ->
            state.copy(pending = null, sources = state.sources.let { if (pending in it) it else it + pending })
        }
        publishAssembly()
        return true
    }

    fun saveAssembly(name: String, extract: Boolean) {
        val layout = assembly ?: return
        if (active?.isActive == true) return
        val pages = layout.pages.let { all -> if (extract) all.filter { it.id in layout.selected } else all }
        if (pages.isEmpty()) { message("Select pages to extract."); return }
        val names = try { outputNames(name, 1) } catch (error: RangeError) { message(error.message); return }
        val used = pages.mapNotNullTo(mutableSetOf()) { (it.origin as? AssemblyOrigin.Source)?.key }
        val available = _organiser.value.sources
        val sources = if (used.isEmpty()) available.take(1) else available.filter { it.key in used }
        val indices = sources.mapIndexed { index, item -> item.key to index }.toMap()
        val operation = Operation.Assemble(pages.map { it.output(indices) })
        confirmOrganiserExit(false)
        runVerified(Manipulation.ORGANISE, sources.map { input(it.source).expecting(it.fingerprint, it.image) },
            operation, names, null) {
            if (!extract) { layout.markSaved(pages); publishAssembly() }
        }
    }

    fun cropAssembly(reference: LogicalPage, ids: Set<Long>, crop: PageCrop) = updateSources {
        val layout = assembly ?: return@updateSources
        val selected = layout.pages.filter { it.id in ids }
        val sizes = organiserSizes((selected + reference).distinctBy(LogicalPage::id))
        val referenceSize = sizes.getValue(reference.id).rotated(reference.rotation)
        val visible = crop.visible(referenceSize)
        if (!crop.valid() || visible.width < MIN_VISIBLE_SIDE || visible.height < MIN_VISIBLE_SIDE ||
            selected.any { sizes.getValue(it.id).rotated(it.rotation) != referenceSize }) {
            message("Apply matching crop margins to pages with the same displayed dimensions.")
            return@updateSources
        }
        layout.replace(ids) { it.copy(crop = crop) }
        publishAssembly()
    }

    fun resizeAssembly(ids: Set<Long>, resize: PageResize?) = updateSources {
        val layout = assembly ?: return@updateSources
        val selected = layout.pages.filter { it.id in ids }
        if (resize != null && !resize.valid()) fail(StructuralError.INVALID_REQUEST)
        if (resize?.mode == ResizeMode.CANVAS) {
            val sizes = organiserSizes(selected.filter { it.origin is AssemblyOrigin.Source })
            if (selected.any { page ->
                val source = sizes[page.id] ?: return@any false
                val area = page.crop.visible(source.rotated(page.rotation))
                area.width > resize.paper.width - 2 * resize.margin || area.height > resize.paper.height - 2 * resize.margin
            }) {
                message("Choose a larger canvas or fit the content proportionally.")
                return@updateSources
            }
        }
        layout.replace(ids) { page ->
            if (page.origin is AssemblyOrigin.Blank && resize != null)
                page.copy(origin = AssemblyOrigin.Blank(resize.paper.rotated(page.rotation)), crop = PageCrop())
            else page.copy(resize = resize)
        }
        publishAssembly()
    }

    private suspend fun organiserSizes(pages: List<LogicalPage>): Map<Long, Paper> = buildMap {
        val sources = _organiser.value.sources.associateBy(OrganiserSource::key)
        for (page in pages) (page.origin as? AssemblyOrigin.Blank)?.let { put(page.id, it.paper) }
        val fromPdf = pages.filter { it.origin is AssemblyOrigin.Source }.groupBy { (it.origin as AssemblyOrigin.Source).key }
        for ((key, group) in fromPdf) {
            val source = sources.getValue(key)
            if (source.image != null) {
                for (page in group) put(page.id, source.image.paper)
            } else {
                val opened = preview(source.source, source.fingerprint)
                try {
                    val geometry = mutableMapOf<Int, Paper>()
                    for (page in group) {
                        val ref = (page.origin as AssemblyOrigin.Source).index
                        put(page.id, geometry.getOrPut(ref) { opened.geometry(ref) })
                    }
                } finally { opened.close() }
            }
        }
    }

    fun addIndexed(ids: List<String>) = updateSources {
        for (id in ids.take(MAX_INPUTS)) {
            val document = repository.readerEntry(id).getOrNull()?.first ?: continue
            append(document.toToolSource())
        }
    }

    fun addPicker(uris: List<Uri>) = updateSources {
        for (uri in uris.distinct().take(MAX_INPUTS)) {
            if (uri.scheme != "content") continue
            append(pickerSource(uri, "PDF"))
        }
    }

    private suspend fun pickerSource(uri: Uri, fallback: String) = withContext(Dispatchers.IO) {
        if (uri.scheme != "content") fail(StructuralError.SOURCE)
        runCatching { context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null else ToolSource(uri,
                cursor.getString(0)?.take(160) ?: fallback, if (cursor.isNull(1)) null else cursor.getLong(1))
        } }.getOrNull() ?: ToolSource(uri, fallback, null)
    }

    fun retry(source: ToolSource, password: ByteArray) {
        if (active?.isActive == true) { password.fill(0); return }
        updateSources { try { inspect(source, password) } finally { password.fill(0) } }
    }

    private fun updateSources(block: suspend () -> Unit) {
        if (active?.isActive == true || _state.value.tool == null) return
        _state.update { it.copy(checking = true, message = null) }
        active = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: StructuralException) { message(problem(e.error)) }
            catch (_: Exception) { message("One or more PDFs could not be inspected.") }
            finally { _state.update { it.copy(checking = false) } }
        }
    }

    private suspend fun append(source: ToolSource) {
        val current = _state.value
        if (current.sources.any { it.uri == source.uri }) return
        val limit = if (current.tool in setOf(Manipulation.MERGE, Manipulation.COMPRESS)) MAX_INPUTS else 1
        if (current.sources.size >= limit) { message("Choose up to $limit PDF documents."); return }
        _state.update { it.copy(sources = it.sources + source) }
        inspect(source, byteArrayOf())
    }

    private suspend fun inspect(source: ToolSource, password: ByteArray) {
        var bytes = source.bytes
        val report = try {
            if (_state.value.tool == Manipulation.COMPRESS) {
                val inspected = transaction.inspectCompression(input(source))
                bytes = inspected.first
                inspected.second
            } else transaction.inspect(input(source), password)
        }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { StructuralReport(StructuralError.SOURCE, 0, 0) }
        val updated = source.copy(bytes = bytes, report = report.takeIf { it.error == StructuralError.SUCCESS },
            error = report.error.takeUnless { it == StructuralError.SUCCESS })
        _state.update { state -> state.copy(sources = state.sources.map { if (it.uri == source.uri) updated else it }) }
    }

    fun remove(source: ToolSource) {
        if (active?.isActive != true) _state.update { it.copy(sources = it.sources.filterNot { item -> item.uri == source.uri }) }
    }

    fun move(uri: Uri, delta: Int) {
        if (active?.isActive == true) return
        _state.update { state ->
            val order = state.sources.toMutableList()
            val from = order.indexOfFirst { it.uri == uri }
            val to = from + delta
            if (from < 0 || to !in order.indices) state else {
                order.add(to, order.removeAt(from))
                state.copy(sources = order)
            }
        }
    }

    fun run(operation: Operation, names: List<String>, tree: Uri?) {
        val current = _state.value
        val tool = current.tool ?: return
        if (active?.isActive == true || current.sources.any { it.report == null }) return
        val lowMemory = context.getSystemService(ActivityManager::class.java).isLowRamDevice
        if (lowMemory && (current.sources.size > 4 || current.sources.sumOf { (it.bytes ?: MAX_BYTES).coerceIn(0, MAX_BYTES) } > 128L * 1024 * 1024)) {
            message("This device can process up to four PDFs and 128 MiB at once.")
            return
        }
        runVerified(tool, current.sources.map(::input), operation, names, tree)
    }

    fun compress(preset: CompressionPreset, request: CompressionRequest, overrides: Map<Uri, CompressionPreset>, singleName: String) {
        val selected = _state.value.sources
        if (active?.isActive == true || _state.value.tool != Manipulation.COMPRESS || selected.isEmpty() || !request.valid()) return
        if (selected.size == 1 && runCatching { outputNames(singleName, 1) }.isFailure) {
            message("Choose a valid PDF filename.")
            return
        }
        val lowMemory = context.getSystemService(ActivityManager::class.java).isLowRamDevice
        val maxBatch = if (lowMemory) 4 else MAX_INPUTS
        val maxBytes = if (lowMemory) 128L * 1024 * 1024 else MAX_BYTES
        if (selected.size > maxBatch || selected.filter { it.report != null }.sumOf { it.bytes ?: MAX_BYTES } > maxBytes) {
            message("This batch can process up to $maxBatch PDFs and ${maxBytes / (1024 * 1024)} MiB.")
            return
        }
        _state.update { it.copy(phase = Phase.PREPARING, compressionRows = emptyList(), message = null, result = null) }
        active = scope.launch {
            try {
                for ((index, source) in selected.withIndex()) {
                    val individual = overrides[source.uri]
                        ?.takeUnless { it in setOf(CompressionPreset.TARGET, CompressionPreset.CUSTOM) }
                    val applied = individual?.let { CompressionRequest(CompressionSettings(it.dpi, it.quality)) } ?: request
                    val label = individual ?: preset
                    _state.update { it.copy(phase = Phase.OPENING, currentDocument = index + 1) }
                    val row = try {
                        if (source.report == null) fail(source.error ?: StructuralError.SOURCE)
                        val flags = source.report.features
                        if (flags and SIGNATURE != 0) fail(StructuralError.SIGNED_DOCUMENT)
                        if (flags and ENCRYPTED != 0) fail(StructuralError.UNSUPPORTED_SECURITY)
                        if (!applied.settings.lossless && flags and (COMPLEX_CATALOG or PAGE_ANNOTATIONS) != 0)
                            fail(StructuralError.PRESERVATION)
                        val name = if (selected.size == 1) outputNames(singleName, 1).single()
                            else compressionName(source.name, index)
                        val result = transaction.execute(listOf(input(source)), Operation.Compress(applied), listOf(name), byteArrayOf(),
                            PrivateDestination(context, root, Manipulation.COMPRESS.name)) { phase ->
                            if (phase != Phase.COMPLETE) _state.update { it.copy(phase = phase) }
                        }
                        withContext(NonCancellable) {
                            val verified = readResult(File(root, result.id.toString()), emptyList())
                            _state.update { it.copy(result = verified) }
                            CompressionRow(source, label, verified.outputs.single(), result.compression, result.reports.single().images)
                        }
                    } catch (error: CancellationException) { throw error }
                    catch (error: StructuralException) { CompressionRow(source, label, message = problem(error.error)) }
                    catch (_: Exception) { CompressionRow(source, label, message = "This PDF could not be compressed.") }
                    _state.update { it.copy(compressionRows = it.compressionRows + row) }
                }
            } catch (error: CancellationException) {
                message("Remaining compression jobs cancelled. Verified results stay in Files.")
                throw error
            } finally { _state.update { it.copy(phase = null, currentDocument = 0) } }
        }
    }

    private fun runVerified(tool: Manipulation, inputs: List<StructuralInput>, operation: Operation, names: List<String>,
        tree: Uri?, committedAction: () -> Unit = {}) {
        _state.update { it.copy(phase = Phase.PREPARING, message = null, result = null) }
        active = scope.launch {
            var committed: ToolResult? = null
            try {
                val result = transaction.execute(inputs, operation, names, byteArrayOf(),
                    PrivateDestination(context, root, tool.name)) { phase ->
                    if (phase != Phase.COMPLETE) _state.update { it.copy(phase = phase) }
                }
                withContext(NonCancellable) {
                    committed = readResult(File(root, result.id.toString()), result.reports.mapNotNull {
                        if (it.features and METADATA_OMITTED != 0) "Some document-level metadata was omitted." else null
                    }.distinct())
                    _state.update { it.copy(result = committed) }
                    committedAction()
                }
                if (tree != null && committed != null) exportOutput(committed!!.outputs.single(), tree)
            } catch (e: CancellationException) {
                val residual = withContext(NonCancellable + Dispatchers.IO) { exportResidual() }
                message(if (residual != null) "Saving was interrupted. Check the destination for ${residual.take(120)}."
                    else if (committed == null) "Processing cancelled." else "The verified PDFs are saved in PDFcraft.")
                throw e
            } catch (e: StructuralException) {
                message(problem(e.error))
            } catch (_: Exception) {
                message("The PDF operation could not finish.")
            } finally { _state.update { it.copy(phase = null) } }
        }
    }

    fun export(output: ToolOutput, tree: Uri) {
        if (active?.isActive == true) return
        _state.update { it.copy(phase = Phase.PUBLISHING, message = null) }
        active = scope.launch {
            try { exportOutput(output, tree) }
            catch (e: CancellationException) {
                val residual = withContext(NonCancellable + Dispatchers.IO) { exportResidual() }
                message(residual?.let { "Saving was interrupted. Check the destination for ${it.take(120)}." } ?: "Export cancelled.")
                throw e
            } catch (_: Exception) { message("The export could not finish. Your verified copy is in PDFcraft.") }
            finally { _state.update { it.copy(phase = null) } }
        }
    }

    private suspend fun exportOutput(output: ToolOutput, tree: Uri) {
        if (withContext(Dispatchers.IO) { exportResidual() } != null) fail(StructuralError.PUBLICATION)
        val expected = withContext(Dispatchers.IO) { privateRead(output.file) { fingerprint(it, MAX_BYTES) } }
        val destination = TreeDestination(context, tree, ::recordExport, clearPending = { marker.delete() })
        val published = privateRead(output.file) { source ->
            destination.publish(UUID.randomUUID(), listOf(output.name), listOf(Artifact(output.file, expected)),
                listOf(output.uri), listOf(source)) { stage -> _state.update { it.copy(phase = stage) } }.single()
        }
        withContext(NonCancellable + Dispatchers.IO) {
            marker.delete()
            repository.import(listOf(published.toString()), Origin.PICKER, requestPersistence = false, recordOpen = false)
            val name = runCatching { context.contentResolver.query(published, arrayOf(OpenableColumns.DISPLAY_NAME),
                null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
            message("Verified copy saved to the selected folder${name?.let { " as ${it.take(120)}" } ?: ""}.")
        }
    }

    private fun recordExport(uri: Uri, fingerprint: Fingerprint) {
        val data = JSONObject().put("uri", uri.toString()).put("sha256", fingerprint.sha256)
            .put("bytes", fingerprint.bytes).toString().toByteArray(Charsets.UTF_8)
        val stream = marker.startWrite()
        try { stream.write(data); marker.finishWrite(stream) }
        catch (e: Exception) { marker.failWrite(stream); throw e }
    }

    private fun exportResidual(): String? = runCatching {
        marker.openRead().use { stream ->
            val buffer = ByteArray(16_384)
            var length = 0
            while (length < buffer.size) {
                val count = stream.read(buffer, length, buffer.size - length)
                if (count <= 0) break
                length += count
            }
            if (length == buffer.size) "the export" else
                JSONObject(String(buffer, 0, length, Charsets.UTF_8)).getString("uri").toUri().lastPathSegment ?: "the export"
        }
    }.getOrNull()

    fun acknowledgeExport() {
        if (active?.isActive == true) return
        scope.launch { withContext(Dispatchers.IO) { marker.delete() }; message(null) }
    }

    fun recover() {
        if (_state.value != ToolState() || active?.isActive == true) return
        active = scope.launch {
            transaction.reapAbandoned()
            val pending = withContext(Dispatchers.IO) {
                root.listFiles()?.filter { it.isDirectory && it.name.startsWith(".pending-") &&
                    runCatching { UUID.fromString(it.name.removePrefix(".pending-")) }.isSuccess }
                    ?.forEach { it.deleteRecursively() }
                val acknowledged = preferences.getString("acknowledged", null)
                root.listFiles()?.filter { runCatching { UUID.fromString(it.name) }.isSuccess }
                    ?.maxByOrNull(File::lastModified)?.takeUnless { it.name == acknowledged }
            }
            if (_state.value != ToolState()) return@launch
            val result = pending?.let { folder ->
                try { readResult(folder, emptyList()) } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            val residual = withContext(Dispatchers.IO) { exportResidual() }
            if (result != null || residual != null) _state.value = ToolState(tool = result?.tool ?: Manipulation.MERGE,
                result = result, message = residual?.let { "An interrupted export may remain in the destination: ${it.take(120)}" })
        }
    }

    private suspend fun readResult(folder: File, notes: List<String>): ToolResult = withContext(Dispatchers.IO) {
        val manifest = File(folder, "result.json")
        if (!manifest.isFile || manifest.length() !in 1..32_768L) fail(StructuralError.INVALID_OUTPUT)
        val json = JSONObject(manifest.readText(Charsets.UTF_8))
        val entries = json.getJSONArray("outputs")
        if (entries.length() !in 1..MAX_OUTPUTS) fail(StructuralError.INVALID_OUTPUT)
        val outputs = List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            val name = entry.getString("name")
            validateNames(listOf(name))
            val file = File(folder, name)
            val bytes = entry.getLong("bytes")
            if (privateRead(file) { fingerprint(it, MAX_BYTES) } != Fingerprint(bytes, entry.getString("sha256")))
                fail(StructuralError.INVALID_OUTPUT)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.documents", file)
            val result = repository.import(listOf(uri.toString()), Origin.PRIVATE, requestPersistence = false, recordOpen = false)
            ToolOutput(name, bytes, uri, result.documentId, file)
        }
        ToolResult(UUID.fromString(folder.name), Manipulation.valueOf(json.getString("operation")), outputs, notes)
    }

    fun cancel() { active?.cancel() }
    fun message(value: String?) { _state.update { it.copy(message = value) } }

    private fun input(source: ToolSource) = StructuralInput.granted(context, source.uri) {
        source.uri.authority == "${context.packageName}.documents" ||
            context.checkUriPermission(source.uri, android.os.Process.myPid(), android.os.Process.myUid(),
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    suspend fun preview(source: ToolSource, expected: Fingerprint? = null): ToolPreview {
        val lease = transaction.acquire(input(source))
        return try {
            if (expected != null && withContext(Dispatchers.IO) { fingerprint(lease.descriptor, MAX_BYTES) } != expected)
                fail(StructuralError.SOURCE_CHANGED)
            ToolPreview(IsolatedPdfEngine(context).open(lease, null), lease)
        }
        catch (error: Throwable) { lease.close(); throw error }
    }
}

internal class ToolPreview(private val document: PdfDocument<Bitmap>, private val lease: PdfSourceLease) {
    suspend fun page(index: Int, edge: Int = 144): Bitmap = document.render(index, RenderRegion.fit(document.geometry(index), edge, edge))
    suspend fun geometry(index: Int): Paper = document.geometry(index).let { Paper(it.widthPoints, it.heightPoints) }
    suspend fun close() = withContext(NonCancellable) { try { document.close() } finally { lease.close() } }
}

private fun DocumentRecord.toToolSource() = ToolSource(location.uri.toUri(), metadata.name, metadata.bytes)

internal fun problem(error: StructuralError): String = when (error) {
    StructuralError.PASSWORD -> "The PDF needs a password, or the password was incorrect."
    StructuralError.SIGNED_DOCUMENT -> "This PDF contains signature fields. PDFcraft keeps signed documents intact."
    StructuralError.PRESERVATION -> "This edit cannot safely preserve the PDF’s forms, links or other document features."
    StructuralError.UNSUPPORTED_SECURITY, StructuralError.VALIDATION_UNAVAILABLE -> "This protected PDF cannot be processed with the available verification."
    StructuralError.SIZE_LIMIT, StructuralError.MEMORY -> "The PDF exceeds the processing limit."
    StructuralError.STORAGE -> "There is not enough free storage for a verified copy."
    StructuralError.SOURCE, StructuralError.SOURCE_CHANGED -> "A source PDF changed or is inaccessible. Select it again."
    StructuralError.IMAGE -> "This image could not be decoded. Choose a supported JPEG, PNG, WebP or HEIF image within the size limit."
    StructuralError.NOT_SMALLER -> "No verified candidate was smaller. The original is available in Files."
    StructuralError.DAMAGED, StructuralError.WARNINGS -> "This PDF could not be verified without repair."
    StructuralError.CONFLICT -> "Choose a different output name."
    StructuralError.PUBLICATION -> "The destination could not be verified. Check it for an incomplete copy before trying again."
    StructuralError.BUSY -> "Another PDF operation is running."
    StructuralError.DEADLINE, StructuralError.WORKER -> "The PDF worker stopped. You can try again."
    else -> "The operation could not produce a verified PDF."
}

private fun compressionName(name: String, index: Int): String {
    val stem = name.substringBeforeLast('.').take(58).trim().filterNot { it.isISOControl() || it in "\\/:*?\"<>|" }
    return runCatching { outputNames("${stem}_compressed", 1).single() }.getOrDefault("Compressed-${index + 1}.pdf")
}
