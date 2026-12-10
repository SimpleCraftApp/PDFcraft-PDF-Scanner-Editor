package com.simplecraft.pdfcraft.reader

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import com.simplecraft.pdfcraft.documents.AndroidDocumentProviders
import com.simplecraft.pdfcraft.documents.Location
import kotlinx.coroutines.CancellationException
import java.io.FileNotFoundException
import java.io.IOException

internal class PdfSources(
    context: Context,
    private val providers: AndroidDocumentProviders,
    budget: StagingBudget = StagingBudget(),
) {
    private val sources = SeekablePdfSources(context, budget)

    fun reapAbandoned() = sources.reapAbandoned()

    internal fun acquire(
        asset: AssetFileDescriptor, signal: CancellationSignal, progress: (Long, Long?) -> Unit,
    ): ParcelFileDescriptor = sources.acquire(asset, signal, progress = progress)

    suspend fun prepare(location: Location, progress: (Long, Long?) -> Unit): PdfSourceLease {
        var owned: ParcelFileDescriptor? = null
        try {
            val hadGrant = providers.hasRead(location.uri)
            providers.readPdfAsset(location) { asset, signal ->
                owned = acquire(asset, signal, progress)
            }
            return PdfSourceLease(owned ?: throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)) {
                !hadGrant || providers.hasRead(location.uri)
            }
        } catch (error: Throwable) {
            runCatching { owned?.close() }
            when (error) {
                is CancellationException, is PdfException -> throw error
                is SecurityException -> throw PdfException(PdfFailure.ACCESS_REVOKED)
                is FileNotFoundException, is IOException, is ErrnoException -> throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
                is RuntimeException -> throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
                else -> throw error
            }
        }
    }
}
