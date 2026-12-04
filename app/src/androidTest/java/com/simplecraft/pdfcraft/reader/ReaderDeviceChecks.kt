package com.simplecraft.pdfcraft.reader

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument as AndroidPdfDocument
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Debug
import android.os.OperationCanceledException
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.os.ext.SdkExtensions
import android.system.Os
import android.system.OsConstants
import androidx.core.content.FileProvider
import com.simplecraft.pdfcraft.documents.AndroidDocumentProviders
import com.simplecraft.pdfcraft.documents.DocumentRepository
import com.simplecraft.pdfcraft.documents.DocumentRecord
import com.simplecraft.pdfcraft.documents.Grant
import com.simplecraft.pdfcraft.documents.Location
import com.simplecraft.pdfcraft.documents.Metadata
import com.simplecraft.pdfcraft.documents.Origin
import com.simplecraft.pdfcraft.documents.SqliteDocumentStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.ceil

internal class ReaderDeviceChecks(private val context: Context) {
    private val providers = AndroidDocumentProviders(context)
    private val engine = IsolatedPdfEngine(context)

    suspend fun verify() {
        val privateDir = File(context.filesDir, "documents").apply { mkdirs() }
        val file = File.createTempFile("reader-check-", ".pdf", privateDir)
        try {
            writeFixture(file)
            val bytes = file.readBytes()
            verifySources(file, bytes)
            repeat(3) { verifyEngine(file) }
            PdfSourceLease(descriptor(file)).use { source ->
                check(file.setLastModified(file.lastModified() - 5_000))
                val changed = runCatching { source.checkAccess() }.exceptionOrNull()
                check((changed as? PdfException)?.failure == PdfFailure.SOURCE_CHANGED)
            }
            verifyReaderSession(file)
            verifyReadingMigration()
            verifyBookmarks()
            check(file.readBytes().contentEquals(bytes))
        } finally { file.delete() }
    }

    private fun writeFixture(file: File) {
        val doc = AndroidPdfDocument()
        try {
            for ((index, shape) in listOf(512 to 512, 640 to 480).withIndex()) {
                val page = doc.startPage(AndroidPdfDocument.PageInfo.Builder(shape.first, shape.second, index + 1).create())
                val paint = Paint().apply { color = if (index == 0) Color.RED else Color.BLUE }
                page.canvas.drawRect(120f, 120f, 360f, 360f, paint)
                page.canvas.drawText("Reader anchor café", 32f, 54f, Paint().apply { textSize = 20f })
                doc.finishPage(page)
            }
            file.outputStream().use(doc::writeTo)
        } finally { doc.close() }
    }

    private fun verifySources(file: File, bytes: ByteArray) {
        val sources = PdfSources(context, providers)
        AssetFileDescriptor(descriptor(file), 0, bytes.size.toLong()).use { asset ->
            val original = asset.fileDescriptor
            sources.acquire(asset, CancellationSignal()) { _, _ -> error("Seekable source was copied") }.use { duplicate ->
                check(duplicate.statSize == bytes.size.toLong() && original.valid())
            }
            check(original.valid())
        }

        fun withPipe(check: (AssetFileDescriptor) -> Unit) {
            val (read, write) = ParcelFileDescriptor.createPipe()
            val writer = thread {
                // Failed acquisition cancels a test read while its small writer may still be active.
                runCatching { ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(bytes) } }
            }
            try { AssetFileDescriptor(read, 0, AssetFileDescriptor.UNKNOWN_LENGTH).use(check) }
            finally { writer.join(5_000); check(!writer.isAlive) }
        }

