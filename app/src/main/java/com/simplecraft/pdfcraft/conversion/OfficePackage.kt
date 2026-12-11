package com.simplecraft.pdfcraft.conversion

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.coroutines.CoroutineContext

internal const val WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
internal const val SHEET_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
internal const val SLIDE_NS = "http://schemas.openxmlformats.org/presentationml/2006/main"
internal const val DRAW_NS = "http://schemas.openxmlformats.org/drawingml/2006/main"
internal const val OFFICE_REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
internal const val PACKAGE_REL_NS = "http://schemas.openxmlformats.org/package/2006/relationships"
internal const val CONTENT_NS = "http://schemas.openxmlformats.org/package/2006/content-types"
internal const val XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"

internal enum class OfficeFormat(val main: String, val contentType: String) {
    DOCX("word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"),
    XLSX("xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"),
    PPTX("ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml")
}

internal data class OfficeXml(val ns: String, val name: String, val attributes: Map<Pair<String, String>, String>) {
    val children = ArrayList<OfficeXml>()
    private val characters = StringBuilder()
    val text get() = characters.toString()
    fun append(ch: CharArray, start: Int, length: Int) { characters.append(ch, start, length) }
    fun attr(name: String, namespace: String = "") = attributes[namespace to name]
    fun entry(name: String, namespace: String = ns) = children.firstOrNull { it.name == name && it.ns == namespace }
    fun entries(name: String, namespace: String = ns) = children.filter { it.name == name && it.ns == namespace }
    fun descendants(name: String, namespace: String = ns): Sequence<OfficeXml> = sequence {
        for (child in children) {
            if (child.name == name && child.ns == namespace) yield(child)
            yieldAll(child.descendants(name, namespace))
        }
    }
}

internal data class OfficePart(val type: String, val target: String)

internal class OfficePackage private constructor(private val entries: Map<String, ByteArray>, val names: Set<String>,
    private val jobContext: CoroutineContext) {
    val notices = linkedSetOf<String>()
    private val cache = HashMap<String, OfficeXml>()
    private val relationships = HashMap<String, Map<String, OfficePart>>()
    private var nodes = 0
    lateinit var format: OfficeFormat
        private set
    lateinit var main: String
        private set

    fun xml(path: String): OfficeXml = cache.getOrPut(path) {
        jobContext.ensureActive()
        val bytes = requireNotNull(entries[path]) { "A required Office XML part is missing." }
        parseXml(bytes) {
            require(++nodes <= 100_000) { "The Office document exceeds the XML structure budget." }
            if (nodes % 256 == 0) jobContext.ensureActive()
        }
    }

    fun relations(path: String): Map<String, OfficePart> = relationships[relationPath(path)].orEmpty()

    private fun preflight(expected: OfficeFormat): OfficePackage {
        val types = xml("[Content_Types].xml")
        require(types.name == "Types" && types.ns == CONTENT_NS) { "The Office package has no valid content type table." }
        val typeMap = HashMap<String, String>()
        for (tag in types.entries("Override")) {
            val part = requireNotNull(tag.attr("PartName"))
            require(part.startsWith('/') && validPart(part.removePrefix("/")))
            val type = requireNotNull(tag.attr("ContentType"))
            rejectActive(type.lowercase(Locale.ROOT))
            require(typeMap.put(part.removePrefix("/"), type) == null)
        }
        for (tag in types.entries("Default")) rejectActive(tag.attr("ContentType").orEmpty().lowercase(Locale.ROOT))
        for (path in names.filter { it.endsWith(".rels") }) {
            val root = xml(path)
            require(root.ns == PACKAGE_REL_NS && root.name == "Relationships") { "The Office package has an invalid relationship table." }
            val owner = relationOwner(path)
            require(owner.isEmpty() || owner in names) { "An Office relationship table has no source part." }
            val decoded = HashMap<String, OfficePart>()
            val ids = HashSet<String>()
            for (row in root.entries("Relationship")) {
                val id = requireNotNull(row.attr("Id"))
                require(id.isNotBlank() && id.length <= 128 && ids.add(id)) { "Duplicate or invalid Office relationship identifier." }
                val type = requireNotNull(row.attr("Type"))
                rejectActive(type.lowercase(Locale.ROOT))
                val target = requireNotNull(row.attr("Target"))
                when (row.attr("TargetMode")) {
                    "External" -> notices += "External links and resources were skipped."
                    null, "Internal" -> {
                        val safe = resolvePart(owner, target)
                        require(safe in names) { "An Office relationship points to a missing part." }
                        decoded[id] = OfficePart(type, safe)
                    }
                    else -> throw IllegalArgumentException("An Office relationship mode is unsupported.")
                }
            }
            relationships[path] = decoded
        }
        val root = relations("").values.singleOrNull { it.type == "$OFFICE_REL_NS/officeDocument" }
            ?: throw IllegalArgumentException("No supported Office document part was found.")
        format = OfficeFormat.entries.singleOrNull { it.contentType == typeMap[root.target] }
            ?: throw IllegalArgumentException("This file is not a supported modern Office Open XML document.")
        require(format == expected) { "The Office package does not match the selected source format." }
        main = root.target
        return this
    }

    companion object {
        suspend fun read(file: File, expected: OfficeFormat): OfficePackage {
            require(file.length() in 1..OFFICE_INPUT_BYTES) { "The Office archive exceeds 16 MiB." }
            val bytes = HashMap<String, ByteArray>()
            val names = linkedSetOf<String>()
            val folded = HashSet<String>()
            var expanded = 0L
            val buffer = ByteArray(16 * 1024)
            ZipInputStream(file.inputStream().buffered()).use { zip ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    val logical = name.removeSuffix("/")
                    require(names.size < 512 && validPart(logical) && folded.add(logical.lowercase(Locale.ROOT)) && names.add(name)) {
                        "The Office archive has too many entries or an invalid or duplicate name."
                    }
                    rejectActive(logical.lowercase(Locale.ROOT))
                    val xml = name.endsWith(".xml") || name.endsWith(".rels")
                    val payload = if (!entry.isDirectory && xml) ByteArrayOutputStream() else null
                    var size = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = zip.read(buffer)
                        if (count < 0) break
                        size += count
                        expanded += count
                        require(expanded <= 24L * 1024 * 1024 && size <= 4L * 1024 * 1024) { "The Office archive exceeds its expanded size limit." }
                        payload?.write(buffer, 0, count)
                    }
                    require(entry.compressedSize > 0 || size == 0L) { "Invalid compressed Office part." }
                    require(size <= 256 * 1024L || size / entry.compressedSize <= 150) { "An Office entry exceeds the compression ratio limit." }
                    if (payload != null) bytes[name] = payload.toByteArray()
                }
            }
            require(names.isNotEmpty()) { "The file is not an unencrypted Office Open XML archive." }
            ZipFile(file).use { central ->
                require(central.size() == names.size && central.entries().asSequence().map { it.name }.toSet() == names) {
                    "The Office archive directory does not match its entries."
                }
                for ((name, payload) in bytes) {
                    val entry = requireNotNull(central.getEntry(name))
                    require(entry.size == payload.size.toLong() && entry.crc == java.util.zip.CRC32().apply { update(payload) }.value) {
                        "An Office part does not match the archive directory."
                    }
                }
            }
            return OfficePackage(bytes, names, currentCoroutineContext()).preflight(expected)
        }
    }
}

