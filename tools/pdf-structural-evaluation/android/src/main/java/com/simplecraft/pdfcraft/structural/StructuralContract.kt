package com.simplecraft.pdfcraft.structural

internal const val MAX_INPUTS = 16
internal const val MAX_PAGES = 10_000
internal const val MAX_OUTPUTS = 32
internal const val MAX_PASSWORD = 256
internal const val MAX_BYTES = 512L * 1024 * 1024
internal const val ENCRYPTED = 1
internal const val SIGNATURE = 2
internal const val METADATA_OMITTED = 4
internal const val COMPLEX_CATALOG = 8
internal const val PAGE_ANNOTATIONS = 16
internal const val FORMS = 32
internal const val OUTLINES = 64
internal const val NAVIGATION = 128
internal const val ATTACHMENTS = 256
internal const val TAGGED = 512

internal enum class StructuralError {
    SUCCESS, INVALID_REQUEST, SOURCE, SIZE_LIMIT, DAMAGED, PASSWORD, UNSUPPORTED_SECURITY,
    SIGNED_DOCUMENT, PRESERVATION, WARNINGS, OUTPUT, INVALID_OUTPUT, MEMORY, INTERNAL,
    BUSY, WORKER, DEADLINE, SOURCE_CHANGED, VALIDATION_UNAVAILABLE, CONFLICT, STORAGE, PUBLICATION, IMAGE, NOT_SMALLER,
}

internal enum class Phase { PREPARING, OPENING, PROCESSING, VALIDATING, PUBLISHING, VERIFYING, COMPLETE, CANCELLED, FAILED }

internal class StructuralException(val error: StructuralError) : Exception()
internal fun fail(error: StructuralError): Nothing = throw StructuralException(error)

internal data class PageRef(val document: Int, val page: Int)
internal const val ASSEMBLY_STRIDE = 11
internal const val MAX_PAPER_SIDE = 4000
internal const val MIN_VISIBLE_SIDE = 12

internal data class Paper(val width: Int, val height: Int) {
    fun valid() = width in MIN_VISIBLE_SIDE..MAX_PAPER_SIDE && height in MIN_VISIBLE_SIDE..MAX_PAPER_SIDE
    fun rotated(degrees: Int) = if (degrees % 180 == 0) this else Paper(height, width)
}

internal data class PageCrop(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    fun visible(paper: Paper) = Paper(paper.width - left - right, paper.height - top - bottom)
    fun rotated(degrees: Int) = when (degrees) {
        90 -> PageCrop(bottom, left, top, right)
        180 -> PageCrop(right, bottom, left, top)
        270 -> PageCrop(top, right, bottom, left)
        else -> this
    }
    fun valid() = listOf(left, top, right, bottom).all { it in 0..MAX_PAPER_SIDE }
}

internal enum class ResizeMode { CANVAS, FIT }
internal data class PageResize(val paper: Paper, val margin: Int, val mode: ResizeMode) {
    fun valid() = paper.valid() && margin in 0..((minOf(paper.width, paper.height) - MIN_VISIBLE_SIDE) / 2)
}
internal data class AssemblyPage(val ref: PageRef?, val rotation: Int = 0, val crop: PageCrop = PageCrop(),
    val resize: PageResize? = null, val blank: Paper? = null) {
    fun wire() = intArrayOf(ref?.document ?: -1, ref?.page ?: 0, rotation, crop.left, crop.top, crop.right,
        crop.bottom, resize?.paper?.width ?: blank?.width ?: 0, resize?.paper?.height ?: blank?.height ?: 0,
        resize?.margin ?: 0, resize?.let { it.mode.ordinal + 1 } ?: 0)
}

