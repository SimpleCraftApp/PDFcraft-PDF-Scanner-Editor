package com.simplecraft.pdfcraft

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ManifestSmokeTest {
    @Test fun launchActivityOnlyRequestsOptionalForegroundCameraPermission() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val ns = "http://schemas.android.com/apk/res/android"
        val permissions = doc.getElementsByTagName("uses-permission")
        assertEquals(listOf("android.permission.CAMERA"), (0 until permissions.length).map {
            permissions.item(it).attributes.getNamedItemNS(ns, "name").nodeValue
        })
        val optional = doc.getElementsByTagName("uses-feature")
        assertEquals(2, optional.length)
        assertEquals(listOf("false", "false"), (0 until optional.length).map {
            optional.item(it).attributes.getNamedItemNS(ns, "required").nodeValue
        })
        val activities = doc.getElementsByTagName("activity")
        assertEquals(1, activities.length)
        assertEquals("true", activities.item(0).attributes.getNamedItemNS("http://schemas.android.com/apk/res/android", "exported").nodeValue)
    }

    @Test fun pdfRendererRunsInANonExportedIsolatedProcess() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = doc.getElementsByTagName("service")
        val ns = "http://schemas.android.com/apk/res/android"
        assertEquals(3, services.length)
        val workers = (0 until services.length).map { services.item(it).attributes }
            .associateBy { it.getNamedItemNS(ns, "name").nodeValue }
        val expected = mapOf(".reader.PdfRenderService" to ":pdf_render", ".structural.StructuralService" to ":structural")
        for ((name, process) in expected) {
            val service = checkNotNull(workers[name])
            assertEquals("false", service.getNamedItemNS(ns, "exported").nodeValue)
            assertEquals("true", service.getNamedItemNS(ns, "isolatedProcess").nodeValue)
            assertEquals(process, service.getNamedItemNS(ns, "process").nodeValue)
        }
        assertEquals("${'$'}{structuralTools}", workers.getValue(".structural.StructuralService").getNamedItemNS(ns, "enabled").nodeValue)
        val ocr = workers.getValue(".ocr.OcrService")
        assertEquals("false", ocr.getNamedItemNS(ns, "exported").nodeValue)
        assertEquals(":ocr", ocr.getNamedItemNS(ns, "process").nodeValue)
        assertEquals("${'$'}{ocrTools}", ocr.getNamedItemNS(ns, "enabled").nodeValue)
    }
}
