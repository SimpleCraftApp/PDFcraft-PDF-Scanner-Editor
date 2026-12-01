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
}
