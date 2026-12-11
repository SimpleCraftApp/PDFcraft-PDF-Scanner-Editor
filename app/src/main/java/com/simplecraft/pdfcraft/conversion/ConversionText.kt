package com.simplecraft.pdfcraft.conversion

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Html
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import com.simplecraft.pdfcraft.structural.Paper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

internal const val MAX_CONVERSION_TEXT = 1_048_576L

internal fun decodeConversionText(value: ByteArray): String {
    require(value.size.toLong() in 1..MAX_CONVERSION_TEXT)
    val (encoding, start) = when {
        value.size >= 3 && value[0] == 0xef.toByte() && value[1] == 0xbb.toByte() && value[2] == 0xbf.toByte() -> Charsets.UTF_8 to 3
        value.size >= 2 && value[0] == 0xff.toByte() && value[1] == 0xfe.toByte() -> Charsets.UTF_16LE to 2
        value.size >= 2 && value[0] == 0xfe.toByte() && value[1] == 0xff.toByte() -> Charsets.UTF_16BE to 2
        else -> Charsets.UTF_8 to 0
    }
    return encoding.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(value, start, value.size - start)).toString().also { decoded ->
            require(decoded.none { it.isISOControl() && it !in "\t\n\r\u000c" }) { "The file contains unsupported text control characters." }
        }
}

internal fun escapeHtml(text: String): String = buildString(text.length) {
    for (char in text) append(when (char) {
        '&' -> "&amp;"
        '<' -> "&lt;"
        '>' -> "&gt;"
        '"' -> "&quot;"
        else -> char.toString()
    })
}

internal fun markdownLiteral(text: String): String = buildString(text.length) {
    for (char in text) {
        if (char in "\\`*_{}[]()<>#+-.!|&~") append('\\')
        append(char)
    }
}

private val simpleTags = setOf("h1", "h2", "h3", "h4", "h5", "h6", "p", "br", "div", "b", "strong", "i", "em",
    "ul", "ol", "li", "blockquote", "pre", "code", "hr", "a")
private val ignoredElements = setOf("head", "script", "style", "iframe", "object", "svg", "template", "noscript")
private val htmlTag = Regex("<!--[\\s\\S]*?(?:-->|$)|<(/?)([A-Za-z][A-Za-z0-9-]*)(?:\\s[^<>]{0,2048})?\\s*/?>")

/** Emits only inert tags. Attributes, resource URLs, code, and navigation are discarded before layout. */
internal fun staticHtml(source: String): String = buildString {
    var offset = 0
    val ignored = ArrayDeque<String>()
    for (token in htmlTag.findAll(source)) {
        if (ignored.isEmpty()) append(source.substring(offset, token.range.first).replace("<", "&lt;"))
        offset = token.range.last + 1
        val element = token.groupValues[2].lowercase(java.util.Locale.ROOT)
        val close = token.groupValues[1].isNotEmpty()
        if (element in ignoredElements) {
            if (close && ignored.lastOrNull() == element) ignored.removeLast()
            if (!close && !token.value.endsWith("/>")) {
                require(ignored.size < 32) { "The HTML has too many nested elements." }
                ignored.addLast(element)
            }
        } else if (ignored.isEmpty() && element in simpleTags && element != "a") {
            append('<')
            if (close) append('/')
            append(element).append('>')
        }
    }
    if (ignored.isEmpty()) append(source.substring(offset).replace("<", "&lt;"))
}

private val heading = Regex("^(#{1,6}) +(.+)$")
private val list = Regex("^ *(?:[-+*] |([0-9]{1,6})\\. )(.+)$")
private val link = Regex("\\[([^]\\r\\n]{1,250})]\\([^()\\r\\n]{1,1024}\\)")
private val bold = Regex("\\*\\*([^*\\r\\n]{1,4096})\\*\\*")
private val italic = Regex("(?<!\\*)\\*([^*\\r\\n]{1,4096})\\*(?!\\*)")

