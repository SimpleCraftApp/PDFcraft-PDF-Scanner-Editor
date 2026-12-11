package com.simplecraft.pdfcraft.conversion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.simplecraft.pdfcraft.reader.PdfDocument
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlin.math.roundToInt

private const val WIDTH = 9_144_000
private const val HEIGHT = 5_143_500
private const val PPT_TYPE = "application/vnd.openxmlformats-officedocument.presentationml."
private const val THEME_TYPE = "application/vnd.openxmlformats-officedocument.theme+xml"
private const val GROUP_TREE = "<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
private const val COLOR_MAP = "bg1=\"lt1\" tx1=\"dk1\" bg2=\"lt2\" tx2=\"dk2\" accent1=\"accent1\" accent2=\"accent2\" accent3=\"accent3\" accent4=\"accent4\" accent5=\"accent5\" accent6=\"accent6\" hlink=\"hlink\" folHlink=\"folHlink\""

internal suspend fun writeVisualPresentation(pdf: PdfDocument<Bitmap>, pages: List<Int>, request: ConversionRequest,
    output: File, stage: File, lowRam: Boolean, progress: (String) -> Unit) {
    require(pages.size in 1..32) { "Visual PowerPoint export supports up to 32 selected pages." }
    val overrides = linkedMapOf("ppt/slideMasters/slideMaster1.xml" to (PPT_TYPE + "slideMaster+xml"),
        "ppt/slideLayouts/slideLayout1.xml" to (PPT_TYPE + "slideLayout+xml"), "ppt/theme/theme1.xml" to THEME_TYPE)
    pages.indices.forEach { overrides["ppt/slides/slide${it + 1}.xml"] = PPT_TYPE + "slide+xml" }
    val namespaces = "xmlns:p=\"$SLIDE_NS\" xmlns:a=\"$DRAW_NS\" xmlns:r=\"$OFFICE_REL_NS\""
    val recorded = ArrayList<SlideMedia>()
    var mediaBytes = 0L
    writeOfficeZip(output, OfficeFormat.PPTX, overrides, mapOf("jpg" to "image/jpeg")) {
        xml(OfficeFormat.PPTX.main, buildString {
            append("""<p:presentation $namespaces><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>""")
            pages.indices.forEach { append("""<p:sldId id="${256 + it}" r:id="rId${2 + it}"/>""") }
            append("""</p:sldIdLst><p:sldSz cx="$WIDTH" cy="$HEIGHT"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>""")
        })
        relations("ppt/_rels/presentation.xml.rels", listOf(OfficePart("$OFFICE_REL_NS/slideMaster", "slideMasters/slideMaster1.xml")) +
            pages.indices.map { OfficePart("$OFFICE_REL_NS/slide", "slides/slide${it + 1}.xml") })
        xml("ppt/slideMasters/slideMaster1.xml", """<p:sldMaster $namespaces><p:cSld name="PDFcraft"><p:spTree>$GROUP_TREE</p:spTree></p:cSld><p:clrMap $COLOR_MAP/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst></p:sldMaster>""")
        relations("ppt/slideMasters/_rels/slideMaster1.xml.rels", listOf(
            OfficePart("$OFFICE_REL_NS/slideLayout", "../slideLayouts/slideLayout1.xml"), OfficePart("$OFFICE_REL_NS/theme", "../theme/theme1.xml")))
        xml("ppt/slideLayouts/slideLayout1.xml", """<p:sldLayout $namespaces type="blank"><p:cSld name="Blank"><p:spTree>$GROUP_TREE</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>""")
        relations("ppt/slideLayouts/_rels/slideLayout1.xml.rels", listOf(OfficePart("$OFFICE_REL_NS/slideMaster", "../slideMasters/slideMaster1.xml")))
        xml("ppt/theme/theme1.xml", slideTheme())
        val temp = File(stage, "visual-slide.jpg")
        for ((index, page) in pages.withIndex()) {
            currentCoroutineContext().ensureActive()
            val slide = index + 1
            progress("Rendering slide $slide of ${pages.size}")
            val (w, h) = rasterPage(pdf, page, request.copy(route = ConversionRoute.PDF_JPEG), temp, lowRam)
            require(temp.length() in 1..4_194_304) { "A slide image exceeds 4 MiB. Choose lower DPI or quality." }
            mediaBytes += temp.length()
            require(mediaBytes <= 14 * 1024 * 1024L) { "The visual slide set exceeds 14 MiB. Choose fewer pages or lower DPI." }
            val bytes = temp.readBytes()
            temp.delete()
            val media = "ppt/media/page$slide.jpg"
            recorded += SlideMedia(media, w, h, sha256(bytes))
            entry(media, bytes)
            val scale = minOf(WIDTH.toDouble() / w, HEIGHT.toDouble() / h)
            val cx = (w * scale).roundToInt()
            val cy = (h * scale).roundToInt()
            val ox = (WIDTH - cx) / 2
            val oy = (HEIGHT - cy) / 2
            xml("ppt/slides/slide$slide.xml", """<p:sld $namespaces><p:cSld name="PDF page ${page + 1}"><p:spTree>$GROUP_TREE<p:pic><p:nvPicPr><p:cNvPr id="2" name="PDF page ${page + 1}"/><p:cNvPicPr><a:picLocks noChangeAspect="1"/></p:cNvPicPr><p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed="rId2"/><a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm><a:off x="$ox" y="$oy"/><a:ext cx="$cx" cy="$cy"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>""")
            relations("ppt/slides/_rels/slide$slide.xml.rels", listOf(
                OfficePart("$OFFICE_REL_NS/slideLayout", "../slideLayouts/slideLayout1.xml"),
                OfficePart("$OFFICE_REL_NS/image", "../media/page$slide.jpg")))
        }
    }
    progress("Verifying slide structure and images")
    val parsed = OfficePackage.read(output, OfficeFormat.PPTX)
    val slideRefs = requireNotNull(parsed.xml(parsed.main).entry("sldIdLst")).entries("sldId")
    check(slideRefs.size == pages.size)
    ZipFile(output).use { archive ->
        for ((index, slide) in slideRefs.withIndex()) {
            currentCoroutineContext().ensureActive()
            val slideId = slide.attr("id", OFFICE_REL_NS)
            val part = checkNotNull(parsed.relations(parsed.main)[slideId]).target
            val picture = parsed.xml(part).descendants("blip", DRAW_NS).single()
            val target = checkNotNull(parsed.relations(part)[picture.attr("embed", OFFICE_REL_NS)]).target
            val expected = recorded[index]
            check(target == expected.path)
            val item = checkNotNull(archive.getEntry(target))
            check(item.size in 1..4_194_304)
            val bytes = archive.getInputStream(item).use { it.readBytes() }
            check(sha256(bytes) == expected.hash)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            check(bounds.outWidth == expected.width && bounds.outHeight == expected.height && bounds.outMimeType == "image/jpeg")
        }
    }
}

