package com.simplecraft.pdfcraft.ocr

import android.graphics.Bitmap
import java.io.File

internal class OcrRuntime : AutoCloseable {
    @Suppress("UNUSED_PARAMETER")
    fun recognize(directory: File, languages: String, image: Bitmap, rotation: Int, contrast: Boolean): OcrRasterResult =
        error("OCR is unavailable in this build.")

    override fun close() = Unit
}