        val staging = File(context.cacheDir, "pdf-render-source")
        withPipe { asset ->
            var prepared = false
            val owned = sources.acquire(asset, CancellationSignal()) { _, _ -> prepared = true }
            check(prepared && staging.listFiles().orEmpty().none { it.name.endsWith(".part") })
            ParcelFileDescriptor.AutoCloseInputStream(owned).use { check(it.readBytes().contentEquals(bytes)) }
        }
        withPipe { asset ->
            val limited = PdfSources(context, providers, StagingBudget(16, 0))
            val failure = runCatching { limited.acquire(asset, CancellationSignal()) { _, _ -> } }.exceptionOrNull()
            check((failure as? PdfException)?.failure == PdfFailure.SOURCE_LIMIT)
        }
        withPipe { asset ->
            val signal = CancellationSignal()
            val failure = runCatching { sources.acquire(asset, signal) { _, _ -> signal.cancel() } }.exceptionOrNull()
            check(failure is OperationCanceledException)
        }
        check(staging.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    private suspend fun verifyEngine(file: File) {
        var authorised = true
        PdfSourceLease(descriptor(file)) { authorised }.use { source ->
            val document = engine.open(source, null)
            lateinit var bitmap: Bitmap
            try {
                check(document.pageCount == 2 && document.capabilities.path == currentPlatformPath())
                check(document.geometry(1) == PageGeometry(640, 480))
                val text = document.textAccess
                if (document.capabilities.textInteraction) {
                    checkNotNull(text)
                    val geometry = document.geometry(0)
                    val extracted = text.textChunk(0, 0)
                    val start = extracted.text.indexOf("Reader")
                    check(start >= 0 && !extracted.partial)
                    val hit = text.find(0, TextQuery("Reader", matchCase = true), geometry).matches.single()
                    check(hit.boxes.isNotEmpty() && hit.boxes.all { it.valid(geometry) })
                    val exact = checkNotNull(text.select(0, PdfBoundary(index = start),
                        PdfBoundary(index = start + "Reader".length), geometry))
                    check(exact.text == "Reader" && exact.boxes.all { it.valid(geometry) })
                    check(text.links(0, geometry).isEmpty())
                } else check(text == null)
                val invalid = runCatching { document.geometry(2) }.exceptionOrNull()
                check((invalid as? PdfException)?.failure == PdfFailure.INVALID_PAGE)
                bitmap = document.render(0, RenderRegion.fit(document.geometry(0), 1024, 1024))
                val region = RenderRegion.tile(document.geometry(0), 1024, 1, 1)
                val tile = document.render(0, region)
                try {
                    check(bitmap.getPixel(32, 32) == Color.WHITE && bitmap.getPixel(300, 300) == Color.RED)
                    check(tile.getPixel(32, 32) == bitmap.getPixel(544, 544))
                    check(tile.getPixel(500, 500) == bitmap.getPixel(1012, 1012))
                } finally { tile.recycle() }
            } finally { document.close() }
            try {
                check(bitmap.getPixel(300, 300) == Color.RED)
                check(document.disconnected.isCompleted && source.descriptor.fileDescriptor.valid())
                val closed = runCatching { document.geometry(0) }.exceptionOrNull()
                check((closed as? PdfException)?.failure == PdfFailure.WORKER_FAILED)
            } finally { bitmap.recycle() }
            authorised = false
            val revoked = runCatching { engine.open(source, null) }.exceptionOrNull()
            check((revoked as? PdfException)?.failure == PdfFailure.ACCESS_REVOKED)
        }
        PdfSourceLease(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_WRITE)).use { source ->
            val rejected = runCatching { engine.open(source, null) }.exceptionOrNull()
            check((rejected as? PdfException)?.failure == PdfFailure.ACCESS_REVOKED)
        }
    }

