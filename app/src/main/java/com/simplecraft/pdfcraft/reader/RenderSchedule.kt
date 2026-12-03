package com.simplecraft.pdfcraft.reader

internal data class Viewport(val page: Int, val width: Int = 0, val height: Int = 0, val generation: Long = 0) {
    val measured: Boolean get() = width in 1..MAX_OUTPUT_EDGE && height in 1..MAX_OUTPUT_EDGE
}

internal data class RenderKey(val revision: Long, val page: Int, val region: RenderRegion)
internal data class RenderRequest(val key: RenderKey, val generation: Long, val priority: RenderPriority)

internal fun renderPlan(requests: List<RenderRequest>, revision: Long, generation: Long): List<RenderRequest> {
    require(requests.size <= 32)
    return requests.asSequence()
        .filter { it.key.revision == revision && it.generation == generation && it.key.region.valid }
        .sortedBy { it.priority }
        .distinctBy { it.key }
        .take(8)
        .toList()
}

/** A cache owns references, never the lifetime of a frame already delivered to a caller. */
internal class RenderCache<Key, Value>(private var limit: Long, private val sizeOf: (Value) -> Int) {
    private val items = LinkedHashMap<Key, Value>(16, 0.75f, true)
    var bytes = 0L
        private set

    operator fun get(key: Key): Value? = items[key]

    fun put(key: Key, value: Value) {
        val size = sizeOf(value)
        if (size <= 0 || size > limit) return
        items.put(key, value)?.let { bytes -= sizeOf(it) }
        bytes += size
        resize(limit)
    }

    fun resize(bytesLimit: Long) {
        limit = bytesLimit.coerceAtLeast(0)
        val entries = items.values.iterator()
        while (bytes > limit && entries.hasNext()) {
            bytes -= sizeOf(entries.next())
            entries.remove()
        }
    }
}
