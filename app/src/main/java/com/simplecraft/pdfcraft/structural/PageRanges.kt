package com.simplecraft.pdfcraft.structural

internal enum class Manipulation(val title: String, val suffix: String) {
    MERGE("Merge PDFs", ""), SPLIT("Split PDF", "_part"), EXTRACT("Extract pages", "_extracted"),
    ROTATE("Rotate pages", "_rotated"), DELETE("Delete pages", "_modified"), DUPLICATE("Duplicate pages", "_duplicated"),
    ORGANISE("Organise pages", "_organised"), COMPRESS("Compress PDF", "_compressed")
}

internal class RangeError(message: String) : IllegalArgumentException(message)

internal fun pageRanges(expression: String, pages: Int): List<IntRange> {
    if (pages !in 1..MAX_PAGES || expression.length > 150_000) throw RangeError("The page list is too large.")
    if (expression.isBlank()) throw RangeError("Enter at least one page or range.")
    val visited = BooleanArray(pages)
    val result = ArrayList<IntRange>()
    fun number(value: String): Int {
        val text = value.trim()
        if (text.isEmpty() || text.any { it !in '0'..'9' }) throw RangeError("Use page numbers and ranges such as 1–3, 5.")
        val index = text.toIntOrNull() ?: throw RangeError("A page number is too large.")
        if (index !in 1..pages) throw RangeError("Enter page numbers from 1 to $pages.")
        return index - 1
    }
    for (group in expression.replace('–', '-').splitToSequence(',')) {
        val dash = group.indexOf('-')
        val first = number(if (dash == -1) group else group.substring(0, dash))
        val last = if (dash == -1) first else number(group.substring(dash + 1))
        if (first > last) throw RangeError("The start of a range must come before its end.")
        for (index in first..last) {
            if (visited[index]) throw RangeError("Page ${index + 1} appears more than once.")
            visited[index] = true
        }
        result += first..last
    }
    return result
}

internal fun fixedRanges(pages: Int, each: Int): List<IntRange> {
    if (each !in 1..pages) throw RangeError("Enter a group size from 1 to $pages.")
    if ((pages - 1) / each + 1 > MAX_OUTPUTS) throw RangeError("A split can create up to $MAX_OUTPUTS files.")
    return (0 until pages step each).map { it until minOf(it + each, pages) }
}

internal fun outputNames(base: String, outputs: Int): List<String> {
    if (outputs !in 1..MAX_OUTPUTS) throw RangeError("Choose between 1 and $MAX_OUTPUTS output files.")
    val stem = base.trim().let { if (it.endsWith(".pdf", ignoreCase = true)) it.dropLast(4) else it }
    val names = if (outputs == 1) listOf("$stem.pdf")
        else List(outputs) { "${stem}_${(it + 1).toString().padStart(3, '0')}.pdf" }
    try { validateNames(names) } catch (_: StructuralException) { throw RangeError("Use a valid PDF filename up to 84 characters.") }
    return names
}