    private suspend fun verifyReaderSession(file: File) = withContext(Dispatchers.Main) {
        val database = "reader-check-${UUID.randomUUID()}.db"
        val lifetime = SupervisorJob()
        try {
            SqliteDocumentStore(context, database).use { store ->
                val repository = DocumentRepository(store, providers)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.documents", file)
                val id = checkNotNull(repository.import(listOf(uri.toString()), Origin.PRIVATE, false,
                    recordOpen = false).documentId)
                val reader = ReaderSession(context, repository, PdfSources(context, providers),
                    CoroutineScope(lifetime + Dispatchers.Main.immediate))
                try {
                    reader.foreground(true)
                    reader.show(id, 0)
                    withTimeout(45_000) {
                        reader.state.filterIsInstance<ReaderState.Ready>().first()
                        reader.request(ViewportDemand(0, previewEdge = 768))
                        reader.rasters.first { 0 in it.previews }
                        val tile = RenderRegion.tile(PageGeometry(640, 480), 1024, 0, 0)
                        reader.request(ViewportDemand(1, thumbnails = listOf(0)))
                        reader.request(ViewportDemand(0))
                        reader.request(ViewportDemand(1, previewEdge = 768, tiles = listOf(tile), thumbnails = listOf(1)))
                        val shown = reader.rasters.first { 1 in it.previews && tile in it.tiles && 1 in it.thumbnails }
                        val bitmap = checkNotNull(shown.previews[1])
                        check(bitmap.getPixel(200, 200) == Color.BLUE && 0 !in shown.previews)
                        reader.request(ViewportDemand(1, previewEdge = 768))
                        reader.rasters.first { it.thumbnails.isEmpty() }
                        val saved = ReadingPosition(1, .25f, ReadingMode.VERTICAL, PageFit.WIDTH)
                        reader.readingPosition(saved)
                        reader.rasters.first { 1 in it.previews }
                        reader.trimMemory()
                        check(!bitmap.isRecycled)
                        reader.hide()
                        reader.state.first { it == ReaderState.Closed }
                        while (repository.readingPosition(id) != saved) kotlinx.coroutines.delay(20)
                        reader.show(id, 0)
                        val restored = reader.state.filterIsInstance<ReaderState.Ready>().first()
                        check(restored.position == saved)
                        reader.hide()
                        reader.state.first { it == ReaderState.Closed }
                        store.clearHistory(id)
                        check(repository.readingPosition(id) == null)
                    }
                } finally { lifetime.cancelAndJoin() }
            }
        } finally { context.deleteDatabase(database) }
        Unit
    }

    private fun verifyReadingMigration() {
        val db = "reader-migration-${UUID.randomUUID()}.db"
        try {
            SqliteDocumentStore(context, db).use { store ->
                val old = store.writableDatabase
                old.execSQL("INSERT INTO documents (id, name, search_name, mime, opened, favourite) VALUES ('fixture', 'Test.pdf', 'test.pdf', 'application/pdf', 10, 1)")
                old.execSQL("DROP TABLE reading_positions")
                old.execSQL("DROP TABLE reading_bookmarks")
                old.version = 2
            }
            SqliteDocumentStore(context, db).use { store ->
                val position = ReadingPosition(7, .375f, ReadingMode.HORIZONTAL, PageFit.WIDTH)
                store.saveReadingPosition("fixture", position, 100)
                check(store.readingPosition("fixture") == position)
                store.saveReadingPosition("fixture", ReadingPosition(0), 50)
                check(store.readingPosition("fixture") == position)
                store.clearHistory(null)
                check(store.readingPosition("fixture") == null)
            }
        } finally { context.deleteDatabase(db) }
    }

    private fun verifyBookmarks() {
        val db = "bookmark-migration-${UUID.randomUUID()}.db"
        try {
            SqliteDocumentStore(context, db).use { store ->
                val old = store.writableDatabase
                old.execSQL("INSERT INTO documents (id, name, search_name, mime, opened, favourite) VALUES ('fixture', 'Test.pdf', 'test.pdf', 'application/pdf', 10, 1)")
                old.execSQL("DROP TABLE reading_bookmarks")
                old.version = 3
            }
            SqliteDocumentStore(context, db).use { store ->
                check(store.addBookmark("fixture", 7, .375f, "Reference", 100))
                check(!store.addBookmark("fixture", 7, 0f, "Duplicate", 101))
                val bookmark = store.bookmarks("fixture").single()
                check(bookmark.page == 7 && bookmark.fraction == .375f)
                store.clearHistory(null)
                check(store.bookmarks("fixture").single() == bookmark)
                store.nameBookmark("fixture", bookmark.id, "New label")
                check(store.bookmarks("fixture").single().label == "New label")
                val before = Location("fixture", "content://fixtures/old", "fixtures", Origin.PRIVATE, Grant.PRIVATE)
                val after = before.copy(id = "renamed", uri = "content://fixtures/new")
                store.replaceAfterMutation(before, DocumentRecord(after, Metadata("Renamed.pdf", "application/pdf", 500, 20)))
                check(store.bookmarks("fixture").isEmpty())
                val moved = store.bookmarks(after.id).single()
                check(moved.page == bookmark.page && moved.fraction == bookmark.fraction && moved.label == "New label")
                store.deleteBookmarks(after.id, setOf(moved.id))
                check(store.bookmarks(after.id).isEmpty())
            }
        } finally { context.deleteDatabase(db) }
    }

