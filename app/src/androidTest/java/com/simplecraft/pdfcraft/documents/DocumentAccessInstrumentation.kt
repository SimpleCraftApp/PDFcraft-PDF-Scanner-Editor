package com.simplecraft.pdfcraft.documents

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import androidx.core.content.FileProvider
import com.simplecraft.pdfcraft.reader.ReaderDeviceChecks
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID

/**
 * Runs without an additional testing dependency. Its fixtures are confined to the test database
 * and a uniquely named directory under the target application's private document storage.
 */
class DocumentAccessInstrumentation : Instrumentation() {
    private var arguments = Bundle()

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        if (arguments != null) this.arguments = arguments
        start()
    }

    override fun onStart() {
        val results = Bundle()
        val code = try {
            when (arguments.getString("suite")) {
                "security" -> {
                    val evidence = runBlocking { com.simplecraft.pdfcraft.structural.verifySecurity(targetContext, context) }
                    results.putString("stream", "SECURITY " + evidence)
                }
                "content" -> {
                    val evidence = runBlocking {
                        com.simplecraft.pdfcraft.structural.verifyContent(targetContext, context, arguments.getString("retain") == "yes")
                    }
                    results.putString("stream", "\nPDFCRAFT_CONTENT $evidence\n")
                }
                "ocr" -> {
                    val evidence = runBlocking {
                        com.simplecraft.pdfcraft.ocr.verifyOcr(targetContext, context, arguments.getString("retain") == "yes")
                    }
                    results.putString("stream", "\nOCR checks passed. " + evidence + "\n")
                }
                "editing" -> {
                    val evidence = runBlocking {
                        com.simplecraft.pdfcraft.structural.verifyEditing(targetContext, context, arguments.getString("retain") == "yes")
                    }
                    results.putString("stream", "\nEditing checks passed. " + evidence + "\n")
                }
                "scanner" -> {
                    val evidence = runBlocking { com.simplecraft.pdfcraft.scanner.verifyScanner(targetContext) }
                    results.putString("stream", "\nScanner checks passed. $evidence\n")
                }
                "scanner-corpus" -> {
                    val evidence = runBlocking { com.simplecraft.pdfcraft.scanner.evaluateScannerCorpus(targetContext) }
                    results.putString("stream", "\nPDFCRAFT_SCANNER_CORPUS $evidence\n")
                }
                "organiser" -> {
                    val evidence = runBlocking { com.simplecraft.pdfcraft.structural.verifyOrganiser(targetContext) }
                    results.putString("stream", "\nPage organiser checks passed. $evidence\n")
                }
                "structural" -> {
                    runBlocking { com.simplecraft.pdfcraft.structural.verifyManipulation(targetContext) }
                    results.putString("stream", "\nStructural manipulation checks passed.\n")
                }
                "compression" -> {
                    val evidence = runBlocking { com.simplecraft.pdfcraft.structural.verifyCompression(targetContext) }
                    results.putString("stream", "\nCompression checks passed. $evidence\n")
                }
                "conversion" -> {
                    val evidence = runBlocking { com.simplecraft.pdfcraft.conversion.verifyConversion(targetContext, context) }
                    results.putString("stream", "\nConversion checks passed. $evidence\n")
                }
                "office" -> {
                    val evidence = runBlocking {
                        com.simplecraft.pdfcraft.conversion.verifyOffice(targetContext, context, arguments.getString("retain") == "yes")
                    }
                    results.putString("stream", "\nOffice conversion checks passed. $evidence\n")
                }
                "reader-benchmark" -> {
                    val evidence = runBlocking { ReaderDeviceChecks(targetContext).benchmark(arguments) }
                    results.putString("stream", "\nPDFCRAFT_LAB_JSON $evidence\n")
                }
                "reader" -> {
                    runBlocking { ReaderDeviceChecks(targetContext).verify() }
                    results.putString("stream", "\nReader checks passed.\n")
                }
                else -> {
                    checkDatabase()
                    checkManagementMigration()
                    checkIncomingAndPrivateProvider()
                    results.putString("stream", "\nDocument access and management checks passed.\n")
                }
            }
            Activity.RESULT_OK
        } catch (failure: Throwable) {
            val phase = (failure as? com.simplecraft.pdfcraft.structural.StructuralException)?.error
            results.putString("stream", "\nPDFcraft instrumentation failed${phase?.let { " ($it)" } ?: ""}: ${failure.stackTraceToString()}\n")
            Activity.RESULT_CANCELED
        }
        finish(code, results)
    }

    private fun checkManagementMigration() {
        val dbName = "migration-${UUID.randomUUID()}.db"
        val path = File(targetContext.noBackupFilesDir, dbName)
        val id = stableKey("legacy")
        try {
            SQLiteDatabase.openOrCreateDatabase(path, null).use { db ->
                db.execSQL("CREATE TABLE documents(id TEXT PRIMARY KEY, name TEXT, search_name TEXT, mime TEXT, bytes INTEGER, modified INTEGER, opened INTEGER, favourite INTEGER)")
                db.execSQL("CREATE TABLE locations(doc TEXT REFERENCES documents(id) ON DELETE CASCADE, uri TEXT, provider TEXT, origin TEXT, grant_kind TEXT, availability TEXT, source TEXT, parent TEXT, seen TEXT, PRIMARY KEY(doc,source,uri))")
                db.execSQL("CREATE TABLE folders(id TEXT PRIMARY KEY, uri TEXT, name TEXT, source TEXT, parent TEXT, availability TEXT, seen TEXT)")
                db.execSQL("INSERT INTO documents VALUES (?, 'Straße.pdf', 'straße.pdf', 'application/pdf', 100, 20, 30, 1)", arrayOf(id))
                db.execSQL("INSERT INTO locations VALUES (?, 'content://fixture/document/legacy', null, 'PICKER', 'PERSISTED', 'AVAILABLE', '', '', '')", arrayOf(id))
                db.version = 1
            }
            SqliteDocumentStore(targetContext, dbName).use { store ->
                val migrated = store.query(DocumentQuery(search = "STRASSE", mode = ViewMode.FAVOURITES)).records.single()
                check(migrated.id == id && migrated.lastOpened == 30L && migrated.dateAdded == null)
                store.saveCollection(null, "Work")
                val collection = store.collections().single()
                store.assignCollection(collection.id, listOf(id), true)
                store.assignTag("Résumé", listOf(id), true)
                check(store.query(DocumentQuery(search = "re\u0301sume\u0301")).total == 1)
                check(store.query(DocumentQuery(search = "WORK", filter = DocumentFilter(minimumBytes = 100))).total == 1)
                check(store.query(DocumentQuery(filter = DocumentFilter(minimumBytes = 101))).total == 0)
                check(store.query(DocumentQuery(mode = ViewMode.COLLECTION, collection = collection.id)).knownBytes == 100L)
                store.rememberHash(migrated, "first")
                check(store.cachedHash(migrated) == "first")
                check(store.cachedHash(migrated.copy(metadata = migrated.metadata.copy(modified = 21))) == null)
                val replacement = record("renamed", "Renamed.pdf", 100, 22)
                store.replaceAfterMutation(migrated.location, replacement)
                check(store.find(id) == null)
                check(store.find(replacement.id)?.favourite == true)
                check(store.annotations(replacement.id).tags == listOf("Résumé"))
                store.deleteCollection(collection.id)
                check(store.find(replacement.id) != null)
                check(store.annotations(replacement.id).collections.isEmpty())
                store.clearHistory(null)
                check(store.query(DocumentQuery(mode = ViewMode.RECENT)).total == 0)
                store.assignTag("Résumé", listOf(replacement.id), false)
                check(store.annotations(replacement.id).tags.isEmpty())
                store.setFavourite(listOf(replacement.id), false)
                check(store.query(DocumentQuery(mode = ViewMode.FAVOURITES)).total == 0)
                check(store.addBookmark(replacement.id, 0, 0f, "Opening", 42L))
                check(store.query(DocumentQuery(mode = ViewMode.BOOKMARKS)).records.single().id == replacement.id)
                check(store.query(DocumentQuery(mode = ViewMode.FAVOURITES)).total == 0)
                store.deleteBookmarks(replacement.id, setOf(store.bookmarks(replacement.id).single().id))
                check(store.query(DocumentQuery(mode = ViewMode.BOOKMARKS)).total == 0)
            }
        } finally {
            SQLiteDatabase.deleteDatabase(path)
        }
    }

    private fun checkDatabase() {
        val dbName = "instrumentation-${UUID.randomUUID()}.db"
        try {
            val first = record("alpha", "Q4_2026%.pdf", 64, 22)
            val second = record("beta", "Other.pdf", 12, 90)
            val folder = FolderRecord("source", "content://fixture/tree/root", "Fixtures", "source", "")
            val alias = first.copy(location = first.location.copy(
                uri = "content://fixture/tree/root/document/alpha",
                origin = Origin.FOLDER, grant = Grant.PERSISTED, source = folder.source, parent = folder.id,
            ))
            SqliteDocumentStore(targetContext, dbName).use { store ->
                store.saveRoot(folder)
                store.upsert(first, opened = 41L)
                store.upsert(second)
                store.saveBatch(emptyList(), listOf(alias), "walk1")
                store.finishScan(folder.source, "walk1")
                check(store.query(DocumentQuery()).total == 2)
                check(store.alternatives(first.id).size == 2)
                check(store.query(DocumentQuery(mode = ViewMode.FOLDER, folder = folder.id)).records.single().id == first.id)
                check(store.query(DocumentQuery(search = "_2026%")).records.single().id == first.id)
                check(store.query(DocumentQuery(order = DocumentOrder.MODIFIED, descending = true)).records.first().id == second.id)
                check(store.query(DocumentQuery(order = DocumentOrder.SIZE, descending = true)).records.first().id == first.id)
                check(store.query(DocumentQuery(limit = 1, offset = 1)).records.size == 1)
            }
            SqliteDocumentStore(targetContext, dbName).use { reopened ->
                check(reopened.query(DocumentQuery(mode = ViewMode.RECENT)).records.single().lastOpened == 41L)
                reopened.finishScan(folder.source, "walk2")
                check(reopened.query(DocumentQuery(mode = ViewMode.FOLDER, folder = folder.id)).total == 0)
                check(reopened.find(first.id)?.location?.availability == Availability.AVAILABLE)
            }
        } finally {
            SQLiteDatabase.deleteDatabase(File(targetContext.noBackupFilesDir, dbName))
        }
    }

    private fun checkIncomingAndPrivateProvider() = runBlocking {
        val directory = File(targetContext.filesDir, "documents/instrumentation-${UUID.randomUUID()}")
        check(directory.mkdirs())
        val testFile = File(directory, "fixture.pdf")
        val invalid = File(directory, "invalid.pdf")
        try {
            testFile.writeText("%PDF-1.7\n% Instrumentation header fixture")
            invalid.writeText("A PDF filename alone is insufficient")
            val authority = "${targetContext.packageName}.documents"
            val uri = FileProvider.getUriForFile(targetContext, authority, testFile)
            val invalidUri = FileProvider.getUriForFile(targetContext, authority, invalid)
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, PDF_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            check(incomingPdf(view) == uri.toString())
            val share = Intent(Intent.ACTION_SEND).setType(PDF_MIME).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            check(incomingPdf(share) == uri.toString())
            check(incomingPdf(Intent(Intent.ACTION_VIEW).setDataAndType(uri, PDF_MIME)) == null)
            check(incomingPdf(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///test.pdf"), PDF_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) == null)
            check(incomingPdf(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) == null)
            val provider = AndroidDocumentProviders(targetContext)
            check(provider.inspect(uri.toString(), Origin.PRIVATE, verifyHeader = true).metadata.name == "fixture.pdf")
            check(runCatching { provider.inspect(invalidUri.toString(), Origin.PRIVATE, verifyHeader = true) }.exceptionOrNull() is NotPdf)
            check(runCatching { provider.inspect(uri.toString(), Origin.SHARED, verifyHeader = true) }.exceptionOrNull() is SecurityException)
        } finally {
            check(!testFile.exists() || testFile.delete())
            check(!invalid.exists() || invalid.delete())
            check(directory.delete())
        }
    }

    private fun record(id: String, name: String, bytes: Long, modified: Long) = DocumentRecord(
        Location(stableKey(id), "content://fixture/document/$id", "Test provider", Origin.PICKER, Grant.PERSISTED),
        Metadata(name, PDF_MIME, bytes, modified),
    )
}
