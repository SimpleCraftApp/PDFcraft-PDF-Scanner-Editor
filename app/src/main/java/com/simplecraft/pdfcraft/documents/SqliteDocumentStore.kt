package com.simplecraft.pdfcraft.documents

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import com.simplecraft.pdfcraft.reader.PageFit
import com.simplecraft.pdfcraft.reader.ReadingMode
import com.simplecraft.pdfcraft.reader.ReadingPosition

internal class SqliteDocumentStore(context: Context, name: String = "documents.db") :
    SQLiteOpenHelper(context, context.noBackupFilesDir.resolve(name).absolutePath, null, 4), DocumentStore {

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
        createManagementSchema(db, backfillSearch = false)
        createReaderSchema(db)
        createBookmarkSchema(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..3 && newVersion == 4) { "Missing document index migration" }
        if (oldVersion == 1) createManagementSchema(db, backfillSearch = true)
        if (oldVersion < 3) createReaderSchema(db)
        createBookmarkSchema(db)
    }

    private fun createReaderSchema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE reading_positions (doc TEXT PRIMARY KEY REFERENCES documents(id) ON DELETE CASCADE, page INTEGER NOT NULL, fraction REAL NOT NULL, mode TEXT NOT NULL, fit TEXT NOT NULL, updated INTEGER NOT NULL)")
    }

    private fun createBookmarkSchema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE reading_bookmarks (id INTEGER PRIMARY KEY, doc TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE, page INTEGER NOT NULL, fraction REAL NOT NULL, label TEXT NOT NULL, created INTEGER NOT NULL, UNIQUE(doc, page))")
    }

    override fun bookmarks(id: String): List<ReadingBookmark> = readableDatabase.rawQuery(
        "SELECT id, page, fraction, label, created FROM reading_bookmarks WHERE doc = ? ORDER BY page LIMIT 128", arrayOf(id),
    ).use { rows -> buildList {
        while (rows.moveToNext()) add(ReadingBookmark(rows.getLong(0), rows.getInt(1), rows.getFloat(2),
            rows.getString(3), rows.getLong(4)))
    } }

    override fun addBookmark(id: String, page: Int, fraction: Float, label: String, time: Long): Boolean = writableDatabase.transaction {
        if (page < 0 || !fraction.isFinite() || fraction !in 0f..0.99f || label.length > 80) return@transaction false
        compileStatement("""
            INSERT OR IGNORE INTO reading_bookmarks(doc,page,fraction,label,created)
            SELECT id, ?, ?, ?, ? FROM documents WHERE id = ? AND hidden = 0
            AND (SELECT count(*) FROM reading_bookmarks WHERE doc = ?) < 128
            AND (SELECT count(*) FROM reading_bookmarks) < 4096
        """.trimIndent()).use {
            it.bindLong(1, page.toLong())
            it.bindDouble(2, fraction.toDouble())
            it.bindString(3, label)
            it.bindLong(4, time)
            it.bindString(5, id)
            it.bindString(6, id)
            it.executeInsert() != -1L
        }
    }

    override fun nameBookmark(id: String, bookmark: Long, label: String) = write {
        execSQL("UPDATE reading_bookmarks SET label = ? WHERE doc = ? AND id = ?",
            arrayOf<Any>(label.take(80), id, bookmark))
    }

    override fun deleteBookmarks(id: String, ids: Set<Long>) = write {
        ids.take(128).forEach { delete("reading_bookmarks", "doc = ? AND id = ?", arrayOf(id, it.toString())) }
    }

    override fun readingPosition(id: String): ReadingPosition? = readableDatabase.rawQuery(
        "SELECT page, fraction, mode, fit FROM reading_positions WHERE doc = ?", arrayOf(id),
    ).use {
        if (!it.moveToFirst()) null else ReadingPosition(it.getInt(0), it.getFloat(1),
            ReadingMode.entries.firstOrNull { mode -> mode.name == it.getString(2) } ?: ReadingMode.VERTICAL,
            PageFit.entries.firstOrNull { fit -> fit.name == it.getString(3) } ?: PageFit.PAGE)
    }

    override fun saveReadingPosition(id: String, position: ReadingPosition, time: Long) = write {
        execSQL("INSERT OR REPLACE INTO reading_positions SELECT id, ?, ?, ?, ?, ? FROM documents WHERE id = ? AND hidden = 0 AND opened IS NOT NULL AND NOT EXISTS(SELECT 1 FROM reading_positions WHERE doc = ? AND updated > ?)",
            arrayOf<Any>(position.page, position.fraction, position.mode.name, position.fit.name, time, id, id, time))
        execSQL("DELETE FROM reading_positions WHERE doc IN (SELECT doc FROM reading_positions ORDER BY updated DESC, doc LIMIT -1 OFFSET 1000)")
    }

    private fun createManagementSchema(db: SQLiteDatabase, backfillSearch: Boolean) {
        db.execSQL("ALTER TABLE documents ADD COLUMN added INTEGER")
        db.execSQL("ALTER TABLE documents ADD COLUMN hidden INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE folders ADD COLUMN search_name TEXT NOT NULL DEFAULT ''")
        db.execSQL("""
            CREATE TABLE collections (
                id INTEGER PRIMARY KEY,
                label TEXT NOT NULL,
                search_name TEXT NOT NULL UNIQUE
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE collection_docs (
                collection INTEGER NOT NULL REFERENCES collections(id) ON DELETE CASCADE,
                doc TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                PRIMARY KEY (collection, doc)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE tags (
                doc TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
                label TEXT NOT NULL,
                search_name TEXT NOT NULL,
                PRIMARY KEY (doc, search_name)
            )
        """.trimIndent())
        db.execSQL("""
            CREATE TABLE hashes (
                doc TEXT PRIMARY KEY REFERENCES documents(id) ON DELETE CASCADE,
                uri TEXT NOT NULL,
                modified INTEGER NOT NULL,
                bytes INTEGER NOT NULL,
                digest TEXT NOT NULL
            )
        """.trimIndent())
        db.execSQL("CREATE INDEX documents_added ON documents(added, id)")
        db.execSQL("CREATE INDEX collection_docs_doc ON collection_docs(doc, collection)")
        db.execSQL("CREATE INDEX tags_search ON tags(search_name, doc)")
        if (backfillSearch) {
            for (table in listOf("documents", "folders")) {
                var after = ""
                while (true) {
                    val rows = db.rawQuery("SELECT id, name FROM $table WHERE id > ? ORDER BY id LIMIT 128", arrayOf(after))
                        .use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) } }
                    if (rows.isEmpty()) break
                    for ((id, name) in rows) db.execSQL("UPDATE $table SET search_name = ? WHERE id = ?", arrayOf(indexText(name), id))
                    after = rows.last().first
                }
            }
        }
    }

    override fun roots(): List<FolderRecord> =
        readableDatabase.rawQuery("SELECT * FROM folders WHERE parent = '' ORDER BY name, id", null).use {
            buildList { while (it.moveToNext()) add(it.folder()) }
        }

    override fun folder(id: String): FolderRecord? =
        readableDatabase.rawQuery("SELECT * FROM folders WHERE id = ?", arrayOf(id)).use {
            if (it.moveToFirst()) it.folder() else null
        }

    fun searchFolders(text: String): List<FolderRecord> = readableDatabase.rawQuery(
        "SELECT * FROM folders WHERE search_name LIKE ? ESCAPE '\\' ORDER BY search_name, id LIMIT $PAGE_SIZE",
        arrayOf(searchPattern(text)),
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.folder()) } }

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
            WHERE opened IS NULL AND favourite = 0 AND hidden = 0 AND
                NOT EXISTS (SELECT 1 FROM collection_docs WHERE doc = documents.id) AND
                NOT EXISTS (SELECT 1 FROM tags WHERE doc = documents.id) AND EXISTS (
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

    fun setFavourite(ids: List<String>, favourite: Boolean) = write {
        ids.forEach { execSQL("UPDATE documents SET favourite = ? WHERE id = ?", arrayOf<Any>(if (favourite) 1 else 0, it)) }
    }

    fun clearHistory(id: String?) = write {
        if (id == null) delete("reading_positions", null, null)
        else delete("reading_positions", "doc = ?", arrayOf(id))
        if (id == null) execSQL("UPDATE documents SET opened = NULL WHERE opened IS NOT NULL")
        else execSQL("UPDATE documents SET opened = NULL WHERE id = ?", arrayOf(id))
    }

    fun hide(ids: List<String>) = write {
        ids.forEach {
            execSQL("UPDATE documents SET hidden = 1, opened = NULL WHERE id = ?", arrayOf(it))
            delete("reading_positions", "doc = ?", arrayOf(it))
        }
    }

    fun collections(): List<CollectionRecord> = readableDatabase.rawQuery(
        """
        SELECT c.id, c.label, (SELECT count(*) FROM collection_docs k JOIN documents d ON d.id = k.doc
            WHERE k.collection = c.id AND d.hidden = 0) FROM collections c ORDER BY c.search_name, c.id
        """.trimIndent(), null,
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(CollectionRecord(cursor.getLong(0), cursor.getString(1), cursor.getInt(2))) }
    }

    fun annotations(id: String): DocumentAnnotations {
        val db = readableDatabase
        return db.transaction(exclusive = false) {
            val groups = rawQuery(
                "SELECT c.id, c.label FROM collections c JOIN collection_docs m ON m.collection = c.id WHERE m.doc = ? ORDER BY c.search_name",
                arrayOf(id),
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(CollectionRecord(cursor.getLong(0), cursor.getString(1))) }
            }
            val labels = rawQuery("SELECT label FROM tags WHERE doc = ? ORDER BY search_name", arrayOf(id)).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            DocumentAnnotations(groups, labels)
        }
    }

    fun saveCollection(id: Long?, name: String) = write {
        if (id == null) {
            check(rawQuery("SELECT count(*) FROM collections", null).use { it.moveToFirst(); it.getInt(0) } < 1000) {
                "Collection limit reached"
            }
            execSQL("INSERT INTO collections(label, search_name) VALUES (?, ?)", arrayOf(name, indexText(name)))
        } else execSQL("UPDATE collections SET label = ?, search_name = ? WHERE id = ?", arrayOf<Any>(name, indexText(name), id))
    }

    fun deleteCollection(id: Long) = write { execSQL("DELETE FROM collections WHERE id = ?", arrayOf(id)) }

    fun assignCollection(id: Long, docs: List<String>, add: Boolean) = write {
        docs.forEach { doc ->
            if (add) execSQL("INSERT OR IGNORE INTO collection_docs(collection, doc) VALUES (?, ?)", arrayOf<Any>(id, doc))
            else execSQL("DELETE FROM collection_docs WHERE collection = ? AND doc = ?", arrayOf<Any>(id, doc))
        }
    }

    fun assignTag(tag: String, docs: List<String>, add: Boolean) = write {
        val key = indexText(tag)
        docs.forEach { doc ->
            if (add) {
                val count = rawQuery("SELECT count(*) FROM tags WHERE doc = ? AND search_name != ?", arrayOf(doc, key))
                    .use { it.moveToFirst(); it.getInt(0) }
                if (count >= 100) throw FileOperationError("A selected PDF already has 100 tags. No tags were changed.")
                execSQL("INSERT OR IGNORE INTO tags(doc, label, search_name) VALUES (?, ?, ?)", arrayOf(doc, tag, key))
            } else execSQL("DELETE FROM tags WHERE doc = ? AND search_name = ?", arrayOf(doc, key))
        }
    }

    fun removeRoot(id: String) = write {
        delete("folders", "source = ?", arrayOf(id))
        execSQL("UPDATE locations SET availability = 'REVOKED', parent = '' WHERE source = ?", arrayOf(id))
    }

    fun replaceAfterMutation(before: Location, after: DocumentRecord) = write {
        putDocument(after, null, null)
        if (before.id == after.id) {
            if (before.uri != after.location.uri || before.source != after.location.source) {
                delete("locations", "doc = ? AND source = ? AND uri = ?", arrayOf(before.id, before.source, before.uri))
            }
        } else {
            execSQL("""
                UPDATE documents SET favourite = max(coalesce(favourite, 0), coalesce((SELECT favourite FROM documents WHERE id = ?), 0)),
                    opened = coalesce((SELECT opened FROM documents WHERE id = ?), opened),
                    added = coalesce((SELECT added FROM documents WHERE id = ?), added)
                WHERE id = ?
            """.trimIndent(), arrayOf(before.id, before.id, before.id, after.id))
            execSQL("INSERT OR IGNORE INTO collection_docs SELECT collection, ? FROM collection_docs WHERE doc = ?", arrayOf(after.id, before.id))
            execSQL("INSERT OR IGNORE INTO tags SELECT ?, label, search_name FROM tags WHERE doc = ?", arrayOf(after.id, before.id))
            execSQL("INSERT OR IGNORE INTO reading_positions SELECT ?, page, fraction, mode, fit, updated FROM reading_positions WHERE doc = ?",
                arrayOf(after.id, before.id))
            execSQL("""
                INSERT OR IGNORE INTO reading_bookmarks(doc,page,fraction,label,created)
                SELECT ?, old.page, old.fraction, old.label, old.created FROM reading_bookmarks old
                WHERE old.doc = ? AND NOT EXISTS (
                    SELECT 1 FROM reading_bookmarks existing WHERE existing.doc = ? AND existing.page = old.page
                )
                ORDER BY old.page LIMIT MAX(0, 128 - (SELECT count(*) FROM reading_bookmarks WHERE doc = ?))
            """.trimIndent(), arrayOf(after.id, before.id, after.id, after.id))
            delete("documents", "id = ?", arrayOf(before.id))
        }
        delete("hashes", "doc = ?", arrayOf(after.id))
    }

    fun markDeleted(id: String) = write {
        execSQL("UPDATE locations SET availability = 'MISSING' WHERE doc = ?", arrayOf(id))
        execSQL("UPDATE documents SET hidden = 1, opened = NULL WHERE id = ?", arrayOf(id))
        delete("hashes", "doc = ?", arrayOf(id))
        delete("reading_positions", "doc = ?", arrayOf(id))
        delete("reading_bookmarks", "doc = ?", arrayOf(id))
    }

    fun duplicateCandidateSizes(after: Long, limit: Int): List<Long> = readableDatabase.rawQuery("""
        SELECT d.bytes FROM documents d WHERE d.hidden = 0 AND d.bytes > ? AND
            EXISTS (SELECT 1 FROM locations x WHERE x.doc = d.id AND x.availability = 'AVAILABLE')
        GROUP BY d.bytes HAVING count(*) > 1 ORDER BY d.bytes LIMIT ?
    """.trimIndent(), arrayOf(after.toString(), limit.toString())).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getLong(0)) }
    }

    fun duplicateCandidates(bytes: Long, limit: Int): List<DocumentRecord> = readableDatabase.rawQuery(
        "$select WHERE d.hidden = 0 AND d.bytes = ? AND l.availability = 'AVAILABLE' ORDER BY d.id LIMIT ?",
        arrayOf(bytes.toString(), limit.toString()),
    ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.document()) } }

    fun cachedHash(document: DocumentRecord): String? = readableDatabase.rawQuery(
        "SELECT digest FROM hashes WHERE doc = ? AND uri = ? AND modified = ? AND bytes = ?",
        arrayOf(document.id, document.location.uri, document.metadata.modified.toString(), document.metadata.bytes.toString()),
    ).use { if (it.moveToFirst()) it.getString(0) else null }

    fun rememberHash(document: DocumentRecord, digest: String) = write {
        if (document.metadata.modified != null && document.metadata.bytes != null) {
            execSQL("INSERT OR REPLACE INTO hashes(doc,uri,modified,bytes,digest) VALUES (?,?,?,?,?)",
                arrayOf<Any>(document.id, document.location.uri, document.metadata.modified, document.metadata.bytes, digest))
        }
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
        val conditions = mutableListOf("d.hidden = 0")
        when (query.mode) {
            ViewMode.ALL -> Unit
            ViewMode.BOOKMARKS -> conditions += "d.id IN (SELECT doc FROM reading_bookmarks)"
            ViewMode.MODIFIED -> conditions += "d.modified IS NOT NULL"
            ViewMode.RECENT -> conditions += "d.opened IS NOT NULL"
            ViewMode.FOLDER -> {
                conditions += "EXISTS (SELECT 1 FROM locations f WHERE f.doc = d.id AND f.parent = ? AND f.availability != 'MISSING')"
                args += query.folder
            }
            ViewMode.FAVOURITES -> conditions += "d.favourite = 1"
            ViewMode.COLLECTION -> {
                conditions += "EXISTS (SELECT 1 FROM collection_docs c WHERE c.doc = d.id AND c.collection = ?)"
                args += query.collection?.toString().orEmpty()
            }
            ViewMode.ADDED -> {
                conditions += "d.added >= ?"
                args += (System.currentTimeMillis() - RECENTLY_ADDED_MILLIS).toString()
            }
            ViewMode.LARGE -> conditions += "d.bytes >= $LARGE_PDF_BYTES"
        }
        if (query.search.isNotBlank()) {
            conditions += """
                (d.search_name LIKE ? ESCAPE '\' OR
                EXISTS (SELECT 1 FROM tags t WHERE t.doc = d.id AND t.search_name LIKE ? ESCAPE '\') OR
                EXISTS (SELECT 1 FROM collection_docs c JOIN collections k ON k.id = c.collection WHERE c.doc = d.id AND k.search_name LIKE ? ESCAPE '\') OR
                EXISTS (SELECT 1 FROM locations x JOIN folders f ON f.id = x.parent WHERE x.doc = d.id AND f.search_name LIKE ? ESCAPE '\'))
            """.trimIndent()
            repeat(4) { args += searchPattern(query.search) }
        }
        val filter = query.filter
        for ((column, minimum) in listOf("bytes" to filter.minimumBytes, "modified" to filter.modifiedAfter,
            "added" to filter.addedAfter, "opened" to filter.openedAfter)) {
            if (minimum != null) {
                conditions += "d.$column >= ?"
                args += minimum.toString()
            }
        }
        filter.favourite?.let { conditions += "d.favourite = ?"; args += if (it) "1" else "0" }
        filter.origin?.let {
            conditions += "EXISTS (SELECT 1 FROM locations x WHERE x.doc = d.id AND x.origin = ?)"
            args += it.name
        }
        filter.availability?.let {
            conditions += "(SELECT availability FROM locations WHERE doc = d.id ORDER BY $priority LIMIT 1) = ?"
            args += it.name
        }
        val where = " WHERE " + conditions.joinToString(" AND ")
        val chosenSort = if (query.sortedExplicitly) query.order else when (query.mode) {
            ViewMode.MODIFIED -> DocumentOrder.MODIFIED
            ViewMode.RECENT -> DocumentOrder.OPENED
            ViewMode.ADDED -> DocumentOrder.ADDED
            ViewMode.LARGE -> DocumentOrder.SIZE
            else -> query.order
        }
        val column = when (chosenSort) {
            DocumentOrder.NAME -> "d.search_name"
            DocumentOrder.MODIFIED -> "d.modified"
            DocumentOrder.SIZE -> "d.bytes"
            DocumentOrder.ADDED -> "d.added"
            DocumentOrder.OPENED -> "d.opened"
        }
        val direction = if (query.descending || (!query.sortedExplicitly && query.mode in listOf(ViewMode.MODIFIED, ViewMode.RECENT, ViewMode.ADDED, ViewMode.LARGE))) "DESC" else "ASC"
        val order = if (chosenSort == DocumentOrder.NAME) "$column $direction, d.id" else "$column IS NULL, $column $direction, d.id"
        return readableDatabase.transaction(exclusive = false) {
            val totals = rawQuery("SELECT count(*), total(bytes), count(bytes) FROM documents d$where", args.toTypedArray()).use {
                it.moveToFirst()
                Triple(it.getInt(0), it.getDouble(1).toLong(), it.getInt(2))
            }
            val records = rawQuery(
                "$select WHERE d.id IN (SELECT d.id FROM documents d$where ORDER BY $order LIMIT ? OFFSET ?) ORDER BY $order",
                (args + query.limit.coerceIn(1, PAGE_SIZE).toString() + query.offset.coerceAtLeast(0).toString()).toTypedArray(),
            ).use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.document()) }
            }
            DocumentPage(records, totals.first, totals.second, totals.third)
        }
    }

    private fun SQLiteDatabase.putFolder(folder: FolderRecord, token: String) {
        val values = ContentValues().apply {
            put("id", folder.id)
            put("uri", folder.uri)
            put("name", folder.name)
            put("search_name", indexText(folder.name))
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
        val searchName = indexText(metadata.name)
        val values = ContentValues().apply {
            put("id", record.id)
            put("name", metadata.name)
            put("search_name", searchName)
            put("mime", metadata.mime)
            put("bytes", metadata.bytes)
            put("modified", metadata.modified)
            put("added", record.dateAdded ?: System.currentTimeMillis())
            if (opened != null) put("hidden", 0)
            if (opened != null) put("opened", opened)
        }
        if (insertWithOnConflict("documents", null, values, SQLiteDatabase.CONFLICT_IGNORE) == -1L) {
            execSQL(
                """
                UPDATE documents SET name = ?, search_name = ?, mime = ?, bytes = ?, modified = ?,
                    opened = coalesce(?, opened), hidden = CASE WHEN ? IS NULL THEN hidden ELSE 0 END
                WHERE id = ? AND (name IS NOT ? OR mime IS NOT ? OR bytes IS NOT ? OR modified IS NOT ? OR ? IS NOT NULL)
                """.trimIndent(),
                arrayOf<Any?>(metadata.name, searchName, metadata.mime, metadata.bytes, metadata.modified, opened, opened, record.id,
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

    internal inline fun write(block: SQLiteDatabase.() -> Unit) =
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
        dateAdded = longOrNull("added"),
    )

    private fun Cursor.longOrNull(name: String): Long? =
        getColumnIndexOrThrow(name).let { if (isNull(it)) null else getLong(it) }

    private companion object {
        const val priority = """
            CASE availability WHEN 'AVAILABLE' THEN 0 WHEN 'UNREACHABLE' THEN 1 WHEN 'REVOKED' THEN 2 ELSE 3 END,
            CASE grant_kind WHEN 'PRIVATE' THEN 0 WHEN 'PERSISTED' THEN 1 ELSE 2 END, uri
        """
        const val select = """
            SELECT d.name, d.mime, d.bytes, d.modified, d.opened, d.favourite, d.added, l.*
            FROM documents d JOIN locations l ON l.rowid = (
                SELECT rowid FROM locations WHERE doc = d.id ORDER BY $priority LIMIT 1
            )
        """
    }
}