    suspend fun benchmark(args: Bundle): JSONObject {
        val fixtures = args.getString("fixture", "").split(',')
        check(fixtures.isNotEmpty() && fixtures.all { it in knownFixtures })
        val input = File(context.filesDir, "reader-test-corpus")
        val output = File(context.filesDir, "reader-test-results").apply { mkdirs() }
        val n = if (args.getString("quick") == "true") 5 else 25
        val capture = args.getString("capture") == "true"
        val advanced = args.getString("advanced-text") == "true"
        val results = JSONObject()
        for (name in fixtures) {
            val file = File(input, "$name.pdf")
            check(file.isFile)
            results.put(name, measureFixture(name, file, n, output.takeIf { capture }, advanced))
        }
        return JSONObject().put("engine", currentPlatformPath().name).put("sdk", Build.VERSION.SDK_INT)
            .put("build_fingerprint", Build.FINGERPRINT).put("abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("s_extension", if (Build.VERSION.SDK_INT >= 30) SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) else 0)
            .put("page_size_bytes", Os.sysconf(OsConstants._SC_PAGESIZE)).put("fixtures", results)
    }

    private suspend fun measureFixture(name: String, file: File, n: Int, capture: File?, advanced: Boolean): JSONObject {
        val result = JSONObject()
        val encrypted = name == "encrypted"
        if (encrypted) {
            PdfSourceLease(descriptor(file)).use { source ->
                val locked = runCatching { engine.open(source, null) }.getOrThrowFailure()
                val path = currentPlatformPath()
                if (path == PlatformPath.CLASSIC) {
                    check(locked == PdfFailure.PASSWORD_UNAVAILABLE)
                    return result.put("skipped", locked.name)
                }
                check(locked == PdfFailure.PASSWORD_REQUIRED_OR_UNSUPPORTED)
                val wrong = runCatching { engine.open(source, "incorrect synthetic password") }.getOrThrowFailure()
                check(wrong == PdfFailure.PASSWORD_REJECTED_OR_UNSUPPORTED)
            }
        }
        PdfSourceLease(descriptor(file)).use { source ->
            val start = SystemClock.elapsedRealtimeNanos()
            val document = try {
                engine.open(source, if (encrypted) "stage3a-demo" else null)
            } catch (error: PdfException) {
                if (name == "truncated") return result.put("accepted", false).put("error", error.failure.name)
                throw error
            }
            result.put("first_open_ms", elapsed(start)).put("pages", document.pageCount)
            if (name == "truncated") result.put("accepted", true)
            try {
                val geometry = document.geometry(0)
                val normal = RenderRegion.fit(geometry, 1024, 1024)
                val thumbnail = RenderRegion.fit(geometry, 192, 192)
                val high = RenderRegion.fit(geometry, 2048, 2048)
                val tile = RenderRegion.tile(geometry, 1024, 0, 0)
                result.put("first_page_points", JSONArray(listOf(geometry.widthPoints, geometry.heightPoints)))
                result.put("first_raster_pixels", JSONArray(listOf(normal.width, normal.height)))
                result.put("first_render_ms", timed { document.render(0, normal).recycle() })
                result.put("same_page", samples(n) { document.render(0, normal).recycle() })
                result.put("thumbnail", samples(n) { document.render(0, thumbnail).recycle() })
                result.put("high_resolution", samples(n) { document.render(0, high).recycle() })
                result.put("tile", samples(n) { document.render(0, tile).recycle() })
                val count = minOf(n, document.pageCount)
                if (count > 1) {
                    val random = kotlin.random.Random(71)
                    result.put("sequential", samples(count) { renderPage(document, it, 1024) })
                    result.put("random", samples(count) { renderPage(document, random.nextInt(document.pageCount), 1024) })
                }
                if (advanced) result.put("text", measureText(document))
                if (capture != null) {
                    val captured = JSONArray()
                    fun filename(index: Int) = if (index == 0) "foundation-$name.png" else "foundation-$name-p${index + 1}.png"
                    val indices = if (name == "vector-mixed" && document.pageCount >= 4) listOf(0, 3) else listOf(0)
                    for (page in indices) {
                        val region = RenderRegion.fit(document.geometry(page), 1024, 1024)
                        val bitmap = document.render(page, region)
                        try {
                            val leaf = filename(page)
                            File(capture, leaf).outputStream().use {
                                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                            }
                            captured.put(leaf)
                        } finally { bitmap.recycle() }
                    }
                    result.put("captures", captured)
                }
                result.put("app_memory_open", memory())
            } finally { result.put("close_ms", timed { document.close() }) }
            if (name == "text-small" || name == "images-scan") {
                result.put("repeat_open_render_close", samples(minOf(n, 10)) {
                    val reopened = engine.open(source, null)
                    try { renderPage(reopened, 0, 1024) } finally { reopened.close() }
                })
            }
            result.put("app_memory_closed", memory())
        }
        return result
    }

    private suspend fun measureText(document: PdfDocument<Bitmap>): JSONObject {
        val access = document.textAccess ?: return JSONObject().put("available", false)
        val result = JSONObject().put("available", true)
        val first = SystemClock.elapsedRealtimeNanos()
        val data = access.textChunk(0, 0)
        result.put("first_chunk_ms", elapsed(first)).put("first_chunk_chars", data.text.length)
        if (data.text.isBlank() || data.partial) return result.put("first_chunk_partial", data.partial)
        val word = if ("ANCHOR" in data.text) "ANCHOR"
            else Regex("[\\p{L}]{3,}").find(data.text)?.value?.take(30) ?: return result
        val searchStart = SystemClock.elapsedRealtimeNanos()
        var firstMatch: Double? = null
        var last = SearchProgress()
        scanDocument(document.pageCount, 0, { page ->
            access.find(page, TextQuery(word), document.geometry(page))
        }) {
            if (firstMatch == null && it.confirmedMatches > 0) firstMatch = elapsed(searchStart)
            last = it
        }
        result.put("first_match_ms", firstMatch ?: JSONObject.NULL)
            .put("search_ms", elapsed(searchStart)).put("searched_pages", last.processed)
            .put("matches", last.confirmedMatches).put("partial", last.incomplete)
        val extractionStart = SystemClock.elapsedRealtimeNanos()
        var units = 0L
        var partialPages = 0
        for (page in 0 until document.pageCount) {
            var offset: Int? = 0
            var partial = false
            while (offset != null) {
                val chunk = access.textChunk(page, offset)
                units += chunk.text.length
                partial = partial || chunk.partial
                offset = chunk.next
            }
            if (partial) partialPages++
        }
        return result.put("extraction_ms", elapsed(extractionStart)).put("extracted_utf16_units", units)
            .put("partial_extraction_pages", partialPages)
    }

    private suspend fun renderPage(document: PdfDocument<Bitmap>, page: Int, size: Int) {
        document.render(page, RenderRegion.fit(document.geometry(page), size, size)).recycle()
    }

    private suspend fun Result<PdfDocument<Bitmap>>.getOrThrowFailure(): PdfFailure {
        getOrNull()?.let { it.close(); error("Expected the encrypted fixture to stay locked") }
        return (exceptionOrNull() as? PdfException)?.failure ?: error("Unexpected opening failure")
    }

    private suspend inline fun timed(crossinline block: suspend () -> Unit): Double {
        val start = SystemClock.elapsedRealtimeNanos()
        block()
        return elapsed(start)
    }

    private suspend fun samples(n: Int, block: suspend (Int) -> Unit): JSONObject {
        val values = List(n) { i -> timed { block(i) } }.sorted()
        return JSONObject().put("n", n).put("min_ms", values.first())
            .put("median_ms", (values[(n - 1) / 2] + values[n / 2]) / 2)
            .put("p95_ms", values[ceil(.95 * n).toInt() - 1]).put("max_ms", values.last())
    }

    private fun memory(): JSONObject {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        val runtime = Runtime.getRuntime()
        return JSONObject().put("pss_kib", info.totalPss).put("native_pss_kib", info.nativePss)
            .put("native_allocated_bytes", Debug.getNativeHeapAllocatedSize())
            .put("java_used_bytes", runtime.totalMemory() - runtime.freeMemory())
    }

    private fun descriptor(file: File) = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private fun elapsed(start: Long) = (SystemClock.elapsedRealtimeNanos() - start) / 1e6

    private companion object {
        val knownFixtures = setOf("text-small", "text-medium", "text-long", "text-extended", "multilingual", "advanced-text", "vector-mixed", "images-scan",
            "large-images", "oversize-page", "forms-annotations", "encrypted", "truncated")
    }
}
