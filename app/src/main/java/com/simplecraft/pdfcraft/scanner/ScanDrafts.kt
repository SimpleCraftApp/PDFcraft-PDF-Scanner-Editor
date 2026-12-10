package com.simplecraft.pdfcraft.scanner

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.util.AtomicFile
import com.simplecraft.pdfcraft.documents.validatedUri
import com.simplecraft.pdfcraft.structural.MAX_IMAGE_BYTES
import com.simplecraft.pdfcraft.structural.Paper
import com.simplecraft.pdfcraft.structural.decodePageImage
import com.simplecraft.pdfcraft.structural.reserve
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal const val MAX_SCAN_PAGES = 48
internal const val SCAN_INPUT_BUDGET = 192L * 1024 * 1024

internal data class ScanPage(val id: UUID, val source: UUID, val mode: ScanMode, val detected: Quad?,
    val crop: Quad = detected ?: Quad.Full, val turns: Int = 0, val enhancement: Enhancement = mode.enhancement,
    val tuning: Tuning = Tuning(), val placement: ScanPlacement? = null) {
    fun duplicate() = copy(id = UUID.randomUUID())
}
internal data class ScanDraft(val id: UUID = UUID.randomUUID(), val pages: List<ScanPage> = emptyList(),
    val placement: ScanPlacement = ScanPlacement(), val quality: ScanQuality = ScanQuality.BALANCED,
    val created: Long = System.currentTimeMillis(), val pending: ScanPage? = null,
    val output: UUID? = null, val outputName: String? = null, val pairCards: Boolean = false) {
    fun edited(order: List<ScanPage> = pages) = copy(pages = order, output = null, outputName = null)

    fun groups(): List<List<ScanPage>> = buildList {
        var index = 0
        while (index < pages.size) {
            val first = pages[index++]
            val second = pages.getOrNull(index)
            if (pairCards && first.mode == ScanMode.CARD && second?.mode == ScanMode.CARD) {
                add(listOf(first, second))
                index++
            } else add(listOf(first))
        }
    }
}

internal class ScanDraftStore(private val context: Context, private val root: File = File(context.noBackupFilesDir, "scan-drafts")) {
    private val record = AtomicFile(File(root, "draft.json"))
    private val originals = File(root, "originals")
    fun original(page: ScanPage) = owned(page.source)
    private fun owned(id: UUID) = File(originals, "$id.image")

    private fun createDirectories() {
        if ((!originals.isDirectory && !originals.mkdirs()) || !root.isDirectory)
            throw IOException("Scan storage is unavailable.")
    }

    fun load(): ScanDraft? {
        if (!record.baseFile.exists() && !File(root, "draft.json.bak").exists()) return null
        val bytes = record.openRead().use { stream ->
            val buffer = ByteArray(128 * 1024)
            var n = 0
            while (n < buffer.size) {
                val read = stream.read(buffer, n, buffer.size - n)
                if (read < 0) break
                n += read
            }
            require(n < buffer.size)
            buffer.copyOf(n)
        }
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        require(json.getInt("version") == 1)
        val entries = json.getJSONArray("pages")
        require(entries.length() in 0..MAX_SCAN_PAGES)
        val pages = List(entries.length()) { entries.getJSONObject(it).page() }
        require(pages.map(ScanPage::id).toSet().size == pages.size)
        val staged = json.optJSONObject("pending")?.page()
        val originalPages = pages.filter { original(it).isFile }
        val recovered = when {
            staged == null || !original(staged).isFile -> originalPages
            pages.any { it.id == staged.id } -> pages.map { if (it.id == staged.id) staged else it }
                .filter { original(it).isFile }
            originalPages.size < MAX_SCAN_PAGES -> originalPages + staged
            else -> originalPages
        }
        val draft = ScanDraft(UUID.fromString(json.getString("id")), recovered,
            json.getJSONObject("placement").placement(), ScanQuality.valueOf(json.getString("quality")),
            json.getLong("created"), output = json.optString("output").takeIf(String::isNotEmpty)?.let(UUID::fromString),
            outputName = json.optString("outputName").takeIf(String::isNotEmpty), pairCards = json.optBoolean("pairCards"))
        if (staged != null || recovered != pages) save(draft)
        clean(draft)
        return draft
    }

    fun save(draft: ScanDraft) {
        require(draft.pages.size <= MAX_SCAN_PAGES && draft.pages.distinctBy(ScanPage::id).size == draft.pages.size)
        createDirectories()
        val data = JSONObject().put("version", 1).put("id", draft.id.toString())
            .put("created", draft.created).put("quality", draft.quality.name).put("placement", draft.placement.json())
            .put("pages", JSONArray(draft.pages.map { it.json() })).put("pending", draft.pending?.json())
            .put("output", draft.output?.toString()).put("outputName", draft.outputName).put("pairCards", draft.pairCards)
        val stream = record.startWrite()
        try {
            stream.write(data.toString().toByteArray(Charsets.UTF_8))
            record.finishWrite(stream)
        } catch (error: Throwable) {
            record.failWrite(stream)
            throw error
        }
    }