internal data class PagePlan(val pages: List<PageRef>, val rotation: Int = 0, val assembly: List<AssemblyPage>? = null,
    val compression: CompressionSettings? = null, val edits: List<PdfEdit>? = null, val layers: List<OcrLayer>? = null,
    val content: List<ContentChange>? = null, val security: Operation.Security? = null) {
    val mode get() = when {
        security != null -> 10
        content != null -> 9
        layers != null -> 8
        edits != null -> 7
        compression != null -> 4
        assembly != null -> 3
        rotation != 0 -> 2
        else -> 1
    }
    val outputCount get() = assembly?.size ?: pages.size
    fun wire() = security?.let { intArrayOf(it.action, it.permissions) } ?: content?.let(::contentWire) ?: layers?.let(::ocrLayerWire) ?: edits?.let(::editWire) ?: compression?.wire() ?: IntArray(pages.size * 2).apply {
        pages.forEachIndexed { index, ref ->
            this[index * 2] = ref.document
            this[index * 2 + 1] = ref.page
        }
    }.let { pairs ->
        val layout = assembly ?: return@let pairs
        IntArray(layout.size * ASSEMBLY_STRIDE).apply {
            layout.forEachIndexed { index, page -> page.wire().copyInto(this, index * ASSEMBLY_STRIDE) }
        }
    }
}

internal sealed interface Operation {
    data class Merge(val order: List<PageRef>) : Operation
    data class Extract(val pages: List<Int>) : Operation
    data class Split(val boundaries: List<Int>) : Operation
    data class SplitRanges(val ranges: List<IntRange>) : Operation
    data class Rotate(val pages: List<Int>, val degrees: Int) : Operation
    data class Delete(val pages: List<Int>) : Operation
    data class Reorder(val order: List<Int>) : Operation
    data class Duplicate(val pages: List<Int>) : Operation
    data class Assemble(val pages: List<AssemblyPage>) : Operation
    data class Compress(val request: CompressionRequest) : Operation
    data class Edit(val changes: List<PdfEdit>) : Operation
    data class AddOcrLayer(val layers: List<OcrLayer>) : Operation
    data class Security(val action: Int, val permissions: Int) : Operation
    data class EditContent(val changes: List<ContentChange>, val importedImage: Boolean = false) : Operation
}

