package com.simplecraft.pdfcraft.conversion

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.Origin
import com.simplecraft.pdfcraft.reader.PdfException
import com.simplecraft.pdfcraft.reader.PdfFailure
import com.simplecraft.pdfcraft.structural.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File

internal data class ConversionQueueState(val route: ConversionRoute? = null, val inputs: List<ConversionInput> = emptyList(),
    val work: String? = null, val results: List<ConversionResult> = emptyList(), val messages: List<String> = emptyList(),
    val interruptedExport: Boolean = false, val tableReview: PdfTableReview? = null)

internal class ConversionJobs(private val context: Context, private val repository: DocumentRepository, private val scope: CoroutineScope) {
    private val transaction = ConversionTransaction(context)
    private val current = MutableStateFlow(ConversionQueueState())
    val state = current.asStateFlow()
    private var job: Job? = null
    private val pending = AtomicFile(File(context.noBackupFilesDir, "conversion-export-pending"))

    fun open(route: ConversionRoute, ids: List<String> = emptyList()) {
        if (job?.isActive == true) return
        current.value = ConversionQueueState(route = route, results = current.value.results,
            interruptedExport = pending.baseFile.exists())
        if (ids.isNotEmpty()) job = scope.launch {
            val items = withContext(Dispatchers.IO) {
                ids.take(MAX_CONVERSION_INPUTS).mapNotNull { id ->
                    val entry = repository.readerEntry(id).getOrNull() ?: return@mapNotNull null
                    val location = entry.second.firstOrNull { it.availability == com.simplecraft.pdfcraft.documents.Availability.AVAILABLE }
                        ?: return@mapNotNull null
                    ConversionInput(location.uri.toUri(), entry.first.metadata.name)
                }
            }
            current.update { it.copy(inputs = items) }
        }
    }

    fun close(): Boolean {
        if (current.value.work != null) {
            cancel()
            return false
        }
        job?.cancel()
        current.update { it.copy(route = null, inputs = emptyList(), messages = emptyList(), tableReview = null) }
        return true
    }