    suspend fun import(draft: ScanDraft, uri: Uri, mode: ScanMode, replace: UUID? = null): ScanDraft {
        require(validatedUri(uri) != null)
        return install(draft, mode, replace) { target, limit ->
            val signal = CancellationSignal()
            coroutineScope {
                val listener = launch(start = CoroutineStart.UNDISPATCHED) {
                    try { awaitCancellation() } finally { signal.cancel() }
                }
                try {
                    val asset = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                        ?: throw IOException("The selected image is inaccessible.")
                    asset.use {
                        signal.setOnCancelListener { runCatching { asset.close() } }
                        try {
                            require(asset.declaredLength < 0 || asset.declaredLength in 1..limit)
                            asset.createInputStream().use { input ->
                                FileOutputStream(target).use { output ->
                                    val buffer = ByteArray(64 * 1024)
                                    var total = 0L
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val read = input.read(buffer)
                                        if (read == -1) break
                                        if (read == 0 || read > limit - total) throw IOException("Image exceeds the scan size limit.")
                                        output.write(buffer, 0, read)
                                        total += read
                                    }
                                    output.fd.sync()
                                }
                            }
                        } finally { signal.setOnCancelListener(null) }
                    }
                } finally { listener.cancel() }
            }
        }
    }

    suspend fun capture(draft: ScanDraft, file: File, mode: ScanMode, replace: UUID?): ScanDraft =
        install(draft, mode, replace) { target, limit ->
            require(file.isFile && file.length() in 1..limit)
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }

    private suspend fun install(draft: ScanDraft, mode: ScanMode, replace: UUID?,
        transfer: suspend (File, Long) -> Unit): ScanDraft {
        require(draft.pages.size < MAX_SCAN_PAGES || draft.pages.any { it.id == replace })
        createDirectories()
        val used = draft.pages.distinctBy(ScanPage::source).sumOf { original(it).length() }
        val budget = minOf(MAX_IMAGE_BYTES, SCAN_INPUT_BUDGET - used)
        if (budget < 1) throw IOException("The scan session reached its storage limit.")
        reserve(originals, budget)
        val source = UUID.randomUUID()
        val tmp = File(originals, "$source.part")
        var journaled = false
        try {
            transfer(tmp, budget)
            require(tmp.length() in 1..budget)
            val decoded = decodePageImage(tmp, 256)
            val boundary = try {
                require(minOf(decoded.dimensions.width, decoded.dimensions.height) >= 64)
                if (mode == ScanMode.PHOTO) null else DocumentDetection.find(decoded.bitmap.luminance(), mode)
            } finally { decoded.bitmap.recycle() }
            val page = ScanPage(replace ?: UUID.randomUUID(), source, mode, boundary)
            val next = draft.edited(if (replace == null) draft.pages + page else
                draft.pages.map { if (it.id == replace) page else it })
            // The journal precedes the atomic move. Recovery can reconcile a completed source.
            save(draft.copy(pending = page))
            journaled = true
            Files.move(tmp.toPath(), original(page).toPath(), StandardCopyOption.ATOMIC_MOVE)
            save(next)
            clean(next)
            return next
        } finally {
            tmp.delete()
            if (journaled && !owned(source).isFile) save(draft)
        }
    }

    fun clean(draft: ScanDraft) {
        val used = draft.pages.mapTo(mutableSetOf()) { it.source }
        draft.pending?.let { used.add(it.source) }
        originals.listFiles()?.forEach { file ->
            if (!file.isFile || file.extension !in setOf("image", "part")) return@forEach
            val id = runCatching { UUID.fromString(file.nameWithoutExtension) }.getOrNull() ?: return@forEach
            if (file.extension == "part" || id !in used) file.delete()
        }
    }

    fun discard() {
        record.delete()
        clean(ScanDraft())
    }

    private fun ScanPage.json() = JSONObject().put("id", id.toString()).put("source", source.toString())
        .put("mode", mode.name).put("detected", detected?.json()).put("crop", crop.json()).put("turns", turns)
        .put("enhancement", enhancement.name).put("placement", placement?.json()).put("tuning",
            JSONArray(listOf(tuning.brightness, tuning.contrast, tuning.saturation, tuning.exposure,
                tuning.sharpness, tuning.threshold, tuning.shadows)))
    private fun JSONObject.page(): ScanPage {
        val t = getJSONArray("tuning")
        val tune = Tuning(t.getInt(0), t.getInt(1), t.getInt(2), t.getInt(3), t.getInt(4), t.getInt(5), t.getBoolean(6))
        val turns = getInt("turns")
        require(tune.valid() && turns in 0..3)
        return ScanPage(UUID.fromString(getString("id")), UUID.fromString(getString("source")),
            ScanMode.valueOf(getString("mode")), optJSONArray("detected")?.quad(), getJSONArray("crop").quad(),
            turns, Enhancement.valueOf(getString("enhancement")), tune, optJSONObject("placement")?.placement())
    }
    private fun Quad.json() = JSONArray(points.flatMap { listOf(it.x.toDouble(), it.y.toDouble()) })
    private fun JSONArray.quad() = Quad.from(List(4) { Corner(getDouble(it * 2).toFloat(), getDouble(it * 2 + 1).toFloat()) })
        .also { require(it.valid()) }
    private fun ScanPlacement.json() = JSONObject().put("paper", paper.name).put("direction", direction.name)
        .put("margin", margin).put("width", custom.width).put("height", custom.height).put("black", black)
    private fun JSONObject.placement() = ScanPlacement(ScanPaper.valueOf(getString("paper")),
        PaperDirection.valueOf(getString("direction")), getInt("margin"), Paper(getInt("width"), getInt("height")),
        getBoolean("black")).also {
        require(it.margin in 0..100 && it.custom.valid() && minOf(it.custom.width, it.custom.height) >= it.margin * 2 + 12)
    }
}
