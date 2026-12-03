package com.simplecraft.pdfcraft.reader

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.simplecraft.pdfcraft.documents.AndroidDocumentProviders
import com.simplecraft.pdfcraft.documents.Location
import com.simplecraft.pdfcraft.documents.pdfSignature
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal data class StagingBudget(
    val maximum: Long = 1024L * 1024 * 1024,
    val freeReserve: Long = 128L * 1024 * 1024,
) {
    init { require(maximum in 1..MAX_SOURCE_BYTES && freeReserve >= 0) }
    fun allows(total: Long, next: Int): Boolean = total in 0..maximum && next >= 0 && next <= maximum - total
}

internal class PdfSourceLease(
    val descriptor: ParcelFileDescriptor,
    private val access: () -> Boolean = { true },
) : AutoCloseable {
    private val initial = Os.fstat(descriptor.fileDescriptor)

    fun checkAccess() {
        if (!access()) throw PdfException(PdfFailure.ACCESS_REVOKED)
        val current = try {
            Os.fstat(descriptor.fileDescriptor)
        } catch (_: ErrnoException) {
            throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
        }
        if (current.st_size != initial.st_size || current.st_mtim.compareTo(initial.st_mtim) != 0) {
            throw PdfException(PdfFailure.SOURCE_CHANGED)
        }
    }
    override fun close() = descriptor.close()
}