internal fun markdownHtml(source: String): String = buildString {
    var code = false
    for (raw in source.lineSequence()) {
        if (raw.startsWith("```")) {
            append(if (code) "</pre>" else "<pre>")
            code = !code
            continue
        }
        if (code) {
            append(escapeHtml(raw)).append('\n')
            continue
        }
        fun spans(text: String) = italic.replace(bold.replace(escapeHtml(link.replace(text) { it.groupValues[1] })) {
            "<b>${it.groupValues[1]}</b>" }) { "<i>${it.groupValues[1]}</i>" }
        val header = heading.matchEntire(raw)
        val item = list.matchEntire(raw)
        when {
            header != null -> {
                val depth = header.groupValues[1].length
                append("<h$depth>${spans(header.groupValues[2])}</h$depth>")
            }
            item != null -> append(item.groupValues[1].ifEmpty { "•" }).append(if (item.groupValues[1].isEmpty()) " " else ". ")
                .append(spans(item.groupValues[2])).append("<br>")
            raw.trim() in setOf("---", "***", "___") -> append("<p>────────</p>")
            raw.startsWith("> ") -> append("<blockquote>${spans(raw.drop(2))}</blockquote>")
            raw.isBlank() -> append("<br>")
            else -> append(spans(raw)).append("<br>")
        }
    }
    if (code) append("</pre>")
}

internal suspend fun writeTextPdf(source: File, output: File, request: ConversionRequest): List<Paper> {
    require(source.length() in 1..MAX_CONVERSION_TEXT) { "Text input can be up to 1 MiB." }
    val raw = decodeConversionText(source.readBytes()).replace("\r\n", "\n").replace('\r', '\n')
    require(raw.length <= 200_000) { "The text exceeds the pagination budget." }
    val text: CharSequence = when (request.route.source) {
        ConvertSource.HTML -> Html.fromHtml(staticHtml(raw), Html.FROM_HTML_MODE_COMPACT)
        ConvertSource.MARKDOWN -> Html.fromHtml(markdownHtml(raw), Html.FROM_HTML_MODE_COMPACT)
        else -> raw
    }
    return writeLaidOutPdf(text, output, request)
}

internal suspend fun writeLaidOutPdf(text: CharSequence, output: File, request: ConversionRequest): List<Paper> {
    require(text.isNotBlank() && text.length <= OFFICE_TEXT_CHARS) { "The document contains no supported text or exceeds the layout budget." }
    val paper = request.dimensions(595, 842)
    val areaWidth = paper.width - request.margin * 2
    val areaHeight = paper.height - request.margin * 2 - if (request.pageNumbers) 18 else 0
    require(areaWidth >= 32 && areaHeight >= 32) { "Leave more space inside the page margins." }
    val ink = if (request.background == Color.BLACK) Color.WHITE else Color.BLACK
    val paint = conversionTextPaint(request, ink)
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, areaWidth)
        .setAlignment(if (request.centred) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(request.lineSpace.toFloat(), 1f).build()
    val dimensions = ArrayList<Paper>()
    val document = PdfDocument()
    try {
        var first = 0
        while (first < layout.lineCount) {
            currentCoroutineContext().ensureActive()
            require(dimensions.size < 256) { "The generated PDF exceeds 256 pages." }
            val top = layout.getLineTop(first)
            var next = first
            while (next < layout.lineCount && layout.getLineBottom(next) - top <= areaHeight) next++
            require(next > first) { "The selected font does not fit on this page." }
            val number = dimensions.size + 1
            val page = document.startPage(PdfDocument.PageInfo.Builder(paper.width, paper.height, number).create())
            try {
                val canvas = page.canvas
                canvas.drawColor(request.background)
                canvas.withTranslation(request.margin.toFloat(), request.margin.toFloat()) {
                    withClip(0, 0, areaWidth, layout.getLineBottom(next - 1) - top) {
                        withTranslation(0f, -top.toFloat()) { layout.draw(this) }
                    }
                }
                if (request.pageNumbers) canvas.drawText(number.toString(), (paper.width / 2).toFloat(),
                    (paper.height - request.margin).toFloat(), Paint(paint).apply { textSize = 9f; textAlign = Paint.Align.CENTER })
            } finally { document.finishPage(page) }
            dimensions += paper
            first = next
        }
        output.outputStream().use { document.writeTo(it); it.fd.sync() }
    } finally { document.close() }
    return dimensions
}

internal fun conversionTextPaint(request: ConversionRequest, ink: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    color = ink
    textSize = request.fontSize.toFloat()
    typeface = Typeface.create(request.font, Typeface.NORMAL)
    // Keep optional ligatures from replacing searchable letter sequences in the PDF text map.
    fontFeatureSettings = "'liga' 0, 'clig' 0"
}
