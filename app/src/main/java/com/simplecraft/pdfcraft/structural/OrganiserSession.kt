package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal data class OrganiserSource(val key: Int, val source: ToolSource, val fingerprint: Fingerprint,
    val count: Int, val image: ImagePlacement? = null, val imageSize: Paper? = null, val thumbnail: Bitmap? = null)

internal data class OrganiserView(val sources: List<OrganiserSource> = emptyList(),
    val pages: List<LogicalPage> = emptyList(), val selection: Set<Long> = emptySet(),
    val dirty: Boolean = false, val undo: Boolean = false, val redo: Boolean = false,
    val confirmExit: Boolean = false, val pending: OrganiserSource? = null)

internal suspend fun inspectImage(context: Context, transaction: StructuralTransaction, source: StructuralInput) =
    withContext(Dispatchers.IO) {
        transaction.acquire(source, image = true).use { lease ->
            val before = fingerprint(lease.descriptor, MAX_IMAGE_BYTES)
            reserve(context.cacheDir, before.bytes)
            val temp = File(context.cacheDir, "assembly-image-${UUID.randomUUID()}.part")
            try {
                val decoded = decodePageImage(imageSnapshot(lease.descriptor, temp, before), 384)
                lease.checkAccess()
                if (fingerprint(lease.descriptor, MAX_IMAGE_BYTES) != before) fail(StructuralError.SOURCE_CHANGED)
                before to decoded
            } finally { temp.delete() }
        }
    }

internal data class OrganiserRaster(val paper: Paper, val bitmap: Bitmap)

internal class OrganiserThumbnails(private val jobs: ManipulationJobs) {
    private data class Key(val source: Int, val index: Int, val large: Boolean)
    private val cache = object : LruCache<Key, OrganiserRaster>(12 * 1024 * 1024) {
        override fun sizeOf(key: Key, value: OrganiserRaster): Int = value.bitmap.allocationByteCount
    }
    private val access = Mutex()
    private val verified = mutableSetOf<Int>()
    private var opened: Pair<Int, ToolPreview>? = null
    private var closed = false

    suspend fun render(source: OrganiserSource, index: Int, large: Boolean): OrganiserRaster? = access.withLock {
        if (closed || source.image != null) return null
        val key = Key(source.key, index, large)
        cache.get(key)?.let { return it }
        if (opened?.first != source.key) {
            opened?.second?.close()
            opened = null
            val preview = jobs.preview(source.source, source.fingerprint.takeUnless { source.key in verified })
            verified.add(source.key)
            opened = source.key to preview
        }
        val preview = opened!!.second
        val rendered = OrganiserRaster(preview.geometry(index), preview.page(index, if (large) 768 else 176))
        cache.put(key, rendered)
        rendered
    }

    suspend fun close() = withContext(NonCancellable) {
        access.withLock {
            closed = true
            cache.evictAll()
            opened?.second?.close()
            opened = null
        }
    }
}