internal class PdfSources(
    private val context: Context,
    private val providers: AndroidDocumentProviders,
    private val budget: StagingBudget = StagingBudget(),
) {
    private val directory get() = File(context.cacheDir, "pdf-render-source")

    fun reapAbandoned() {
        synchronized(cleanupLock) {
            if (cleaned) return
            directory.listFiles()?.forEach {
                if (it.name.startsWith("source-") && it.name.endsWith(".part")) it.delete()
            }
            cleaned = true
        }
    }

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

    internal fun acquire(
        asset: AssetFileDescriptor, signal: CancellationSignal, progress: (Long, Long?) -> Unit,
    ): ParcelFileDescriptor {
        signal.throwIfCanceled()
        reapAbandoned()
        if (canReadDirectly(asset) && isReadOnly(asset.parcelFileDescriptor)) {
            try {
                return duplicatePdf(asset, signal)
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.ESPIPE && error.errno != OsConstants.EINVAL &&
                    error.errno != OsConstants.EOPNOTSUPP && error.errno != OsConstants.ENOSYS
                ) throw error
            }
        }
        return stage(asset, signal, progress)
    }

    private fun canReadDirectly(asset: AssetFileDescriptor): Boolean {
        val fd = asset.fileDescriptor
        val stat = Os.fstat(fd)
        val range = asset.declaredLength
        if (range > MAX_SOURCE_BYTES) throw PdfException(PdfFailure.SOURCE_LIMIT)
        if (!OsConstants.S_ISREG(stat.st_mode) || asset.startOffset != 0L ||
            (range >= 0 && range != stat.st_size) || stat.st_size <= 0
        ) return false
        if (stat.st_size > MAX_SOURCE_BYTES) throw PdfException(PdfFailure.SOURCE_LIMIT)
        return try {
            Os.lseek(fd, 0, OsConstants.SEEK_CUR)
            true
        } catch (error: ErrnoException) {
            if (error.errno == OsConstants.ESPIPE || error.errno == OsConstants.EINVAL) false else throw error
        }
    }

    private fun duplicatePdf(asset: AssetFileDescriptor, signal: CancellationSignal): ParcelFileDescriptor {
        val prefix = ByteArray(1024)
        var size = 0
        while (size < prefix.size) {
            signal.throwIfCanceled()
            val read = Os.pread(asset.fileDescriptor, prefix, size, prefix.size - size, size.toLong())
            if (read <= 0) break
            size += read
            if (pdfSignature(prefix, size)) return ParcelFileDescriptor.dup(asset.fileDescriptor)
        }
        throw PdfException(PdfFailure.UNSUPPORTED_OR_DAMAGED)
    }

    private fun stage(
        asset: AssetFileDescriptor, signal: CancellationSignal, progress: (Long, Long?) -> Unit,
    ): ParcelFileDescriptor {
        val expected = asset.declaredLength.takeIf { it >= 0 }
        if (expected != null && expected > budget.maximum) throw PdfException(PdfFailure.SOURCE_LIMIT)
        val dir = directory
        if ((!dir.isDirectory && !dir.mkdirs()) || !hasSpace(dir, expected ?: 0)) {
            throw PdfException(PdfFailure.STORAGE_LIMIT)
        }
        val partial = try { File.createTempFile("source-", ".part", dir) } catch (_: IOException) {
            throw PdfException(PdfFailure.STORAGE_LIMIT)
        }
        try {
            var total = 0L
            val fd = asset.fileDescriptor
            val mode = Os.fstat(fd).st_mode
            val pipe = OsConstants.S_ISFIFO(mode) || OsConstants.S_ISSOCK(mode)
            val poll = if (pipe) arrayOf(StructPollfd().apply {
                this.fd = fd
                events = OsConstants.POLLIN.toShort()
            }) else null
            val buffer = ByteArray(64 * 1024)
            val prefix = ByteArray(1024)
            var prefixSize = 0
            var nextSpaceCheck = 0L
            progress(0, expected)
            asset.createInputStream().use { input ->
                partial.outputStream().use { output ->
                    while (true) {
                        signal.throwIfCanceled()
                        if (poll != null) awaitInput(poll, signal)
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
                        if (!budget.allows(total, read)) throw PdfException(PdfFailure.SOURCE_LIMIT)
                        if (total >= nextSpaceCheck) {
                            if (!hasSpace(dir, minOf(budget.maximum - total, 1024L * 1024))) {
                                throw PdfException(PdfFailure.STORAGE_LIMIT)
                            }
                            nextSpaceCheck = total + 1024 * 1024
                            progress(total, expected)
                        }
                        if (prefixSize < prefix.size) {
                            val copied = minOf(prefix.size - prefixSize, read)
                            buffer.copyInto(prefix, prefixSize, 0, copied)
                            prefixSize += copied
                            if (prefixSize == prefix.size && !pdfSignature(prefix, prefixSize)) {
                                throw PdfException(PdfFailure.UNSUPPORTED_OR_DAMAGED)
                            }
                        }
                        try { output.write(buffer, 0, read) } catch (_: IOException) {
                            throw PdfException(PdfFailure.STORAGE_LIMIT)
                        }
                        total += read
                    }
                }
            }
            signal.throwIfCanceled()
            if (!pdfSignature(prefix, prefixSize)) throw PdfException(PdfFailure.UNSUPPORTED_OR_DAMAGED)
            if (expected != null && expected != total) throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
            val descriptor = ParcelFileDescriptor.open(partial, ParcelFileDescriptor.MODE_READ_ONLY)
            // An unlinked file lives only as long as one of the two processes owns a descriptor.
            if (!partial.delete()) {
                descriptor.close()
                throw PdfException(PdfFailure.STORAGE_LIMIT)
            }
            return descriptor
        } finally {
            partial.delete()
        }
    }

    @SuppressLint("UsableSpace") // Staging counts available bytes without deleting other cached data.
    private fun hasSpace(dir: File, bytes: Long): Boolean =
        dir.usableSpace.let { it >= budget.freeReserve && bytes <= it - budget.freeReserve }

    private fun awaitInput(poll: Array<StructPollfd>, signal: CancellationSignal) {
        val deadline = SystemClock.elapsedRealtime() + 20_000
        while (SystemClock.elapsedRealtime() < deadline) {
            signal.throwIfCanceled()
            try {
                if (Os.poll(poll, 1_000) > 0) return
            } catch (error: ErrnoException) {
                if (error.errno != OsConstants.EINTR) throw error
            }
        }
        throw PdfException(PdfFailure.SOURCE_UNAVAILABLE)
    }

    private companion object {
        val cleanupLock = Any()
        var cleaned = false
    }
}

internal fun isReadOnly(descriptor: ParcelFileDescriptor): Boolean {
    val flags = try {
        if (Build.VERSION.SDK_INT >= 30) {
            Os.fcntlInt(descriptor.fileDescriptor, OsConstants.F_GETFL, 0)
        } else {
            // API 29 lacks public fcntlInt. Read the kernel's flags for this process's own numeric FD.
            File("/proc/self/fdinfo/${descriptor.fd}").useLines { lines ->
                lines.firstOrNull { it.startsWith("flags:") }?.substringAfter(':')?.trim()?.toIntOrNull(8)
            } ?: return false
        }
    } catch (_: IOException) {
        return false
    } catch (_: ErrnoException) {
        return false
    }
    return flags and OsConstants.O_ACCMODE == OsConstants.O_RDONLY
}