private data class SlideMedia(val path: String, val width: Int, val height: Int, val hash: String)
private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun slideTheme(): String = buildString {
    append("""<a:theme xmlns:a="$DRAW_NS" name="PDFcraft"><a:themeElements><a:clrScheme name="PDFcraft">""")
    val colours = listOf("dk1" to "141414", "lt1" to "FFFFFF", "dk2" to "303030", "lt2" to "F4F4F4", "accent1" to "305DA8",
        "accent2" to "9F302C", "accent3" to "208363", "accent4" to "7B5388", "accent5" to "257E92", "accent6" to "AC6518",
        "hlink" to "2253B5", "folHlink" to "69308F")
    for ((tag, value) in colours) append("""<a:$tag><a:srgbClr val="$value"/></a:$tag>""")
    append("</a:clrScheme><a:fontScheme name=\"PDFcraft\">")
    for (font in listOf("majorFont", "minorFont")) append("""<a:$font><a:latin typeface="Arial"/><a:ea typeface=""/><a:cs typeface=""/></a:$font>""")
    val fill = "<a:solidFill><a:schemeClr val=\"phClr\"/></a:solidFill>"
    append("""</a:fontScheme><a:fmtScheme name="PDFcraft"><a:fillStyleLst>${fill.repeat(3)}</a:fillStyleLst><a:lnStyleLst>${("<a:ln w=\"9525\">" + fill + "</a:ln>").repeat(3)}</a:lnStyleLst><a:effectStyleLst>${"<a:effectStyle><a:effectLst/></a:effectStyle>".repeat(3)}</a:effectStyleLst><a:bgFillStyleLst>${fill.repeat(3)}</a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>""")
}
