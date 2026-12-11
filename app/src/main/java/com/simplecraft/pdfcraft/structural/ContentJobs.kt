package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import com.simplecraft.pdfcraft.reader.IsolatedPdfEngine
import com.simplecraft.pdfcraft.reader.PdfSourceLease
import com.simplecraft.pdfcraft.reader.RenderRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal data class ContentImage(val uri: Uri, val fingerprint: Fingerprint)

internal class ContentJobs(private val context: Context) {
    private val transaction = StructuralTransaction(context)
    private fun authorized(uri: Uri) = uri.authority == context.packageName + ".documents" ||
        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED

    private fun input(uri: Uri) = StructuralInput.granted(context, uri) { authorized(uri) }

    suspend fun inspect(uri: Uri): Pair<Fingerprint, StructuralReport> = transaction.snapshot(input(uri))

    suspend fun inspectPage(uri: Uri, page: Int, expected: Fingerprint): ContentPage =
        transaction.contentPage(input(uri), page, expected)

    suspend fun selectImage(uri: Uri): ContentImage = withContext(Dispatchers.IO) {
        transaction.acquire(input(uri), image = true).use { lease ->
            val expected = fingerprint(lease.descriptor, MAX_IMAGE_BYTES)
            lease.checkAccess()
            ContentImage(uri, expected)
        }
    }

    suspend fun previewSource(uri: Uri, page: Int, expected: Fingerprint): Bitmap =
        transaction.acquire(input(uri)).use { lease ->
            withContext(Dispatchers.IO) {
                if (fingerprint(lease.descriptor, MAX_BYTES) != expected) fail(StructuralError.SOURCE_CHANGED)
            }
            render(lease, page)
        }

    suspend fun save(uri: Uri, expected: Fingerprint, changes: List<ContentChange>, donor: ContentImage?,
        fileName: String, destination: OutputDestination): CompletedJob = withContext(Dispatchers.IO) {
        val imported = changes.any {
            it.action in listOf(ContentAction.INSERT_IMAGE, ContentAction.REPLACE_IMAGE) && it.replacementId == -1
        }
        val source = input(uri).expecting(expected)
        if (!imported) return@withContext transaction.execute(listOf(source), Operation.EditContent(changes),
            listOf(fileName), byteArrayOf(), destination)
        val picture = donor ?: fail(StructuralError.IMAGE)
        val stage = File(context.cacheDir, "content-image-" + UUID.randomUUID())
        check(stage.mkdir())
        try {
            reserve(stage, 64L * 1024 * 1024)
            val pdf = File(stage, "image.pdf")
            transaction.acquire(input(picture.uri), image = true).use { lease ->
                val expectedImage = picture.fingerprint
                val copied = imageSnapshot(lease.descriptor, File(stage, "image.source"), expectedImage)
                writeImageDocument(pdf, 1) {
                    val content = decodePageImage(copied, 2048).bitmap
                    // Only the image XObject is imported. The carrier's page dimensions are immaterial.
                    PdfImage(content, ImagePlacement(Paper(612, 792), 0, ImageFit.FIT))
                }
                lease.checkAccess()
                val imagePdf = StructuralInput({
                    AssetFileDescriptor(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY), 0, pdf.length())
                }, { authorized(picture.uri) }, picture.uri)
                val verifiedDestination = object : OutputDestination {
                    override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>,
                        inputUris: List<Uri>, sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri> {
                        lease.checkAccess()
                        if (fingerprint(lease.descriptor, MAX_IMAGE_BYTES) != expectedImage)
                            fail(StructuralError.SOURCE_CHANGED)
                        return destination.publish(id, names, artifacts, inputUris, sources, phase)
                    }
                }
                transaction.execute(listOf(source, imagePdf), Operation.EditContent(changes, importedImage = true),
                    listOf(fileName), byteArrayOf(), verifiedDestination)
            }
        } finally { withContext(NonCancellable + Dispatchers.IO) { stage.deleteRecursively() } }
    }

    suspend fun previewDraft(uri: Uri, page: Int, expected: Fingerprint, changes: List<ContentChange>, donor: ContentImage?): Bitmap {
        val stage = File(context.cacheDir, "content-preview-" + UUID.randomUUID())
        try {
            val built = save(uri, expected, changes, donor, "Preview.pdf", PrivateDestination(context, stage))
            val file = File(checkNotNull(built.outputs.single().path))
            return PdfSourceLease(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { lease ->
                render(lease, page)
            }
        } finally { withContext(NonCancellable + Dispatchers.IO) { stage.deleteRecursively() } }
    }

    private suspend fun render(lease: PdfSourceLease, index: Int): Bitmap {
        val document = IsolatedPdfEngine(context).open(lease, null)
        try { return document.render(index, RenderRegion.fit(document.geometry(index), 960, 960)) }
        finally { withContext(NonCancellable) { document.close() } }
    }
}
