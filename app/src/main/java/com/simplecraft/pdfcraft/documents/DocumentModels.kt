package com.simplecraft.pdfcraft.documents

import java.security.MessageDigest
import java.util.Locale

internal const val PDF_MIME = "application/pdf"
internal const val DIRECTORY_MIME = "vnd.android.document/directory"
internal const val MAX_URI = 8192
internal const val MAX_PICKED = 32
internal const val PAGE_SIZE = 100

internal enum class Origin { PICKER, SHARED, FOLDER, PRIVATE }
internal enum class Grant { TEMPORARY, PERSISTED, PRIVATE }
internal enum class Availability { AVAILABLE, REVOKED, MISSING, UNREACHABLE }
internal enum class ViewMode { ALL, RECENT, FOLDER }
internal enum class DocumentOrder(val label: String) {
    NAME("Name"), MODIFIED("Last modified"), SIZE("File size"),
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
)

internal data class DocumentPage(val records: List<DocumentRecord>, val total: Int)
internal data class DirectoryPage(val folders: List<FolderRecord>, val total: Int)
internal data class IntakeResult(val documentId: String? = null, val message: String? = null)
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

internal fun searchPattern(query: String): String = buildString {
    append('%')
    query.trim().take(256).lowercase(Locale.ROOT).forEach {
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
