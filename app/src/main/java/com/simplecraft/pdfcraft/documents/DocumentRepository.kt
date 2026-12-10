package com.simplecraft.pdfcraft.documents

import com.simplecraft.pdfcraft.reader.ReadingPosition

import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal class DocumentRepository(
    private val store: DocumentStore,
    private val providers: DocumentProviders,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val revision = MutableStateFlow(0L)
    private val rootRevision = MutableStateFlow(0L)
    private val discovery = Mutex()
    private val permissionChanges = Mutex()
    private val _status = MutableStateFlow(DiscoveryStatus())
    val status = _status.asStateFlow()
    @Volatile private var currentDiscovery: Job? = null

    fun documents(query: DocumentQuery) = revision.mapLatest { read { store.query(query) } }
    fun folders(parent: String, offset: Int = 0) = revision.mapLatest { read { store.folders(parent, PAGE_SIZE, offset) } }
    fun folder(id: String) = revision.mapLatest { read { store.folder(id) } }
    fun details(id: String) = revision.mapLatest { read { store.find(id) } }
    fun <T> watchIndex(block: () -> T) = revision.mapLatest { read(block) }
    fun updateIndex(foldersChanged: Boolean = false) {
        changed()
        if (foldersChanged) rootRevision.update { it + 1 }
    }

    suspend fun <T> maintainIndex(block: suspend () -> T): T = discovery.withLock { withContext(io) { block() } }

    suspend fun page(query: DocumentQuery) = read { store.query(query) }
    suspend fun folderPage(parent: String, offset: Int) = read { store.folders(parent, PAGE_SIZE, offset) }

    suspend fun import(
        uris: List<String>, origin: Origin, requestPersistence: Boolean, recordOpen: Boolean = true,
    ): IntakeResult = withContext(io) {
        val unique = uris.distinct().take(MAX_PICKED)
        var first: String? = null
        var rejected = 0
        var temporary = 0
        for (uri in unique) {
            currentCoroutineContext().ensureActive()
            try {
                if (origin == Origin.SHARED && !providers.hasRead(uri)) throw SecurityException()
                val document = providers.inspect(uri, origin, verifyHeader = true)
                permissionChanges.withLock {
                    val saved = if (requestPersistence) providers.persistRead(uri) else false
                    val grant = when {
                        origin == Origin.PRIVATE -> Grant.PRIVATE
                        saved || uri in providers.persistedReads() -> Grant.PERSISTED
                        else -> Grant.TEMPORARY
                    }
                    if (grant == Grant.TEMPORARY) temporary++
                    val opened = if (recordOpen && first == null) clock() else null
                    store.upsert(document.copy(location = document.location.copy(grant = grant)), opened)
                }
                changed()
                if (first == null) first = document.id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                rejected++
            }
        }
        val message = when {
            first == null -> "Could not open a valid PDF. Check the file and its access permission."
            rejected > 0 && temporary > 0 -> "$rejected file(s) could not be opened. Some files have temporary access."
            rejected > 0 -> "$rejected file(s) could not be opened."
            temporary > 0 -> "Access is temporary. Select the PDF again if its grant expires."
            else -> null
        }
        IntakeResult(first, message)
    }

    suspend fun addFolder(uri: String, beforeScan: () -> Unit = {}): IntakeResult = withContext(io) {
        try {
            val folder = providers.root(uri)
            permissionChanges.withLock {
                if (!providers.persistRead(uri)) {
                    return@withContext IntakeResult(message = "This provider could not save folder access. Select individual PDFs instead.")
                }
                store.saveRoot(folder)
            }
            rootRevision.update { it + 1 }
            changed()
            beforeScan()
            refresh(setOf(folder.source))
            IntakeResult()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            IntakeResult(message = "Could not add this folder. Check the location and try again.")
        }
    }

    suspend fun open(id: String): IntakeResult = withContext(io) {
        val locations = try {
            store.alternatives(id)
        } catch (_: Exception) {
            return@withContext IntakeResult(message = "Could not read the document index. Try again.")
        }
        if (locations.isEmpty()) return@withContext IntakeResult(message = "This document is no longer in the index.")
        var opened = false
        for (location in locations) {
            currentCoroutineContext().ensureActive()
            try {
                val actual = providers.inspect(location.uri, location.origin, verifyHeader = true)
                if (actual.id != id) throw FileNotFoundException()
                store.upsert(actual.copy(location = location.copy(
                    provider = actual.location.provider ?: location.provider, availability = Availability.AVAILABLE,
                )), clock())
                opened = true
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                store.updateLocation(location.copy(availability = availability(e)))
            }
        }
        changed()
        IntakeResult(id, if (opened) null else "The PDF is unavailable. Select it again to restore access.")
    }

    suspend fun readerEntry(id: String): Result<Pair<DocumentRecord, List<Location>>?> = read {
        store.find(id)?.let { it to store.alternatives(id).take(16) }
    }

    suspend fun readingPosition(id: String): ReadingPosition? = read { store.readingPosition(id) }.getOrNull()

    suspend fun bookmarks(id: String) = withContext(io) { store.bookmarks(id) }

    suspend fun addBookmark(id: String, position: ReadingPosition, label: String) = maintainIndex {
        store.addBookmark(id, position.page, position.fraction, bookmarkLabel(label), clock())
    }

    suspend fun nameBookmark(id: String, bookmark: Long, label: String) = maintainIndex {
        store.nameBookmark(id, bookmark, bookmarkLabel(label))
    }

    suspend fun deleteBookmarks(id: String, bookmarks: Set<Long>) = maintainIndex { store.deleteBookmarks(id, bookmarks) }

    private fun bookmarkLabel(label: String) = label.take(80).filterNot { it.isISOControl() }.trim()

    suspend fun saveReadingPosition(id: String, position: ReadingPosition, time: Long) = withContext(io) {
        store.saveReadingPosition(id, position, time)
    }

    suspend fun recordReaderOpen(id: String, location: Location) = maintainIndex {
        val current = store.find(id) ?: return@maintainIndex
        val live = store.alternatives(id).firstOrNull { it.uri == location.uri && it.source == location.source }
            ?: return@maintainIndex
        store.upsert(current.copy(location = live.copy(availability = Availability.AVAILABLE)), clock())
        changed()
    }

    suspend fun reviewGrants() = withContext(io) {
        permissionChanges.withLock {
            val grants = providers.persistedReads()
            var dirty = false
            for (root in store.roots()) {
                if (root.uri !in grants && root.availability != Availability.REVOKED) {
                    store.setSourceStatus(root.source, Availability.REVOKED)
                    dirty = true
                }
            }
            var offset = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val batch = store.directLocations(offset, PAGE_SIZE)
                for (location in batch) {
                    if (location.availability == Availability.AVAILABLE && location.uri !in grants &&
                        !providers.hasRead(location.uri)
                    ) {
                        store.updateLocation(location.copy(availability = Availability.REVOKED))
                        dirty = true
                    }
                }
                if (batch.size < PAGE_SIZE) break
                offset += PAGE_SIZE
            }
            if (dirty) changed()
        }
    }

    suspend fun refresh(sources: Set<String>? = null) = discovery.withLock {
        coroutineScope {
            val scan = launch(io) { refreshIndex(sources) }
            currentDiscovery = scan
            try {
                scan.join()
            } finally {
                currentDiscovery = null
            }
        }
    }

    fun cancelDiscovery() { currentDiscovery?.cancel() }

    suspend fun watchFolders() {
        rootRevision.collectLatest {
            val active = withContext(io) { store.roots() }
            val pending = ConcurrentHashMap.newKeySet<String>()
            callbackFlow {
                val registration = providers.observe(active) { source ->
                    pending.add(source)
                    trySend(Unit)
                }
                awaitClose { registration.close() }
            }.buffer(Channel.CONFLATED).flowOn(io).debounce(650).collect {
                val sources = pending.toSet()
                pending.removeAll(sources)
                if (sources.isNotEmpty()) refresh(sources)
            }
        }
    }

    private suspend fun refreshIndex(sources: Set<String>?) {
        _status.value = DiscoveryStatus(running = true)
        val job = currentCoroutineContext()[Job]
        var completed = false
        try {
            reviewGrants()
            val grants = providers.persistedReads()
            var failed = 0
            if (sources == null) {
                val token = UUID.randomUUID().toString()
                try {
                    providers.privateDocuments { records ->
                        job?.ensureActive()
                        store.saveBatch(emptyList(), records, token)
                    }
                    job?.ensureActive()
                    store.finishScan(PRIVATE_SOURCE, token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed++
                    store.setSourceStatus(PRIVATE_SOURCE, Availability.UNREACHABLE)
                }
                failed += refreshDirect()
            }
            for (root in store.roots()) {
                if (sources != null && root.source !in sources) continue
                job?.ensureActive()
                if (root.uri !in grants) {
                    store.setSourceStatus(root.source, Availability.REVOKED)
                    failed++
                    continue
                }
                val token = UUID.randomUUID().toString()
                try {
                    var batches = 0
                    val currentRoot = providers.root(root.uri)
                    store.saveRoot(currentRoot)
                    providers.walk(currentRoot) { folders, documents ->
                        job?.ensureActive()
                        store.saveBatch(folders, documents, token)
                        if (++batches == 1 || batches % 8 == 0) changed()
                    }
                    job?.ensureActive()
                    store.finishScan(root.source, token)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: IncompleteListing) {
                    // A provider may still be loading. Old records remain valid until a complete walk.
                    failed++
                } catch (e: Exception) {
                    failed++
                    val status = if (e is SecurityException) Availability.REVOKED else Availability.UNREACHABLE
                    store.setSourceStatus(root.source, status)
                }
                changed()
            }
            val message = if (failed > 0) "Some locations could not be refreshed. Check access or reconnect the provider, then try again." else null
            _status.value = DiscoveryStatus(message = message)
            completed = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            _status.value = DiscoveryStatus(message = "The document index could not refresh. Try again.")
            completed = true
        } finally {
            if (!completed) _status.value = DiscoveryStatus(message = "Refresh cancelled. Indexed results are retained.")
            changed()
        }
    }

    private suspend fun refreshDirect(): Int {
        var failed = 0
        var offset = 0
        while (true) {
            val batch = store.directLocations(offset, PAGE_SIZE)
            for (location in batch) {
                currentCoroutineContext().ensureActive()
                try {
                    if (location.availability == Availability.REVOKED) continue
                    val actual = providers.inspect(location.uri, location.origin, verifyHeader = false)
                    store.upsert(actual.copy(location = location.copy(availability = Availability.AVAILABLE)))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    store.updateLocation(location.copy(availability = availability(e)))
                }
            }
            if (batch.size < PAGE_SIZE) return failed
            offset += PAGE_SIZE
        }
    }

    private suspend fun <T> read(block: () -> T): Result<T> = withContext(io) {
        try { Result.success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }

    private fun changed() { revision.update { it + 1 } }

    private fun availability(error: Exception) = when (error) {
        is SecurityException -> Availability.REVOKED
        is FileNotFoundException, is NotPdf -> Availability.MISSING
        else -> Availability.UNREACHABLE
    }
}
