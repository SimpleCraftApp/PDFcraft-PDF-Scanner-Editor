package com.simplecraft.pdfcraft

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ManifestSmokeTest {
    @Test fun launchActivityIsExportedWithoutRequestedPermissions() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        assertEquals(0, doc.getElementsByTagName("uses-permission").length)
        val activities = doc.getElementsByTagName("activity")
        assertEquals(1, activities.length)
        assertEquals("true", activities.item(0).attributes.getNamedItemNS("http://schemas.android.com/apk/res/android", "exported").nodeValue)
    }

    @Test fun pdfRendererRunsInANonExportedIsolatedProcess() {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File("src/main/AndroidManifest.xml"))
        val services = doc.getElementsByTagName("service")
        val ns = "http://schemas.android.com/apk/res/android"
        assertEquals(2, services.length)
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
    }
}
