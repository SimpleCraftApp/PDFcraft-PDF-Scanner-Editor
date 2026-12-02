package com.simplecraft.pdfcraft.ui.shell

internal enum class FileFilter(val label: String, val emptyTitle: String) {
    ALL("All", "No documents yet"),
    RECENT("Recent", "No recent documents"),
    FAVOURITES("Favourites", "No favourites yet"),
    FOLDERS("Folders", "No folders yet"),
    COLLECTIONS("Collections", "No collections yet"),
}

internal enum class FileSort(val label: String) { NAME("Name"), RECENT("Last opened"), SIZE("File size") }

internal data class DocumentSummary(
    val id: String,
    val filename: String,
    val thumbnail: android.net.Uri? = null,
    val fileSizeBytes: Long? = null,
    val pageCount: Int? = null,
    val lastOpenedMillis: Long? = null,
    val favourite: Boolean = false,
)

internal sealed interface DocumentsState {
    data object Loading : DocumentsState
    data class Error(val message: String) : DocumentsState
    data class Ready(val documents: List<DocumentSummary>) : DocumentsState
}

internal val InitialDocuments = DocumentsState.Ready(emptyList())

internal fun List<DocumentSummary>.forDisplay(filter: FileFilter, query: String, sort: FileSort): List<DocumentSummary> {
    val matches = filter { document ->
        document.filename.contains(query.trim(), ignoreCase = true) && when (filter) {
            FileFilter.ALL -> true
            FileFilter.RECENT -> document.lastOpenedMillis != null
            FileFilter.FAVOURITES -> document.favourite
            FileFilter.FOLDERS, FileFilter.COLLECTIONS -> false
        }
    }
    return when (sort) {
        FileSort.NAME -> matches.sortedBy { it.filename.lowercase() }
        FileSort.RECENT -> matches.sortedByDescending { it.lastOpenedMillis }
        FileSort.SIZE -> matches.sortedByDescending { it.fileSizeBytes }
    }
}