    fun add(uris: List<Uri>) {
        if (job?.isActive == true || uris.isEmpty()) return
        if (uris.size + current.value.inputs.size > MAX_CONVERSION_INPUTS) {
            message("Select up to $MAX_CONVERSION_INPUTS files at once.")
            return
        }
        job = scope.launch {
            val inputs = withContext(Dispatchers.IO) {
                uris.filter { it.scheme == "content" }.distinct().map { uri ->
                    val name = runCatching { context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                        null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull()
                    ConversionInput(uri, name?.filterNot(Char::isISOControl)?.take(130)?.ifBlank { "Document" } ?: "Document")
                }
            }
            current.update { old -> old.copy(inputs = (old.inputs + inputs).distinctBy(ConversionInput::uri)) }
        }
    }

    fun edit(index: Int, command: String) {
        if (job?.isActive == true) return
        current.update { old ->
            val items = old.inputs.toMutableList()
            if (index !in items.indices) return@update old
            val item = items[index]
            when (command) {
                "remove" -> items.removeAt(index)
                "duplicate" -> if (items.size < MAX_CONVERSION_INPUTS) items.add(index + 1, item)
                "rotate" -> items[index] = item.copy(turns = (item.turns + 1) % 4)
                "up" -> if (index > 0) items.add(index - 1, items.removeAt(index))
                "down" -> if (index < items.lastIndex) items.add(index + 1, items.removeAt(index))
            }
            old.copy(inputs = items)
        }
    }

    fun run(request: ConversionRequest) {
        val items = current.value.inputs
        if (job?.isActive == true || items.isEmpty()) return
        if (request.route.engine == ConvertEngine.PDF_TABLE && items.size == 1) {
            current.update { it.copy(work = "Preparing table review", messages = emptyList()) }
            job = scope.launch {
                try {
                    val review = transaction.reviewTables(items.single(), request) { phase -> current.update { it.copy(work = phase) } }
                    current.update { it.copy(tableReview = review) }
                } catch (failure: CancellationException) { throw failure }
                catch (failure: Exception) { message(conversionIssue(failure)) }
                finally { current.update { it.copy(work = null) } }
            }
            return
        }
        runInputs(request, items)
    }

    fun cancelTableReview() { current.update { it.copy(tableReview = null) } }

    fun inspectOffice(request: ConversionRequest) {
        val input = current.value.inputs.singleOrNull() ?: return
        if (job?.isActive == true || request.route.engine != ConvertEngine.OFFICE) return
        current.update { it.copy(work = "Inspecting the Office document", messages = emptyList()) }
        job = scope.launch {
            try { message(transaction.inspectOffice(input, request)) }
            catch (failure: CancellationException) { throw failure }
            catch (failure: Exception) { message(conversionIssue(failure)) }
            finally { current.update { it.copy(work = null) } }
        }
    }

    fun saveTableReview(tables: List<OfficeSheet>, route: ConversionRoute) {
        if (job?.isActive == true || route.engine != ConvertEngine.PDF_TABLE) return
        val review = current.value.tableReview ?: return
        cancelTableReview()
        runInputs(review.request.copy(route = route), listOf(review.input), review.copy(tables = tables))
    }

    private fun runInputs(request: ConversionRequest, items: List<ConversionInput>, reviewed: PdfTableReview? = null) {
        current.update { it.copy(work = "Preparing conversion", messages = emptyList()) }
        job = scope.launch {
            val groups = if (request.route.source == ConvertSource.IMAGE) listOf(items) else items.map { listOf(it) }
            try {
                for ((index, group) in groups.withIndex()) {
                    try {
                        val result = transaction.execute(group, request, reviewed) { phase ->
                            current.update { it.copy(work = "${index + 1} of ${groups.size} · $phase") }
                        }
                        withContext(NonCancellable) {
                            val files = result.files.map { file ->
                                if (file.format != PublicationFormat.PDF) file else {
                                    val id = repository.import(listOf(uri(file).toString()), Origin.PRIVATE,
                                        requestPersistence = false, recordOpen = false).documentId
                                    file.copy(indexId = id)
                                }
                            }
                            current.update { it.copy(results = (listOf(result.copy(files = files)) + it.results).take(16)) }
                        }
                    } catch (error: CancellationException) { throw error }
                    catch (error: Exception) { message("${group.first().name} · ${conversionIssue(error)}") }
                }
            } catch (error: CancellationException) { message("Conversion cancelled. Completed results are available."); throw error }
            finally { current.update { it.copy(work = null) } }
        }
    }

    fun uri(file: ConvertedFile): Uri = FileProvider.getUriForFile(context, "${context.packageName}.documents", file.file)

    fun export(file: ConvertedFile, folder: Uri) {
        if (job?.isActive == true || pending.baseFile.exists()) return
        current.update { it.copy(work = "Exporting verified output") }
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val artifact = Artifact(file.file, file.hash)
                    TreeDestination(context, folder, { output, hash ->
                        val stream = pending.startWrite()
                        try {
                            stream.write(JSONObject().put("uri", output.toString()).put("sha256", hash.sha256).toString().toByteArray())
                            pending.finishWrite(stream)
                        } catch (error: Exception) { pending.failWrite(stream); throw error }
                    }, { pending.delete() }, file.format).publish(java.util.UUID.randomUUID(), listOf(file.name), listOf(artifact),
                        listOf(uri(file)), emptyList()) { phase ->
                        if (phase == Phase.VERIFYING) current.update { it.copy(work = "Verifying exported bytes") }
                    }
                    pending.delete()
                }
                message("Export verified in the selected folder.")
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) { message(conversionIssue(error)) }
            finally { current.update { it.copy(work = null, interruptedExport = pending.baseFile.exists()) } }
        }
    }

    fun acknowledgeExport() {
        if (job?.isActive == true) return
        scope.launch {
            withContext(Dispatchers.IO) { pending.delete() }
            current.update { it.copy(interruptedExport = false) }
        }
    }

    fun delete(file: ConvertedFile) {
        if (job?.isActive == true || file.format == PublicationFormat.PDF) return
        job = scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                val root = File(context.filesDir, "documents/Converted").canonicalFile
                val target = file.file.canonicalFile
                if (target.parentFile?.parentFile != root || target != file.file.absoluteFile) false
                else {
                    context.revokeUriPermission(uri(file), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    target.delete()
                }
            }
            if (deleted) current.update { state -> state.copy(results = state.results.mapNotNull { result ->
                val files = result.files.filterNot { it.file == file.file }
                if (files.isEmpty()) null else result.copy(files = files)
            }) } else message("The private result could not be removed.")
        }
    }

    fun cancel() { job?.cancel() }
    private fun message(value: String) { current.update { it.copy(messages = (it.messages + value).takeLast(16)) } }
}

private fun conversionIssue(error: Exception): String = when (error) {
    is PdfException -> when (error.failure) {
        PdfFailure.PASSWORD_REQUIRED_OR_UNSUPPORTED, PdfFailure.PASSWORD_REJECTED_OR_UNSUPPORTED -> "Encrypted PDFs are unavailable for conversion."
        PdfFailure.STORAGE_LIMIT, PdfFailure.MEMORY_LIMIT, PdfFailure.SOURCE_LIMIT -> "The file exceeded a conversion resource limit."
        else -> "The PDF could not be opened, rendered or read completely."
    }
    is StructuralException -> problem(error.error)
    is java.nio.charset.CharacterCodingException -> "The input is not valid UTF-8 or BOM-marked UTF-16."
    is IllegalArgumentException, is IllegalStateException -> error.message?.take(150) ?: "The file or settings could not be verified."
    else -> "The file could not be converted or verified."
}
