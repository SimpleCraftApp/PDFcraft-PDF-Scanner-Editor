package com.simplecraft.pdfcraft.documents

import com.simplecraft.pdfcraft.reader.ReadingPosition

internal interface DocumentStore {
    fun roots(): List<FolderRecord>
    fun folder(id: String): FolderRecord?
    fun folders(parent: String, limit: Int, offset: Int): DirectoryPage
    fun saveRoot(folder: FolderRecord)
    fun saveBatch(folders: List<FolderRecord>, documents: List<DocumentRecord>, token: String)
    fun finishScan(source: String, token: String)
    fun setSourceStatus(source: String, status: Availability)
    fun upsert(document: DocumentRecord, opened: Long? = null)
    fun updateLocation(location: Location)
    fun find(id: String): DocumentRecord?
    fun alternatives(id: String): List<Location>
    fun directLocations(offset: Int, limit: Int): List<Location>
    fun query(query: DocumentQuery): DocumentPage
    fun readingPosition(id: String): ReadingPosition? = null
    fun saveReadingPosition(id: String, position: ReadingPosition, time: Long) = Unit
    fun bookmarks(id: String): List<ReadingBookmark> = emptyList()
    fun addBookmark(id: String, page: Int, fraction: Float, label: String, time: Long): Boolean = false
    fun nameBookmark(id: String, bookmark: Long, label: String) = Unit
    fun deleteBookmarks(id: String, ids: Set<Long>) = Unit
}
