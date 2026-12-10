package com.simplecraft.pdfcraft.structural

internal sealed interface AssemblyOrigin {
    data class Source(val key: Int, val index: Int) : AssemblyOrigin
    data class Blank(val paper: Paper) : AssemblyOrigin
}

internal data class LogicalPage(val id: Long, val origin: AssemblyOrigin, val rotation: Int = 0,
    val crop: PageCrop = PageCrop(), val resize: PageResize? = null) {
    fun rotated(degrees: Int) = copy(rotation = (rotation + degrees) % 360, crop = crop.rotated(degrees))

    fun output(documents: Map<Int, Int>): AssemblyPage = when (val source = origin) {
        is AssemblyOrigin.Source -> AssemblyPage(PageRef(documents.getValue(source.key), source.index), rotation, crop, resize)
        is AssemblyOrigin.Blank -> AssemblyPage(null, rotation, crop, blank = source.paper)
    }
}

internal enum class SelectionMode { ALL, NONE, INVERT, ODD, EVEN }

internal class PageAssembly(initialSource: Int, count: Int) {
    init { require(count in 1..MAX_PAGES) }

    private data class Snapshot(val pages: List<LogicalPage>, val selected: Set<Long>)
    private var nextId = 0L
    private val initial = List(count) { LogicalPage(nextId++, AssemblyOrigin.Source(initialSource, it)) }
    private var clean = initial
    private var state = Snapshot(initial, emptySet())
    private val undo = ArrayDeque<Snapshot>()
    private val redo = ArrayDeque<Snapshot>()

    val pages get() = state.pages
    val selected get() = state.selected
    val dirty get() = pages != clean
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun markSaved(saved: List<LogicalPage>) { clean = saved }

    fun toggle(id: Long) {
        if (pages.none { it.id == id }) return
        state = state.copy(selected = if (id in selected) selected - id else selected + id)
    }

    fun select(mode: SelectionMode) {
        state = state.copy(selected = when (mode) {
            SelectionMode.NONE -> emptySet()
            SelectionMode.ALL -> pages.mapTo(linkedSetOf(), LogicalPage::id)
            SelectionMode.INVERT -> pages.mapNotNullTo(linkedSetOf()) { it.id.takeUnless(selected::contains) }
            SelectionMode.ODD, SelectionMode.EVEN -> pages.mapIndexedNotNull { index, page ->
                page.id.takeIf { index % 2 == if (mode == SelectionMode.ODD) 0 else 1 }
            }.toSet()
        })
    }

    fun select(ranges: List<IntRange>) {
        state = state.copy(selected = ranges.flatMap { range -> range.map { pages[it].id } }.toSet())
    }

    fun moveRelative(ids: Set<Long>, target: Long, after: Boolean): Boolean {
        if (target in ids) return false
        val targetIndex = pages.filterNot { it.id in ids }.indexOfFirst { it.id == target }
        return targetIndex >= 0 && move(ids, targetIndex + if (after) 1 else 0)
    }

    // Destination is a zero-based insertion slot after removing the moving pages.
    fun move(ids: Set<Long>, slot: Int): Boolean {
        val (group, other) = pages.partition { it.id in ids }
        if (group.isEmpty() || slot !in 0..other.size) return false
        return change(other.toMutableList().apply { addAll(slot, group) })
    }

    fun step(ids: Set<Long>, offset: Int): Boolean {
        val first = pages.indexOfFirst { it.id in ids }
        val remaining = pages.count { it.id !in ids }
        return first >= 0 && remaining > 0 && move(ids, (first + offset).coerceIn(0, remaining))
    }

    fun insert(origins: List<AssemblyOrigin>, slot: Int): Boolean {
        if (origins.isEmpty() || origins.size > MAX_PAGES - pages.size || slot !in 0..pages.size) return false
        val added = origins.map { LogicalPage(nextId++, it) }
        return change(pages.toMutableList().apply { addAll(slot, added) }, added.mapTo(linkedSetOf(), LogicalPage::id))
    }

    fun delete(): Boolean = change(pages.filterNot { it.id in selected })

    fun duplicate(count: Int): Boolean {
        if (selected.isEmpty() || count !in 1..5 || selected.size * count > MAX_PAGES - pages.size) return false
        val duplicates = mutableSetOf<Long>()
        val order = buildList {
            for (page in pages) {
                add(page)
                if (page.id in selected) repeat(count) { add(page.copy(id = nextId++).also { duplicates.add(it.id) }) }
            }
        }
        return change(order, duplicates)
    }

    fun reverse(selectionOnly: Boolean): Boolean {
        if (!selectionOnly) return change(pages.reversed())
        val reversed = pages.filter { it.id in selected }.asReversed().iterator()
        return change(pages.map { if (it.id in selected) reversed.next() else it })
    }

    fun replace(ids: Set<Long>, transform: (LogicalPage) -> LogicalPage): Boolean =
        change(pages.map { if (it.id in ids) transform(it) else it })

    fun undo() {
        if (undo.isEmpty()) return
        redo.addLast(state)
        state = undo.removeLast()
    }

    fun redo() {
        if (redo.isEmpty()) return
        undo.addLast(state)
        state = redo.removeLast()
    }

    private fun change(order: List<LogicalPage>, selection: Set<Long> = selected): Boolean {
        if (order.isEmpty() || order.size > MAX_PAGES || order == pages) return false
        if (undo.size == 20) undo.removeFirst()
        undo.addLast(state)
        redo.clear()
        state = Snapshot(order, order.mapNotNullTo(linkedSetOf()) { it.id.takeIf(selection::contains) })
        return true
    }
}
