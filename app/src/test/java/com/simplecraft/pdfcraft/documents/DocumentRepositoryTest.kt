package com.simplecraft.pdfcraft.documents

import java.io.FileNotFoundException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DocumentRepositoryTest {
    @Test fun metadataHandlesMissingFieldsAndUntrustedNames() {
        assertEquals("Q4 Report.pdf", safeName("/private/path/Q4 \u202eReport.pdf\n", "PDF document"))
        assertEquals(256, safeName("a".repeat(300), "fallback").length)
        assertEquals("PDF document", safeName(null, "PDF document"))
        assertEquals(PDF_MIME, normalizedMime(" Application/PDF; charset=UTF-8 "))
        assertTrue(pdfMetadata(Metadata("new.PDF", "application/octet-stream", null, null)))
        assertTrue(pdfMetadata(Metadata("untitled", PDF_MIME, null, null)))
        assertFalse(pdfMetadata(Metadata("folder.pdf", DIRECTORY_MIME, null, null)))
        assertFalse(pdfMetadata(Metadata("image.jpg", null, null, null)))
    }

    @Test fun headerAndIncomingChecksRejectIncorrectInputs() {
        val valid = " \n%PDF-1.7".toByteArray()
        assertTrue(pdfSignature(valid, valid.size))
        assertFalse(pdfSignature(valid, 3))
        assertFalse(pdfSignature("%PDX-1.0".toByteArray(), 8))
        val beyondPrefix = ("-".repeat(1024) + "%PDF-1.7").toByteArray()
        assertFalse(pdfSignature(beyondPrefix, beyondPrefix.size))
        assertTrue(acceptedIncomingType("android.intent.action.VIEW", PDF_MIME))
        assertTrue(acceptedIncomingType("android.intent.action.SEND", PDF_MIME))
        assertFalse(acceptedIncomingType("android.intent.action.SEND_MULTIPLE", PDF_MIME))
        assertFalse(acceptedIncomingType("android.intent.action.VIEW", "image/png"))
        assertTrue(safeContentReference("content", "10@provider.name", 100, false))
        assertFalse(safeContentReference("file", "provider", 100, false))
        assertFalse(safeContentReference("content", "provider", MAX_URI + 1, false))
        assertFalse(safeContentReference("content", "provider", 100, true))
    }

    @Test fun stableIdentityAndSearchPatternsRespectProviderAndLiteralBoundaries() {
        assertEquals(stableKey("abc", "123"), stableKey("abc", "123"))
        assertNotEquals(stableKey("abc", "123"), stableKey("abc", "124"))
        assertNotEquals(stableKey("ab", "c"), stableKey("a", "bc"))
        assertEquals("%q4\\_2026\\%%", searchPattern(" Q4_2026% "))
    }

    @Test fun duplicatesKeepOneRecordAndRecentsSurviveARepositoryRestart() = runBlocking {
        val store = MemoryStore()
        val provider = FakeProviders()
        val original = document("agreement")
        provider.records[original.location.uri] = original
        var now = 100L
        val first = DocumentRepository(store, provider, clock = { now })
        val id = first.import(listOf(original.location.uri, original.location.uri), Origin.PICKER, true).documentId
        assertEquals(original.id, id)
        assertEquals(1, provider.inspections)
        assertEquals(1, first.documents(DocumentQuery()).first().getOrThrow().total)
        assertEquals(Grant.PERSISTED, store.find(original.id)?.location?.grant)

        now = 200L
        val restarted = DocumentRepository(store, provider, clock = { now })
        assertEquals(100L, restarted.details(original.id).first().getOrThrow()?.lastOpened)
        restarted.open(original.id)
        val recent = restarted.page(DocumentQuery(mode = ViewMode.RECENT)).getOrThrow().records.single()
        assertEquals(200L, recent.lastOpened)
    }

    @Test fun sharedImportsRequireActualReadAndHealthChecksMarkRevocation() = runBlocking {
        val store = MemoryStore()
        val provider = FakeProviders()
        val document = document("shared")
        provider.records[document.location.uri] = document
        val repository = DocumentRepository(store, provider)
        assertNull(repository.import(listOf(document.location.uri), Origin.SHARED, false).documentId)
        assertEquals(0, provider.inspections)
        provider.transient.add(document.location.uri)
        assertEquals(document.id, repository.import(listOf(document.location.uri), Origin.SHARED, false).documentId)
        provider.transient.clear()
        repository.reviewGrants()
        assertEquals(Availability.REVOKED, store.find(document.id)?.location?.availability)
    }

    @Test fun anIncompleteWalkCannotPruneOlderRecordsButACompleteEmptyWalkCan() = runBlocking {
        val store = MemoryStore()
        val provider = FakeProviders()
        val folder = provider.tree
        val previous = document("previous", folder.id)
        val current = document("new", folder.id)
        store.saveRoot(folder)
        provider.grants.add(folder.uri)
        store.saveBatch(emptyList(), listOf(previous), "old")
        provider.scan = { emit ->
            emit(emptyList(), listOf(current))
            throw IncompleteListing()
        }
        val repository = DocumentRepository(store, provider)
        repository.refresh(setOf(folder.id))
        assertEquals(0, store.completedScans)
        assertEquals(setOf(previous.id, current.id), store.records.keys)
        assertNotNull(repository.status.value.message)

        provider.scan = {}
        repository.refresh(setOf(folder.id))
        assertEquals(1, store.completedScans)
        assertTrue(store.records.isEmpty())
    }

    @Test fun cancellingDiscoveryRetainsCompletedBatchesAndSkipsDeletion() = runBlocking {
        val store = MemoryStore()
        val provider = FakeProviders()
        val folder = provider.tree
        val started = CompletableDeferred<Unit>()
        store.saveRoot(folder)
        provider.grants.add(folder.uri)
        provider.scan = { emit ->
            emit(emptyList(), listOf(document("cached", folder.id)))
            started.complete(Unit)
            awaitCancellation()
        }
        val repository = DocumentRepository(store, provider)
        val scan = launch { repository.refresh(setOf(folder.id)) }
        started.await()
        repository.cancelDiscovery()
        scan.join()
        assertFalse(repository.status.value.running)
        assertEquals(0, store.completedScans)
        assertEquals(1, store.records.size)
    }

    @Test fun revokedFolderIsNotQueriedAndUnavailablePdfDoesNotUpdateRecents() = runBlocking {
        val store = MemoryStore()
        val provider = FakeProviders()
        val folder = provider.tree
        store.saveRoot(folder)
        val cached = document("cached", folder.id)
        store.saveBatch(emptyList(), listOf(cached), "old")
        provider.scan = { error("Revoked folders must never be walked") }

        val repository = DocumentRepository(store, provider)
        repository.refresh(setOf(folder.id))
        assertEquals(Availability.REVOKED, store.find(cached.id)?.location?.availability)
        val result = repository.open(cached.id)
        assertNotNull(result.message)
        assertNull(store.find(cached.id)?.lastOpened)
    }

    private class FakeProviders : DocumentProviders {
        val tree = FolderRecord("tree", "content://provider/tree/root", "Reports", "tree", "")
        val grants = hashSetOf<String>()
        val transient = hashSetOf<String>()
        val records = hashMapOf<String, DocumentRecord>()
        var inspections = 0
        var scan: suspend ((List<FolderRecord>, List<DocumentRecord>) -> Unit) -> Unit = {}

        override fun persistedReads() = grants.toSet()
        override fun persistRead(uri: String): Boolean = grants.add(uri) || uri in grants
        override fun hasRead(uri: String): Boolean = uri in grants || uri in transient
        override suspend fun inspect(uri: String, origin: Origin, verifyHeader: Boolean): DocumentRecord {
            inspections++
            return records[uri] ?: throw FileNotFoundException()
        }
        override suspend fun root(uri: String) = tree
        override suspend fun walk(root: FolderRecord, emit: (List<FolderRecord>, List<DocumentRecord>) -> Unit) = scan(emit)
        override suspend fun privateDocuments(emit: (List<DocumentRecord>) -> Unit) = Unit
        override fun observe(roots: List<FolderRecord>, changed: (String) -> Unit) = AutoCloseable {}
    }

    private class MemoryStore : DocumentStore {
        val records = linkedMapOf<String, DocumentRecord>()
        private val dirs = linkedMapOf<String, FolderRecord>()
        private val tokens = hashMapOf<String, String>()
        var completedScans = 0
        override fun roots() = dirs.values.filter { it.parent == "" }
        override fun folder(id: String) = dirs[id]
        override fun folders(parent: String, limit: Int, offset: Int): DirectoryPage {
            val all = dirs.values.filter { it.parent == parent }
            return DirectoryPage(all.drop(offset).take(limit), all.size)
        }
        override fun saveRoot(folder: FolderRecord) { dirs[folder.id] = folder }
        override fun saveBatch(folders: List<FolderRecord>, documents: List<DocumentRecord>, token: String) {
            folders.forEach(::saveRoot)
            documents.forEach { tokens[it.id] = token; upsert(it) }
        }
        override fun finishScan(source: String, token: String) {
            completedScans++
            records.entries.removeAll { it.value.location.source == source && tokens[it.key] != token }
        }
        override fun setSourceStatus(source: String, status: Availability) {
            records.values.toList().filter { it.location.source == source }.forEach { updateLocation(it.location.copy(availability = status)) }
            dirs[source]?.let { dirs[source] = it.copy(availability = status) }
        }
        override fun upsert(document: DocumentRecord, opened: Long?) {
            records[document.id] = document.copy(lastOpened = opened ?: records[document.id]?.lastOpened)
        }
        override fun updateLocation(location: Location) {
            records[location.id]?.let { records[location.id] = it.copy(location = location) }
        }
        override fun find(id: String): DocumentRecord? = records[id]
        override fun alternatives(id: String) = listOfNotNull(records[id]?.location)
        override fun directLocations(offset: Int, limit: Int) = records.values.map { it.location }
            .filter { it.source.isEmpty() }.drop(offset).take(limit)
        override fun query(query: DocumentQuery): DocumentPage {
            val all = if (query.mode == ViewMode.RECENT) records.values.filter { it.lastOpened != null } else records.values.toList()
            return DocumentPage(all.drop(query.offset).take(query.limit), all.size)
        }
    }

    private companion object {
        fun document(name: String, source: String = "") = DocumentRecord(
            Location(stableKey(name), "content://provider/document/$name", "Fake provider",
                if (source.isEmpty()) Origin.PICKER else Origin.FOLDER,
                if (source.isEmpty()) Grant.TEMPORARY else Grant.PERSISTED, source = source),
            Metadata("$name.pdf", PDF_MIME, null, null),
        )
    }
}
