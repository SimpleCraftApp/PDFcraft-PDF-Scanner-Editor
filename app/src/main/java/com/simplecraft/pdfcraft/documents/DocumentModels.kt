package com.simplecraft.pdfcraft.documents

import java.security.MessageDigest
import java.util.Locale
import java.text.Normalizer

internal const val PDF_MIME = "application/pdf"
internal const val DIRECTORY_MIME = "vnd.android.document/directory"
internal const val MAX_URI = 8192
internal const val MAX_PICKED = 32
internal const val PAGE_SIZE = 100

internal enum class Origin { PICKER, SHARED, FOLDER, PRIVATE }
internal enum class Grant { TEMPORARY, PERSISTED, PRIVATE }
internal enum class Availability { AVAILABLE, REVOKED, MISSING, UNREACHABLE }
internal enum class ViewMode(val label: String) {
    ALL("All"), RECENT("Recent"), FOLDER("Folders"), FAVOURITES("Favourites"),
    COLLECTION("Collections"), ADDED("Recently added"), LARGE("Large PDFs"),
}
internal enum class DocumentOrder(val label: String) {
    NAME("Name"), MODIFIED("Last modified"), SIZE("File size"), ADDED("Date added"), OPENED("Last opened"),
}

internal data class Metadata(
    val name: String,
    val mime: String?,
    val bytes: Long?,
    val modified: Long?,
)

internal data class Location(
    val id: String,
    val uri: String,
    val provider: String?,
    val origin: Origin,
    val grant: Grant,
    val availability: Availability = Availability.AVAILABLE,
    val source: String = "",
    val parent: String = "",
)

internal data class DocumentRecord(
    val location: Location,
    val metadata: Metadata,
    val lastOpened: Long? = null,
    val favourite: Boolean = false,
    val pageCount: Int? = null,
    val thumbnailUri: String? = null,
    val security: String? = null,
    val dateAdded: Long? = null,
) {
    val id: String get() = location.id
}

internal data class FolderRecord(
    val id: String,
    val uri: String,
    val name: String,
    val source: String,
    val parent: String,
    val availability: Availability = Availability.AVAILABLE,
)

internal data class DocumentQuery(
    val mode: ViewMode = ViewMode.ALL,
    val folder: String = "",
    val search: String = "",
    val order: DocumentOrder = DocumentOrder.NAME,
    val descending: Boolean = false,
    val offset: Int = 0,
    val limit: Int = PAGE_SIZE,
    val collection: Long? = null,
    val filter: DocumentFilter = DocumentFilter(),
    val sortedExplicitly: Boolean = false,
)

internal data class DocumentFilter(
    val minimumBytes: Long? = null,
    val modifiedAfter: Long? = null,
    val addedAfter: Long? = null,
    val openedAfter: Long? = null,
    val favourite: Boolean? = null,
    val origin: Origin? = null,
    val availability: Availability? = null,
)

internal const val LARGE_PDF_BYTES = 10L * 1024 * 1024
internal const val RECENTLY_ADDED_MILLIS = 30L * 24 * 60 * 60 * 1000
internal data class DocumentPage(val records: List<DocumentRecord>, val total: Int, val knownBytes: Long = 0, val knownSizes: Int = 0)
internal data class DirectoryPage(val folders: List<FolderRecord>, val total: Int)
internal data class IntakeResult(val documentId: String? = null, val message: String? = null)
internal data class ReadingBookmark(val id: Long, val page: Int, val fraction: Float, val label: String, val created: Long)
internal data class DiscoveryStatus(val running: Boolean = false, val message: String? = null)

internal fun stableKey(vararg parts: String): String = MessageDigest.getInstance("SHA-256").run {
    parts.forEach { part ->
        update(part.length.toString().toByteArray(Charsets.UTF_8))
        update(0.toByte())
        update(part.toByteArray(Charsets.UTF_8))
    }
    val alphabet = "0123456789abcdef"
    buildString(64) {
        for (byte in digest()) {
            val value = byte.toInt() and 255
            append(alphabet[value shr 4])
            append(alphabet[value and 15])
        }
    }
}

internal fun safeName(raw: String?, fallback: String): String =
    raw.orEmpty().substringAfterLast('/').substringAfterLast('\\').take(256)
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
        .trim().ifEmpty { fallback }

internal fun normalizedMime(raw: String?): String? =
    raw?.takeIf { it.length <= 128 }?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }

internal fun pdfMetadata(metadata: Metadata): Boolean =
    metadata.mime != DIRECTORY_MIME && (metadata.mime == PDF_MIME || metadata.name.endsWith(".pdf", ignoreCase = true))

internal fun pdfSignature(prefix: ByteArray, length: Int): Boolean {
    val end = minOf(length, prefix.size, 1024) - 5
    return (0..end).any { i ->
        prefix[i] == 37.toByte() && prefix[i + 1] == 80.toByte() && prefix[i + 2] == 68.toByte() &&
            prefix[i + 3] == 70.toByte() && prefix[i + 4] == 45.toByte()
    }
}

internal fun indexText(value: String): String =
    Normalizer.normalize(value.uppercase(Locale.ROOT).lowercase(Locale.ROOT), Normalizer.Form.NFC)

internal fun searchPattern(query: String): String = buildString {
    append('%')
    indexText(query.trim().take(256)).forEach {
        if (it == '%' || it == '_' || it == '\\') append('\\')
        append(it)
    }
    append('%')
}

internal fun acceptedIncomingType(action: String?, mime: String?): Boolean =
    (action == "android.intent.action.VIEW" || action == "android.intent.action.SEND") &&
        normalizedMime(mime) == PDF_MIME

internal fun safeContentReference(scheme: String?, authority: String?, length: Int, hasFragment: Boolean): Boolean =
    scheme == "content" && !authority.isNullOrBlank() && authority.length <= 255 &&
        authority.all { it.isLetterOrDigit() || it in "._-@" } && length in 1..MAX_URI && !hasFragment