internal fun Operation.plan(counts: List<Int>): List<PagePlan> {
    fun check(ok: Boolean) { if (!ok) fail(StructuralError.INVALID_REQUEST) }
    check(counts.size in 1..MAX_INPUTS && counts.all { it in 1..MAX_PAGES } && counts.sum() <= MAX_PAGES)
    val total = counts.first()
    if (this !is Operation.Merge && this !is Operation.Assemble && this !is Operation.EditContent) check(counts.size == 1)
    fun valid(pages: List<Int>) = pages.size in 1..MAX_PAGES && pages.all { it in 0 until total }
    fun pagePlan(pages: List<Int>, angle: Int = 0) = PagePlan(pages.map { PageRef(0, it) }, angle)
    return when (this) {
        is Operation.Security -> {
            check(action in 0..2 && permissions in 0..3)
            listOf(PagePlan((0 until total).map { PageRef(0, it) }, security = this))
        }
        is Operation.EditContent -> {
            check(if (importedImage) counts.size == 2 && counts[1] == 1 else counts.size == 1)
            check(changes.all { it.page in 0 until total })
            contentWire(changes)
            listOf(PagePlan((0 until total).map { PageRef(0, it) }, content = changes.toList()))
        }
        is Operation.AddOcrLayer -> {
            check(layers.all { it.page in 0 until total })
            ocrLayerWire(layers)
            listOf(PagePlan((0 until total).map { PageRef(0, it) }, layers = layers.toList()))
        }
        is Operation.Edit -> {
            check(changes.all { it.page in 0 until total })
            editWire(changes)
            listOf(PagePlan((0 until total).map { PageRef(0, it) }, edits = changes.toList()))
        }
        is Operation.Compress -> {
            check(request.valid())
            listOf(PagePlan((0 until total).map { PageRef(0, it) }, compression = request.settings))
        }
        is Operation.Assemble -> {
            check(pages.size in 1..MAX_PAGES)
            pages.forEach {
                val ref = it.ref
                check(it.rotation in listOf(0, 90, 180, 270) && it.crop.valid() && it.resize?.valid() != false)
                if (ref == null) {
                    check(it.blank?.valid() == true && it.resize == null &&
                        it.crop.visible(it.blank.rotated(it.rotation)).let { size ->
                            size.width >= MIN_VISIBLE_SIDE && size.height >= MIN_VISIBLE_SIDE
                        })
                } else check(it.blank == null && ref.document in counts.indices && ref.page in 0 until counts[ref.document])
            }
            listOf(PagePlan(emptyList(), assembly = pages.toList()))
        }
        is Operation.Merge -> {
            check(counts.size >= 2 && order.size in 1..MAX_PAGES)
            check(order.all { it.document in counts.indices && it.page in 0 until counts[it.document] })
            listOf(PagePlan(order.toList()))
        }
        is Operation.Extract -> {
            check(valid(pages) && pages.toSet().size == pages.size)
            listOf(pagePlan(pages))
        }
        is Operation.Split -> {
            check(boundaries.size in 1 until MAX_OUTPUTS && boundaries.all { it in 1 until total })
            check(boundaries.zipWithNext().all { (left, right) -> left < right })
            (listOf(0) + boundaries + total).zipWithNext { start, end -> pagePlan((start until end).toList()) }
        }
        is Operation.SplitRanges -> {
            check(ranges.size in 1..MAX_OUTPUTS)
            val used = BooleanArray(total)
            ranges.map { range ->
                check(!range.isEmpty() && range.first in 0 until total && range.last in 0 until total)
                check(range.none { used[it] })
                range.forEach { used[it] = true }
                pagePlan(range.toList())
            }
        }
        is Operation.Rotate -> {
            check(degrees in listOf(90, 180, 270) && valid(pages) && pages.toSet().size == pages.size)
            listOf(pagePlan(pages, degrees))
        }
        is Operation.Delete -> {
            check(valid(pages) && pages.toSet().size == pages.size && pages.size < total)
            val removed = pages.toSet()
            listOf(pagePlan((0 until total).filterNot { it in removed }))
        }
        is Operation.Reorder -> {
            check(valid(order) && order.size == total && order.toSet().size == total)
            listOf(pagePlan(order))
        }
        is Operation.Duplicate -> {
            check(valid(pages) && pages.size <= MAX_PAGES - total)
            val copies = pages.groupingBy { it }.eachCount()
            listOf(pagePlan((0 until total).flatMap { page -> List(1 + (copies[page] ?: 0)) { page } }))
        }
    }
}

internal data class StructuralReport(
    val error: StructuralError, val pages: Int, val features: Int,
    val openMs: Int = 0, val writeMs: Int = 0, val validateMs: Int = 0,
    val images: ImageInventory? = null,
) {
    val hasNonstandardUserUnit: Boolean get() = (images?.graphics ?: 0) and 1024 != 0
    fun requireSuccess(): StructuralReport {
        if (error != StructuralError.SUCCESS) fail(error)
        return this
    }

    companion object {
        fun read(values: IntArray?): StructuralReport {
            if (values == null || values.size !in setOf(6, 15)) fail(StructuralError.WORKER)
            val error = StructuralError.entries.getOrNull(values[0]) ?: fail(StructuralError.WORKER)
            if (values[1] !in 0..MAX_PAGES || values[2] !in 0..1023 || values.drop(3).any { it < 0 } ||
                (error == StructuralError.SUCCESS && values[1] == 0)) fail(StructuralError.WORKER)
            val inventory = if (values.size == 15) ImageInventory(values[6], values[7], values[8], values[9], values[10],
                values[11], values[12], values[13], values[14]) else null
            return StructuralReport(error, values[1], values[2], values[3], values[4], values[5], inventory)
        }
    }
}

internal fun deadlineSeconds(bytes: Long): Int = (30 + bytes.coerceIn(0, MAX_BYTES) / (2 * 1024 * 1024)).toInt()