private fun validPart(name: String): Boolean = name.length in 1..240 && name.none {
    it.isISOControl() || it.isWhitespace() || it in "\\:%?#"
} && name.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

private fun rejectActive(value: String) {
    require(listOf("vbaproject", "macroenabled", "vbadata", "activex", "oleobject", "/embeddings/", "externallink",
        "_xmlsignatures", "digital-signature", "encryptedpackage", "encryptioninfo").none(value::contains)) {
        "Office packages with macros, embedded objects, external workbook links, encryption or signatures are unavailable."
    }
}

private fun relationPath(owner: String) = if (owner.isEmpty()) "_rels/.rels" else {
    val parent = owner.substringBeforeLast('/', "")
    (if (parent.isEmpty()) "" else "$parent/") + "_rels/${owner.substringAfterLast('/')}.rels"
}

private fun relationOwner(path: String): String {
    if (path == "_rels/.rels") return ""
    val parts = path.split('/')
    require(parts.size >= 2 && parts[parts.lastIndex - 1] == "_rels" && parts.last().removeSuffix(".rels").isNotEmpty())
    return (parts.dropLast(2) + parts.last().removeSuffix(".rels")).joinToString("/")
}

private fun resolvePart(owner: String, target: String): String {
    require(target.isNotBlank() && target.length <= 240 && target.none { it.isISOControl() || it.isWhitespace() || it in "\\:%?#" }) {
        "The Office package has an unsafe relationship target."
    }
    val components = if (target.startsWith('/') || owner.isEmpty()) ArrayDeque() else ArrayDeque(owner.split('/').dropLast(1))
    for (item in target.removePrefix("/").split('/')) when (item) {
        ".." -> require(components.removeLastOrNull() != null) { "An Office relationship leaves the package." }
        "." -> Unit
        "" -> throw IllegalArgumentException("An Office part name is empty.")
        else -> components.addLast(item)
    }
    return components.joinToString("/").also { require(validPart(it)) }
}

private fun parseXml(bytes: ByteArray, countNode: () -> Unit): OfficeXml {
    val xml = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\ufeff")
    require(!xml.contains("<!DOCTYPE") && !xml.contains("<!ENTITY") && '\u0000' !in xml) { "XML declarations with entities and DTDs are unsupported." }
    val stack = ArrayDeque<OfficeXml>()
    var root: OfficeXml? = null
    val handler = object : DefaultHandler() {
        override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException("External entity disabled")
        override fun startElement(uri: String, localName: String, qualified: String, attrs: Attributes) {
            require(stack.size < 40 && attrs.length <= 64) { "An Office XML part is too deeply nested or complex." }
            countNode()
            val attributes = (0 until attrs.length).associate { (attrs.getURI(it) to attrs.getLocalName(it)) to attrs.getValue(it) }
            val node = OfficeXml(uri, localName, attributes)
            if (stack.isEmpty()) { require(root == null); root = node } else stack.last().children.add(node)
            stack.addLast(node)
        }
        override fun characters(ch: CharArray, start: Int, length: Int) { stack.lastOrNull()?.append(ch, start, length) }
        override fun endElement(uri: String, localName: String, qualified: String) { stack.removeLast() }
    }
    val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
    parser.setFeature("http://xml.org/sax/features/external-general-entities", false)
    parser.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    parser.contentHandler = handler
    parser.entityResolver = handler
    parser.errorHandler = handler
    parser.parse(InputSource(StringReader(xml)))
    return requireNotNull(root)
}
