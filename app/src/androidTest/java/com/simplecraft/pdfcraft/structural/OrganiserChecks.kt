package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID

internal suspend fun verifyOrganiser(context: Context): String = withTimeout(120_000) {
    val stage = File(context.cacheDir, "organiser-check-${UUID.randomUUID()}").apply { check(mkdir()) }
    try {
        val first = unadornedPdf(File(stage, "first.pdf"), listOf(300, 330, 360))
        val second = unadornedPdf(File(stage, "second.pdf"), listOf(400, 430))
        val png = File(stage, "insert.png")
        val bitmap = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.RED)
            png.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        fun input(file: File) = StructuralInput({
            AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length())
        })
        suspend fun hash(file: File) = privateRead(file) { fingerprint(it, MAX_BYTES) }
        val tx = StructuralTransaction(context)
        val originals = listOf(first, second, png).map { hash(it) }
        val sources = listOf(input(first).expecting(originals[0]), input(second).expecting(originals[1]),
            input(png).expecting(originals[2], ImagePlacement(Paper(160, 90), 8, ImageFit.FIT)))
        val layout = PageAssembly(0, 3)
        val base = layout.pages
        check(layout.insert(listOf(AssemblyOrigin.Source(1, 0)), 1))
        layout.toggle(layout.selected.single())
        layout.toggle(base[1].id)
        check(layout.delete())
        check(layout.move(setOf(base[2].id), 0))
        check(layout.replace(setOf(base[2].id)) { it.rotated(90).copy(crop = PageCrop(10, 20, 30, 40)) })
        val inserted = layout.pages.last()
        check(layout.replace(setOf(inserted.id)) { it.copy(resize = PageResize(Paper(240, 360), 12, ResizeMode.FIT)) })
        check(layout.insert(listOf(AssemblyOrigin.Blank(Paper(120, 180)), AssemblyOrigin.Source(2, 0)), layout.pages.size))
        layout.undo()
        check(layout.pages.size == 3)
        layout.redo()
        val files = File(stage, "published").apply { check(mkdir()) }
        val target = PrivateDestination(context, files, "ORGANISE")
        val op = Operation.Assemble(layout.pages.map { it.output(mapOf(0 to 0, 1 to 1, 2 to 2)) })
        val phases = mutableListOf<Phase>()
        val result = tx.execute(sources, op, listOf("Assembly.pdf"), byteArrayOf(), target, phases::add)
        check(phases.last() == Phase.COMPLETE && result.reports.single().pages == 5)
        val output = File(checkNotNull(result.outputs.single().path))
        check(File(files, "${result.id}/result.json").isFile)
        val sizes = listOf(Paper(460, 300), Paper(300, 500), Paper(240, 360), Paper(120, 180), Paper(160, 90))
        PdfRenderer(ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            check(pdf.pageCount == sizes.size)
            sizes.forEachIndexed { index, size ->
                pdf.openPage(index).use { page -> check(page.width == size.width && page.height == size.height) }
            }
            pdf.openPage(4).use { page ->
                val rendered = Bitmap.createBitmap(160, 90, Bitmap.Config.ARGB_8888)
                try {
                    page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val centre = rendered.getPixel(80, 45)
                    check(Color.red(centre) > 210 && Color.green(centre) < 45)
                    check(rendered.getPixel(2, 2) == Color.WHITE)
                } finally { rendered.recycle() }
            }
        }
        check(listOf(first, second, png).map { hash(it) } == originals)
        unadornedPdf(second, listOf(401, 430))
        val changed = runCatching { tx.execute(sources, op, listOf("Changed.pdf"), byteArrayOf(), target) }.exceptionOrNull()
        check((changed as? StructuralException)?.error == StructuralError.SOURCE_CHANGED)
        unadornedPdf(second, listOf(400, 430))
        coroutineScope {
            launch {
                try {
                    tx.execute(sources, op, listOf("Cancelled.pdf"), byteArrayOf(), target) {
                        if (it == Phase.PROCESSING) cancel()
                    }
                    error("The cancelled result was published")
                } catch (_: CancellationException) { }
            }.join()
        }
        check(files.listFiles()?.size == 1)
        val resume = tx.execute(sources, op, listOf("Retry.pdf"), byteArrayOf(), target)
        check(resume.reports.single().pages == 5 && files.listFiles()?.size == 2)
        "Composite mapping, crop, fit resize, image pixels, blank page, source identity, cancellation and retry verified."
    } finally { stage.deleteRecursively() }
}
