package com.simplecraft.pdfcraft.documents

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.simplecraft.pdfcraft.reader.PdfSources
import com.simplecraft.pdfcraft.reader.ReaderSession
import com.simplecraft.pdfcraft.structural.ContentDraft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

internal class DocumentSession(application: Application) : AndroidViewModel(application) {
    private val store = SqliteDocumentStore(application)
    private val providers = AndroidDocumentProviders(application)
    val repository = DocumentRepository(store, providers)
    val management = DocumentManagement(store, providers, SafFileOperations(application), repository)
    private val pdfSources = PdfSources(application, providers)
    val reader = ReaderSession(application, repository, pdfSources, viewModelScope)
    val manipulation by lazy { com.simplecraft.pdfcraft.structural.ManipulationJobs(application, repository, viewModelScope) }
    val scanner by lazy { com.simplecraft.pdfcraft.scanner.ScanJobs(application, repository, viewModelScope) }
    val conversion by lazy { com.simplecraft.pdfcraft.conversion.ConversionJobs(application, repository, viewModelScope) }
    var contentDraft by mutableStateOf<ContentDraft?>(null)
    private val scanRequests = Channel<Unit>(Channel.CONFLATED)
    val scanOpen = scanRequests.receiveAsFlow()
    private val events = Channel<IntakeResult>(Channel.CONFLATED)
    val intake = events.receiveAsFlow()
    private val _intakeBusy = MutableStateFlow(false)
    val intakeBusy = _intakeBusy.asStateFlow()
    private var active: Job? = null
    private var inbound: Job? = null
    private var mutation: Job? = null
    private var duplicateScan: Job? = null

    init {
        viewModelScope.coroutineContext[Job]?.invokeOnCompletion { store.close() }
    }

    fun start() {
        reader.foreground(true)
        if (active != null) return
        active = viewModelScope.launch {
            supervisorScope {
                launch(Dispatchers.IO) { pdfSources.reapAbandoned() }
                launch { tolerateProviderFailure { repository.reviewGrants() } }
                launch { tolerateProviderFailure { repository.watchFolders() } }
            }
        }
    }

    fun stop(retainReader: Boolean = false) {
        if (!retainReader) reader.foreground(false)
        active?.cancel()
        active = null
        repository.cancelDiscovery()
    }

    fun receive(intent: Intent) {
        com.simplecraft.pdfcraft.scanner.incomingImages(intent)?.let { images ->
            if (images.isEmpty()) events.trySend(IntakeResult(message = "Share images with read access to import them."))
            else {
                scanRequests.trySend(Unit)
                scanner.importShared(images)
            }
            return
        }
        if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_SEND) return
        val uri = incomingPdf(intent)
        launchIntake {
            if (uri == null) IntakeResult(message = "Share a PDF with PDFcraft and allow it to read the file.")
            else repository.import(listOf(uri), Origin.SHARED, requestPersistence = false, recordOpen = false)
        }
    }

    fun importPicked(uris: List<String>, readGrant: Boolean) {
        launchIntake { repository.import(uris, Origin.PICKER, requestPersistence = readGrant, recordOpen = false) }
    }

    fun addFolder(uri: String) {
        viewModelScope.launch { events.send(repository.addFolder(uri)) }
    }

    fun authoriseEdits(uri: String) {
        viewModelScope.launch { events.send(management.grantFolder(uri, allowWrite = true)) }
    }

    fun mutate(block: suspend DocumentManagement.() -> Unit) {
        if (mutation?.isActive == true) {
            events.trySend(IntakeResult(message = "A file operation is already running."))
            return
        }
        mutation = viewModelScope.launch {
            try { management.block() }
            catch (e: CancellationException) { throw e }
            catch (e: FileOperationError) { events.send(IntakeResult(message = e.message)) }
            catch (_: Exception) { events.send(IntakeResult(message = "The file operation could not finish.")) }
        }
    }

    fun cancelMutation() { mutation?.cancel() }

    fun findDuplicates() {
        if (duplicateScan?.isActive != true) duplicateScan = viewModelScope.launch { management.scanDuplicates() }
    }

    fun cancelDuplicates() { duplicateScan?.cancel() }

    fun cancelIntake() { inbound?.cancel() }

    private fun launchIntake(block: suspend () -> IntakeResult) {
        inbound?.cancel()
        inbound = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                _intakeBusy.value = true
                events.send(block())
            } finally {
                if (inbound == currentCoroutineContext()[Job]) _intakeBusy.value = false
            }
        }
        inbound?.start()
    }

    private suspend fun tolerateProviderFailure(block: suspend () -> Unit) {
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* The cached index stays available and manual refresh can retry. */ }
    }

    override fun onCleared() {
        stop()
        super.onCleared()
    }
}

internal fun incomingPdf(intent: Intent): String? = try {
    if (!acceptedIncomingType(intent.action, intent.type) ||
        intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0
    ) {
        null
    } else {
        val uri = if (intent.action == Intent.ACTION_VIEW) intent.data
        else IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            ?: intent.clipData?.takeIf { it.itemCount == 1 }?.getItemAt(0)?.uri
        uri?.let(::validatedUri)
    }
} catch (_: RuntimeException) {
    null
}

internal fun validatedUri(uri: Uri): String? {
    val value = uri.toString()
    return value.takeIf { safeContentReference(uri.scheme, uri.authority, value.length, uri.encodedFragment != null) }
}

internal fun pickerUris(intent: Intent): List<String> = try {
    val clip = intent.clipData
    if (clip == null) listOfNotNull(intent.data?.let(::validatedUri))
    else (0 until minOf(clip.itemCount, MAX_PICKED)).mapNotNull { clip.getItemAt(it).uri?.let(::validatedUri) }
        .distinct().ifEmpty { listOfNotNull(intent.data?.let(::validatedUri)) }
} catch (_: RuntimeException) {
    emptyList()
}
