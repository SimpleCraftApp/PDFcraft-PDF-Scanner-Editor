package com.simplecraft.pdfcraft.reader

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.RenderParams
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi

internal interface PlatformPdf : AutoCloseable {
    val pageCount: Int
    fun geometry(index: Int): PageGeometry
    fun draw(index: Int, bitmap: Bitmap, region: RenderRegion)
    fun <T> withTextPage(index: Int, block: (FrameworkTextPage) -> T): T =
        throw PdfException(PdfFailure.TEXT_UNAVAILABLE)
}

internal fun currentPlatformPath(): PlatformPath {
    val extension = if (Build.VERSION.SDK_INT in 30..34) SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) else 0
    return platformPath(Build.VERSION.SDK_INT, extension)
}

@SuppressLint("NewApi") // currentPlatformPath gates the separate API-specific classes.
internal fun openPlatformPdf(
    path: PlatformPath, descriptor: ParcelFileDescriptor, password: String?,
): PlatformPdf = when (path) {
    PlatformPath.CLASSIC -> ClassicPdf(PdfRenderer(descriptor))
    PlatformPath.ENHANCED -> EnhancedPdf.open(descriptor, password)
    PlatformPath.EXTENSION -> ExtensionPdf.open(descriptor, password)
}

private open class ClassicPdf(private val renderer: PdfRenderer) : PlatformPdf {
    override val pageCount: Int get() = renderer.pageCount
    override fun geometry(index: Int) = renderer.openPage(index).use { PageGeometry(it.width, it.height) }

    override fun draw(index: Int, bitmap: Bitmap, region: RenderRegion) {
        renderer.openPage(index).use {
            it.render(bitmap, null, renderMatrix(it.width, it.height, region), PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
    }

    override fun close() = renderer.close()
}

@RequiresApi(35)
private class EnhancedPdf(private val renderer: PdfRenderer) : PlatformPdf {
    private val params = displayParams()
    override val pageCount: Int get() = renderer.pageCount
    override fun geometry(index: Int) = renderer.openPage(index).use { PageGeometry(it.width, it.height) }

    override fun draw(index: Int, bitmap: Bitmap, region: RenderRegion) {
        renderer.openPage(index).use { it.render(bitmap, null, renderMatrix(it.width, it.height, region), params) }
    }

    override fun close() = renderer.close()

    override fun <T> withTextPage(index: Int, block: (FrameworkTextPage) -> T): T = renderer.openPage(index).use {
        block(FrameworkTextPage(PageGeometry(it.width, it.height), it::getTextContents, it::selectContent,
            it::searchText, it::getLinkContents, it::getGotoLinks))
    }

    companion object {
        fun open(fd: ParcelFileDescriptor, password: String?): PlatformPdf =
            EnhancedPdf(PdfRenderer(fd, LoadParams.Builder().setPassword(password).build()))
    }
}

@SuppressLint("NewApi") // S Extensions 13 on API 30–34, selected before this class is used.
private class ExtensionPdf(private val renderer: PdfRendererPreV) : PlatformPdf {
    private val params = displayParams()
    override val pageCount: Int get() = renderer.pageCount
    override fun geometry(index: Int) = renderer.openPage(index).use { PageGeometry(it.width, it.height) }

    override fun draw(index: Int, bitmap: Bitmap, region: RenderRegion) {
        renderer.openPage(index).use { it.render(bitmap, null, renderMatrix(it.width, it.height, region), params) }
    }

    override fun close() = renderer.close()

    override fun <T> withTextPage(index: Int, block: (FrameworkTextPage) -> T): T = renderer.openPage(index).use {
        block(FrameworkTextPage(PageGeometry(it.width, it.height), it::getTextContents, it::selectContent,
            it::searchText, it::getLinkContents, it::getGotoLinks))
    }

    companion object {
        fun open(fd: ParcelFileDescriptor, password: String?): PlatformPdf =
            ExtensionPdf(PdfRendererPreV(fd, LoadParams.Builder().setPassword(password).build()))
    }
}

@SuppressLint("NewApi") // Only the enhanced and extension adapters call this function.
private fun displayParams() = RenderParams.Builder(RenderParams.RENDER_MODE_FOR_DISPLAY)
    .setRenderFlags(RenderParams.FLAG_RENDER_HIGHLIGHT_ANNOTATIONS or RenderParams.FLAG_RENDER_TEXT_ANNOTATIONS)
    .build()

private fun renderMatrix(width: Int, height: Int, region: RenderRegion): Matrix {
    if (width <= 0 || height <= 0 || !region.valid) throw PdfException(PdfFailure.INVALID_PAGE)
    // Scale against the virtual full page, then translate into the destination bitmap.
    return Matrix().apply {
        setScale(region.fullWidth.toFloat() / width, region.fullHeight.toFloat() / height)
        postTranslate(-region.left.toFloat(), -region.top.toFloat())
    }
}
