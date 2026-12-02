package com.simplecraft.pdfcraft.documents

import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

internal class DocumentManagement(
    private val store: SqliteDocumentStore,
    private val providers: AndroidDocumentProviders,
    private val files: SafFileOperations,
    private val repository: DocumentRepository,
) {
    private val operation = Mutex()
    private val _operationReport = MutableStateFlow<OperationReport?>(null)
    val operationReport = _operationReport.asStateFlow()
    private val _duplicates = MutableStateFlow(DuplicateReport())
    val duplicates = _duplicates.asStateFlow()

    val collections = repository.watchIndex(store::collections)
    fun annotations(id: String) = repository.watchIndex { store.annotations(id) }
    fun searchFolders(text: String) = repository.watchIndex { store.searchFolders(text) }

    suspend fun favourite(ids: List<String>, value: Boolean) = update { store.setFavourite(validIds(ids), value) }
    suspend fun history(id: String?) = update { store.clearHistory(id) }
    suspend fun hide(ids: List<String>) = update { store.hide(validIds(ids)) }
    suspend fun saveCollection(id: Long?, label: String) = update {
        store.saveCollection(id, metadataLabel(label) ?: throw FileOperationError("Enter a collection name of up to 80 characters."))
    }
    suspend fun deleteCollection(id: Long) = update { store.deleteCollection(id) }
    suspend fun assignCollection(id: Long, ids: List<String>, add: Boolean) =
        update { store.assignCollection(id, validIds(ids), add) }
    suspend fun tag(label: String, ids: List<String>, add: Boolean) = update {
        store.assignTag(metadataLabel(label) ?: throw FileOperationError("Enter a tag of up to 80 characters."), validIds(ids), add)
    }

    suspend fun grantFolder(uri: String, allowWrite: Boolean): IntakeResult {
        var saved = false
        val result = repository.addFolder(uri) {
            if (allowWrite) saved = runCatching { files.persistWrite(uri) }.getOrDefault(false)
        }
        if (result.message != null || !allowWrite) return result
        return if (saved) result
        else IntakeResult(message = "Folder added with read access. The provider did not save edit access.")
    }

    suspend fun removeFolder(id: String) = runOperation {
        repository.maintainIndex {
            val root = store.folder(id)?.takeIf { it.parent.isEmpty() } ?: throw FileOperationError("Select an authorised root folder.")
            files.releaseFolder(root.uri)
            store.removeRoot(id)
            repository.updateIndex(foldersChanged = true)
            "Folder access removed. Its files are intact."
        }
    }

    suspend fun createFolder(parent: String, name: String) = runOperation {
        val source = repository.maintainIndex {
            val directory = store.folder(parent) ?: throw FileOperationError("The folder is no longer in the index.")
            files.createFolder(directory, name)
            directory.source
        }
        repository.refresh(setOf(source))
        "Folder created."
    }

    suspend fun candidates(ids: List<String>): List<DocumentRecord> = withContext(Dispatchers.IO) {
        validIds(ids).mapNotNull(store::find)
    }

    suspend fun sharingUris(ids: List<String>): Pair<List<Uri>, Int> = withContext(Dispatchers.IO) {
        val requested = validIds(ids)
        val uris = requested.mapNotNull { id ->
            for (location in store.alternatives(id).filter { it.availability == Availability.AVAILABLE }) {
                try {
                    providers.inspect(location.uri, location.origin, verifyHeader = true)
                    return@mapNotNull location.uri.toUri()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) { /* Try another authorised reference. */ }
            }
            null
        }
        uris to (requested.size - uris.size)
    }

    suspend fun export(id: String, destination: String): Result<String> = runOperation {
        val location = withContext(Dispatchers.IO) {
            store.alternatives(id).firstOrNull { it.availability == Availability.AVAILABLE }
        } ?: throw FileOperationError("The selected PDF is unavailable.")
        files.export(location.uri, destination)
        "Exported and verified."
    }

    suspend fun runBatch(
        ids: List<String>,
        type: FileOperation,
        destination: String? = null,
        names: Map<String, String> = emptyMap(),
        keepBoth: Boolean = false,
    ) {
        val requested = validIds(ids)
        if (requested.isEmpty()) return
        if (!operation.tryLock()) {
            throw FileOperationError("Another file operation is already running.")
        }
        var report = OperationReport(requested.size, running = true)
        _operationReport.value = report
        val changedSources = linkedSetOf<String>()
        try {
            repository.maintainIndex {
                val target = destination?.let(store::folder)
                for (id in requested) {
                    currentCoroutineContext().ensureActive()
                    val record = store.find(id)
                    try {
                        if (record == null) throw FileOperationError("The file is no longer indexed.")
                        if (type == FileOperation.COPY) {
                            val to = target ?: throw FileOperationError("Choose a destination folder.")
                            val from = availableLocations(id).firstOrNull() ?: throw FileOperationError("This file is unavailable.")
                            providers.inspect(from.uri, from.origin, verifyHeader = true)
                            val output = files.copy(from.uri, record.metadata.name, to, keepBoth)
                            withContext(NonCancellable) {
                                saveOutput(output, to, before = null)
                                changedSources.add(to.source)
                                repository.updateIndex()
                            }
                        } else {
                            // Once the provider begins an irreversible mutation, let it return and record the outcome.
                            withContext(NonCancellable) {
                                val locations = availableLocations(id).filter { files.hasWrite(it.uri) }
                                val from = when (type) {
                                    FileOperation.RENAME, FileOperation.MOVE -> locations.firstOrNull { it.parent.isNotEmpty() }
                                    else -> locations.firstOrNull()
                                } ?: throw FileOperationError("Choose an authorised folder with edit access to manage this PDF.")
                                when (type) {
                                    FileOperation.RENAME -> {
                                        val parent = store.folder(from.parent) ?: throw FileOperationError("Add the containing folder first.")
                                        val name = names[id] ?: throw FileOperationError("Enter a filename.")
                                        val output = files.rename(from.uri, parent, name, keepBoth)
                                        changedSources.add(parent.source)
                                        saveOutput(output, parent, from)
                                    }
                                    FileOperation.MOVE -> {
                                        val parent = store.folder(from.parent) ?: throw FileOperationError("Add the containing folder first.")
                                        val to = target ?: throw FileOperationError("Choose a destination folder.")
                                        val output = files.move(from.uri, parent, to)
                                        changedSources.addAll(listOf(parent.source, to.source))
                                        saveOutput(output, to, from)
                                    }
                                    FileOperation.DELETE -> {
                                        providers.inspect(from.uri, from.origin, verifyHeader = true)
                                        val latest = files.stat(from.uri)
                                        if (latest.name != record.metadata.name ||
                                            (record.metadata.modified != null && latest.modified != record.metadata.modified)) {
                                            throw FileOperationError("The file changed. Refresh and confirm deletion again.")
                                        }
                                        files.delete(from.uri)
                                        store.markDeleted(id)
                                        if (from.source.isNotEmpty()) changedSources.add(from.source)
                                    }
                                    FileOperation.COPY -> Unit
                                }
                                repository.updateIndex()
                            }
                        }
                        report = report.copy(completed = report.completed + 1)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        report = report.copy(issues = report.issues + OperationIssue(
                            record?.metadata?.name ?: "Unavailable PDF", reason(e),
                        ))
                    }
                    report = report.copy(processed = report.processed + 1)
                    _operationReport.value = report
                }
            }
        } catch (e: CancellationException) {
            report = report.copy(cancelled = true)
            throw e
        } finally {
            _operationReport.value = report.copy(running = false)
            operation.unlock()
        }
        if (changedSources.isNotEmpty()) repository.refresh(changedSources)
    }

    private fun availableLocations(id: String) = store.alternatives(id).filter { it.availability == Availability.AVAILABLE }

    private suspend fun saveOutput(raw: String, folder: FolderRecord, before: Location?) {
        try {
            val indexed = providers.inspect(raw, Origin.FOLDER, verifyHeader = false)
            val record = indexed.copy(location = indexed.location.copy(
                grant = Grant.PERSISTED, source = folder.source, parent = folder.id,
            ))
            if (before == null) store.upsert(record) else store.replaceAfterMutation(before, record)
        } catch (e: Exception) {
            throw FileOperationError("The provider completed the change, but PDFcraft could not update the index. Refresh before retrying.")
        }
    }

    suspend fun scanDuplicates() {
        var report = DuplicateReport(running = true)
        _duplicates.value = report
        try {
            withContext(Dispatchers.IO) {
                var after = -1L
                var count = 0
                val matches = mutableListOf<List<DocumentRecord>>()
                while (count < 10_000) {
                    currentCoroutineContext().ensureActive()
                    val sizes = store.duplicateCandidateSizes(after, 64)
                    if (sizes.isEmpty()) break
                    for (size in sizes) {
                        after = size
                        val candidates = store.duplicateCandidates(size, minOf(257, 10_001 - count))
                        if (candidates.size > 256 || count + candidates.size > 10_000) {
                            report = report.copy(limited = true)
                        }
                        val matchingHashes = mutableMapOf<String, MutableList<MutableList<DocumentRecord>>>()
                        for (document in candidates.take(minOf(256, 10_000 - count))) {
                            currentCoroutineContext().ensureActive()
                            count++
                            try {
                                val start = try {
                                    files.stat(document.location.uri)
                                } catch (_: IllegalArgumentException) {
                                    null
                                } catch (_: UnsupportedOperationException) {
                                    null
                                }
                                if (start?.size != null && start.size != size) {
                                    report = report.copy(skipped = report.skipped + 1)
                                    continue
                                }
                                val current = document.copy(metadata = document.metadata.copy(modified = start?.modified, bytes = size))
                                val cached = if (start?.modified != null && start.size == size) store.cachedHash(current) else null
                                val hash = cached ?: files.fingerprint(document.location.uri).let {
                                    if (it.bytes != size) throw FileOperationError("PDF changed during the check.")
                                    if (start?.modified != null && start.size == size) {
                                        val end = files.stat(document.location.uri)
                                        if (end.modified != start.modified || end.size != size) throw FileOperationError("PDF changed during the check.")
                                        store.rememberHash(current, it.sha256)
                                    }
                                    it.sha256
                                }
                                val groups = matchingHashes.getOrPut(hash) { mutableListOf() }
                                val verified = groups.firstOrNull {
                                    files.equalBytes(it.first().location.uri, document.location.uri)
                                }
                                if (verified == null) groups.add(mutableListOf(document)) else verified.add(document)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                report = report.copy(skipped = report.skipped + 1)
                            }
                            if (count % 16 == 0) _duplicates.value = report.copy(examined = count)
                        }
                        for (group in matchingHashes.values.flatten().filter { it.size > 1 }) {
                            if (matches.sumOf { it.size } + group.size <= 500) matches.add(group.toList())
                            else report = report.copy(limited = true)
                        }
                        report = report.copy(examined = count, groups = matches.toList())
                        _duplicates.value = report
                        if (count >= 10_000) break
                    }
                }
            }
        } catch (e: CancellationException) {
            report = report.copy(cancelled = true)
            throw e
        } catch (_: Exception) {
            report = report.copy(skipped = report.skipped + 1)
        } finally {
            _duplicates.value = report.copy(running = false)
        }
    }

    private suspend fun update(block: () -> Unit): Result<String> = runOperation {
        withContext(Dispatchers.IO) { block() }
        repository.updateIndex()
        "Updated."
    }

    private suspend fun runOperation(block: suspend () -> String): Result<String> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(FileOperationError(reason(e)))
    }

    private fun reason(error: Exception): String = when (error) {
        is FileOperationError -> error.message.orEmpty()
        is SecurityException -> "Access was refused or revoked."
        is FileNotFoundException -> "The file or storage provider is unavailable."
        is android.database.sqlite.SQLiteConstraintException -> "That name already exists or the record is unavailable."
        is java.io.IOException -> "The provider could not read or write the file. Check storage space and reconnect the location."
        else -> "The operation could not finish. Refresh and try again."
    }

    private fun validIds(ids: List<String>) = ids.distinct().take(MAX_BATCH)
        .filter { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
}
