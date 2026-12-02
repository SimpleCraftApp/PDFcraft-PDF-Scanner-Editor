package com.simplecraft.pdfcraft.documents

internal const val MAX_BATCH = 100
internal data class CollectionRecord(val id: Long, val name: String, val count: Int = 0)
internal data class DocumentAnnotations(val collections: List<CollectionRecord>, val tags: List<String>)
internal enum class FileOperation(val label: String) {
    RENAME("Rename"), COPY("Copy"), MOVE("Move"), DELETE("Delete permanently"),
}
internal data class OperationIssue(val name: String, val message: String)
internal data class OperationReport(
    val requested: Int,
    val processed: Int = 0,
    val completed: Int = 0,
    val issues: List<OperationIssue> = emptyList(),
    val running: Boolean = false,
    val cancelled: Boolean = false,
)
internal data class DuplicateReport(
    val groups: List<List<DocumentRecord>> = emptyList(),
    val examined: Int = 0,
    val skipped: Int = 0,
    val limited: Boolean = false,
    val running: Boolean = false,
    val cancelled: Boolean = false,
)
internal data class RenamePlan(val prefix: String = "", val suffix: String = "", val find: String = "",
    val replace: String = "", val number: Boolean = false) {
    fun preview(names: List<String>): List<String> = names.mapIndexed { index, name ->
        val stem = if (name.endsWith(".pdf", true)) name.dropLast(4) else name
        val replaced = if (find.isEmpty()) stem else stem.replace(find, replace)
        val serial = if (number) "${(index + 1).toString().padStart(names.size.toString().length, '0')}-" else ""
        "$serial$prefix$replaced$suffix.pdf"
    }
}

internal fun validFileName(name: String): Boolean =
    name.isNotBlank() && name == name.trim() && name != "." && name != ".." &&
        name.toByteArray(Charsets.UTF_8).size <= 240 &&
        name.none { it in "/\\:*?\"<>|" || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

internal fun validPdfName(name: String): Boolean = validFileName(name) &&
    name.endsWith(".pdf", true) && name.dropLast(4).isNotBlank()

internal fun metadataLabel(label: String): String? =
    label.trim().takeIf { it.isNotEmpty() && it.length <= 80 &&
        it.none { ch -> ch.isISOControl() || Character.getType(ch) == Character.FORMAT.toInt() } }

internal fun unusedPdfName(name: String, taken: Set<String>, keepBoth: Boolean): String? {
    if (!validPdfName(name)) return null
    if (indexText(name) !in taken) return name
    if (!keepBoth) return null
    for (attempt in 2..1000) {
        val candidate = "${name.dropLast(4)} ($attempt).pdf"
        if (!validPdfName(candidate)) return null
        if (indexText(candidate) !in taken) return candidate
    }
    return null
}

internal data class VisibleSelection(val ids: Set<String> = emptySet()) {
    fun toggle(id: String, visible: Set<String>): VisibleSelection =
        if (id !in visible) this else VisibleSelection(if (id in ids) ids - id else (ids + id).take(MAX_BATCH).toSet())
    fun visibleOnly(visible: Set<String>) = VisibleSelection(ids.intersect(visible))
    companion object {
        fun all(visible: Set<String>) = VisibleSelection(visible.take(MAX_BATCH).toSet())
    }
}
