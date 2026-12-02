package com.simplecraft.pdfcraft.documents

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import java.util.Locale

internal class SqliteDocumentStore(context: Context, name: String = "documents.db") :
    SQLiteOpenHelper(context, context.noBackupFilesDir.resolve(name).absolutePath, null, 1), DocumentStore {

    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE documents (
                id TEXT PRIMARY KEY NOT NULL,
                name TEXT NOT NULL,
                search_name TEXT NOT NULL,
                mime TEXT,
                bytes INTEGER,
                modified INTEGER,
                opened INTEGER,
                favourite INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE locations (
                doc TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                uri TEXT NOT NULL,
                provider TEXT,
                origin TEXT NOT NULL,
                grant_kind TEXT NOT NULL,
                availability TEXT NOT NULL,
                source TEXT NOT NULL,
                parent TEXT NOT NULL,
                seen TEXT NOT NULL,
                PRIMARY KEY (doc, source, uri)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE folders (
                id TEXT PRIMARY KEY NOT NULL,
                uri TEXT NOT NULL,
                name TEXT NOT NULL,
                source TEXT NOT NULL,
                parent TEXT NOT NULL,
                availability TEXT NOT NULL,
                seen TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX documents_name ON documents(search_name, id)")
        db.execSQL("CREATE INDEX documents_modified ON documents(modified, id)")
        db.execSQL("CREATE INDEX documents_size ON documents(bytes, id)")
        db.execSQL("CREATE INDEX documents_opened ON documents(opened, id)")
        db.execSQL("CREATE INDEX locations_source ON locations(source, seen)")
        db.execSQL("CREATE INDEX locations_parent ON locations(parent, doc)")
        db.execSQL("CREATE INDEX folders_source ON folders(source, seen)")
        db.execSQL("CREATE INDEX folders_parent ON folders(parent, name, id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        error("Missing document index migration from $oldVersion to $newVersion")
    }

    override fun roots(): List<FolderRecord> =
        readableDatabase.rawQuery("SELECT * FROM folders WHERE parent = '' ORDER BY name, id", null).use {
            buildList { while (it.moveToNext()) add(it.folder()) }
        }

    override fun folder(id: String): FolderRecord? =
        readableDatabase.rawQuery("SELECT * FROM folders WHERE id = ?", arrayOf(id)).use {
            if (it.moveToFirst()) it.folder() else null
        }

    override fun folders(parent: String, limit: Int, offset: Int): DirectoryPage =
        readableDatabase.transaction(exclusive = false) {
            val total = rawQuery("SELECT count(*) FROM folders WHERE parent = ?", arrayOf(parent)).use {
                it.moveToFirst()
                it.getInt(0)
            }
            val rows = rawQuery(
                "SELECT * FROM folders WHERE parent = ? ORDER BY name COLLATE NOCASE, id LIMIT ? OFFSET ?",
                arrayOf(parent, limit.coerceIn(1, PAGE_SIZE).toString(), offset.coerceAtLeast(0).toString()),
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.folder()) }
            }
            DirectoryPage(rows, total)
        }

    override fun saveRoot(folder: FolderRecord) = write { putFolder(folder, "") }

    override fun saveBatch(folders: List<FolderRecord>, documents: List<DocumentRecord>, token: String) = write {
        folders.forEach { putFolder(it, token) }
        documents.forEach { putDocument(it, null, token) }
    }

    override fun finishScan(source: String, token: String) = write {
        execSQL("UPDATE locations SET availability = 'MISSING' WHERE source = ? AND seen != ?", arrayOf(source, token))
        delete("folders", "source = ? AND seen != ? AND parent != ''", arrayOf(source, token))
        // Keep opened/favourited records for a truthful unavailable entry in history.
        execSQL("""
            DELETE FROM documents
            WHERE opened IS NULL AND favourite = 0 AND EXISTS (
                SELECT 1 FROM locations WHERE doc = documents.id AND source = ? AND seen != ?
            ) AND NOT EXISTS (
                SELECT 1 FROM locations WHERE doc = documents.id AND availability != 'MISSING'
            )
        """.trimIndent(), arrayOf(source, token))
    }

    override fun setSourceStatus(source: String, status: Availability) = write {
        val values = ContentValues().apply { put("availability", status.name) }
        update("locations", values, "source = ?", arrayOf(source))
        update("folders", values, "source = ?", arrayOf(source))
    }

    override fun upsert(document: DocumentRecord, opened: Long?) = write { putDocument(document, opened, null) }

    override fun updateLocation(location: Location) = write {
        val values = ContentValues().apply { put("availability", location.availability.name) }
        update("locations", values, "doc = ? AND source = ? AND uri = ?", arrayOf(location.id, location.source, location.uri))
    }

    override fun find(id: String): DocumentRecord? =
        readableDatabase.rawQuery("$select WHERE d.id = ?", arrayOf(id)).use {
            if (it.moveToFirst()) it.document() else null
        }

    override fun alternatives(id: String): List<Location> =
        readableDatabase.rawQuery("SELECT * FROM locations WHERE doc = ? ORDER BY $priority", arrayOf(id)).use {
            buildList { while (it.moveToNext()) add(it.location()) }
        }

    override fun directLocations(offset: Int, limit: Int): List<Location> =
        readableDatabase.rawQuery(
            "SELECT * FROM locations WHERE source = '' AND grant_kind != 'PRIVATE' ORDER BY doc, uri LIMIT ? OFFSET ?",
            arrayOf(limit.coerceIn(1, PAGE_SIZE).toString(), offset.coerceAtLeast(0).toString()),
        ).use {
            buildList { while (it.moveToNext()) add(it.location()) }
        }

    override fun query(query: DocumentQuery): DocumentPage {
        val args = mutableListOf<String>()
        val conditions = mutableListOf<String>()
        when (query.mode) {
            ViewMode.ALL -> Unit
            ViewMode.RECENT -> conditions += "d.opened IS NOT NULL"
            ViewMode.FOLDER -> {
                conditions += "EXISTS (SELECT 1 FROM locations f WHERE f.doc = d.id AND f.parent = ? AND f.availability != 'MISSING')"
                args += query.folder
            }
        }
        if (query.search.isNotBlank()) {
            conditions += "d.search_name LIKE ? ESCAPE '\\'"
            args += searchPattern(query.search)
        }
        val where = if (conditions.isEmpty()) "" else " WHERE " + conditions.joinToString(" AND ")
        val column = when (query.order) {
            DocumentOrder.NAME -> "d.search_name"
            DocumentOrder.MODIFIED -> "d.modified"
            DocumentOrder.SIZE -> "d.bytes"
        }
        val direction = if (query.descending) "DESC" else "ASC"
        val order = when {
            query.mode == ViewMode.RECENT -> "d.opened DESC, d.id"
            query.order == DocumentOrder.NAME -> "$column $direction, d.id"
            else -> "$column IS NULL, $column $direction, d.id"
        }
        return readableDatabase.transaction(exclusive = false) {
            val total = rawQuery("SELECT count(*) FROM documents d$where", args.toTypedArray()).use {
                it.moveToFirst()
                it.getInt(0)
            }
            val records = rawQuery(
                "$select WHERE d.id IN (SELECT d.id FROM documents d$where ORDER BY $order LIMIT ? OFFSET ?) ORDER BY $order",
                (args + query.limit.coerceIn(1, PAGE_SIZE).toString() + query.offset.coerceAtLeast(0).toString()).toTypedArray(),
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.document()) }
            }
            DocumentPage(records, total)
        }
    }

    private fun SQLiteDatabase.putFolder(folder: FolderRecord, token: String) {
        val values = ContentValues().apply {
            put("id", folder.id)
            put("uri", folder.uri)
            put("name", folder.name)
            put("source", folder.source)
            put("parent", folder.parent)
            put("availability", folder.availability.name)
            put("seen", token)
        }
        if (insertWithOnConflict("folders", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
            update("folders", values, "id = ?", arrayOf(folder.id))
        }
    }

    private fun SQLiteDatabase.putDocument(record: DocumentRecord, opened: Long?, token: String?) {
        val location = record.location
        val metadata = record.metadata
        val searchName = metadata.name.lowercase(Locale.ROOT)
        val values = ContentValues().apply {
            put("id", record.id)
            put("name", metadata.name)
            put("search_name", searchName)
            put("mime", metadata.mime)
            put("bytes", metadata.bytes)
            put("modified", metadata.modified)
            if (opened != null) put("opened", opened)
        }
        if (insertWithOnConflict("documents", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
            execSQL(
                """
                UPDATE documents SET name = ?, search_name = ?, mime = ?, bytes = ?, modified = ?,
                    opened = coalesce(?, opened)
                WHERE id = ? AND (name IS NOT ? OR mime IS NOT ? OR bytes IS NOT ? OR modified IS NOT ? OR ? IS NOT NULL)
                """.trimIndent(),
                arrayOf<Any?>(metadata.name, searchName, metadata.mime, metadata.bytes, metadata.modified, opened, record.id,
                    metadata.name, metadata.mime, metadata.bytes, metadata.modified, opened),
            )
        }
        val link = ContentValues().apply {
            put("doc", record.id)
            put("uri", location.uri)
            put("provider", location.provider)
            put("origin", location.origin.name)
            put("grant_kind", location.grant.name)
            put("availability", location.availability.name)
            put("source", location.source)
            put("parent", location.parent)
            put("seen", token.orEmpty())
        }
        if (insertWithOnConflict("locations", null, link, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
            execSQL("""
                UPDATE locations SET provider = ?, origin = CASE WHEN grant_kind = 'PERSISTED' AND ? = 'TEMPORARY' THEN origin ELSE ? END,
                    grant_kind = CASE WHEN grant_kind = 'PERSISTED' AND ? = 'TEMPORARY' THEN grant_kind ELSE ? END,
                    availability = ?, parent = ?, seen = coalesce(?, seen) WHERE doc = ? AND source = ? AND uri = ?
            """.trimIndent(), arrayOf(location.provider, location.grant.name, location.origin.name, location.grant.name,
                location.grant.name, location.availability.name, location.parent, token, record.id, location.source, location.uri))
        }
    }

    private inline fun write(block: SQLiteDatabase.() -> Unit) =
        writableDatabase.transaction(exclusive = false, body = block)

    private fun Cursor.folder() = FolderRecord(
        getString(getColumnIndexOrThrow("id")),
        getString(getColumnIndexOrThrow("uri")),
        getString(getColumnIndexOrThrow("name")),
        getString(getColumnIndexOrThrow("source")),
        getString(getColumnIndexOrThrow("parent")),
        Availability.valueOf(getString(getColumnIndexOrThrow("availability"))),
    )

    private fun Cursor.location() = Location(
        id = getString(getColumnIndexOrThrow("doc")),
        uri = getString(getColumnIndexOrThrow("uri")),
        provider = getString(getColumnIndexOrThrow("provider")),
        origin = Origin.valueOf(getString(getColumnIndexOrThrow("origin"))),
        grant = Grant.valueOf(getString(getColumnIndexOrThrow("grant_kind"))),
        availability = Availability.valueOf(getString(getColumnIndexOrThrow("availability"))),
        source = getString(getColumnIndexOrThrow("source")),
        parent = getString(getColumnIndexOrThrow("parent")),
    )

    private fun Cursor.document() = DocumentRecord(
        location = location(),
        metadata = Metadata(
            getString(getColumnIndexOrThrow("name")),
            getString(getColumnIndexOrThrow("mime")),
            longOrNull("bytes"),
            longOrNull("modified"),
        ),
        lastOpened = longOrNull("opened"),
        favourite = getInt(getColumnIndexOrThrow("favourite")) != 0,
    )

    private fun Cursor.longOrNull(name: String): Long? =
        getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }

    private companion object {
        const val priority = """
            CASE availability WHEN 'AVAILABLE' THEN 0 WHEN 'UNREACHABLE' THEN 1 WHEN 'REVOKED' THEN 2 ELSE 3 END,
            CASE grant_kind WHEN 'PRIVATE' THEN 0 WHEN 'PERSISTED' THEN 1 ELSE 2 END, uri
        """
        const val select = """
            SELECT d.name, d.mime, d.bytes, d.modified, d.opened, d.favourite, l.*
            FROM documents d JOIN locations l ON l.rowid = (
                SELECT rowid FROM locations WHERE doc = d.id ORDER BY $priority LIMIT 1
            )
        """
    }
}
