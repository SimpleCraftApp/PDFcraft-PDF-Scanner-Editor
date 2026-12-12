package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Process
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.RenderRegion
import kotlinx.coroutines.*
import java.io.File
import java.security.SecureRandom
import java.util.UUID

internal fun generatedPassword(): String {
    val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#%+-"
    val random = SecureRandom()
    return buildString { repeat(24) { append(alphabet[random.nextInt(alphabet.length)]) } }
}

internal data class Removal(val page: Int, val left: Int, val top: Int, val right: Int, val bottom: Int) {
    init {
        require(page >= 0 && left in 0 until right && top in 0 until bottom && right <= 10000 && bottom <= 10000)
    }

    fun burn(bitmap: Bitmap) {
        val ink = Paint().apply { color = Color.BLACK }
        Canvas(bitmap).drawRect((left * bitmap.width / 10000 - 2).toFloat(),
            (top * bitmap.height / 10000 - 2).toFloat(),
            ((right * bitmap.width + 9999) / 10000 + 2).toFloat(),
            ((bottom * bitmap.height + 9999) / 10000 + 2).toFloat(), ink)
    }
}

internal fun securityInput(context: Context, uri: Uri) = StructuralInput.granted(context, uri) {
    uri.authority == context.packageName + ".documents" ||
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED
}

internal suspend fun rasterCopy(context: Context, uri: Uri, expected: Fingerprint, marks: List<Removal>,
    destination: OutputDestination) = withContext(Dispatchers.IO) {
    val transaction = StructuralTransaction(context)
    val source = securityInput(context, uri)
    val (before, report) = transaction.snapshot(source)
    if (before != expected) fail(StructuralError.SOURCE_CHANGED)
    if (report.features and SIGNATURE != 0) fail(StructuralError.SIGNED_DOCUMENT)
    if (report.features and ENCRYPTED != 0 || report.hasNonstandardUserUnit) fail(StructuralError.UNSUPPORTED_SECURITY)
    if (report.pages !in 1..64 || marks.size > 256 || marks.any { it.page >= report.pages }) fail(StructuralError.SIZE_LIMIT)
    val id = UUID.randomUUID()
    val file = File(context.cacheDir, "raster-$id.pdf")
    try {
        transaction.acquire(source).use { lease ->
            if (fingerprint(lease.descriptor, MAX_BYTES) != expected) fail(StructuralError.SOURCE_CHANGED)
            val engine = IsolatedPdfEngine(context)
            val document = engine.open(lease, null)
            try {
                check(document.pageCount == report.pages)
                writeImageDocument(file, report.pages) { page ->
                    if (file.length() > MAX_BYTES - 20_000_000) fail(StructuralError.SIZE_LIMIT)
                    val geometry = document.geometry(page)
                    val paper = Paper(geometry.widthPoints, geometry.heightPoints)
                    if (!paper.valid()) fail(StructuralError.PRESERVATION)
                    val rendered = document.render(page, RenderRegion.fit(geometry, 1800, 1800))
                    val bitmap = if (rendered.isMutable) rendered else try {
                        checkNotNull(rendered.copy(Bitmap.Config.ARGB_8888, true))
                    } finally { rendered.recycle() }
                    marks.filter { it.page == page }.forEach { it.burn(bitmap) }
                    PdfImage(bitmap, ImagePlacement(paper, 0, ImageFit.FIT))
                }
            } finally { withContext(NonCancellable) { document.close() } }
            val hash = privateRead(file) { fd ->
                val result = IsolatedStructuralEngine(context).use {
                    it.inspect(fd, byteArrayOf(), deadlineSeconds(file.length())).requireSuccess()
                }
                if (result.pages != report.pages || result.features != 0) fail(StructuralError.INVALID_OUTPUT)
                PdfSourceLease(android.os.ParcelFileDescriptor.dup(fd.fileDescriptor)).use { proof ->
                    val reopened = engine.open(proof, null)
                    try {
                        check(reopened.pageCount == report.pages)
                        for (page in 0 until report.pages) {
                            val image = reopened.render(page, RenderRegion.fit(reopened.geometry(page), 1800, 1800))
                            try {
                                for (mark in marks.filter { it.page == page }) {
                                    val l = mark.left * image.width / 10000 + 2
                                    val r = mark.right * image.width / 10000 - 2
                                    val t = mark.top * image.height / 10000 + 2
                                    val b = mark.bottom * image.height / 10000 - 2
                                    if (l >= r || t >= b) fail(StructuralError.INVALID_OUTPUT)
                                    val row = IntArray(r - l)
                                    for (y in t until b) {
                                        image.getPixels(row, 0, row.size, l, y, row.size, 1)
                                        if (row.any { it != Color.BLACK }) fail(StructuralError.INVALID_OUTPUT)
                                    }
                                }
                            } finally { image.recycle() }
                        }
                    } finally { withContext(NonCancellable) { reopened.close() } }
                }
                fingerprint(fd, MAX_BYTES)
            }
            lease.checkAccess()
            if (fingerprint(lease.descriptor, MAX_BYTES) != expected) fail(StructuralError.SOURCE_CHANGED)
            destination.publish(id, listOf(if (marks.isEmpty()) "Sanitised.pdf" else "Redacted.pdf"),
                listOf(Artifact(file, hash)), listOf(uri), listOf(lease.descriptor)) {}
        }
    } finally { file.delete() }
}
