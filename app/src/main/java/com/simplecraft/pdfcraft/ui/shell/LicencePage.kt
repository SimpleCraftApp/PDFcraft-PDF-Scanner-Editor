package com.simplecraft.pdfcraft.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.simplecraft.pdfcraft.BuildConfig
import com.simplecraft.pdfcraft.R
import com.simplecraft.pdfcraft.ui.theme.DocumentTypography
import kotlinx.coroutines.*

private data class Notice(val name: String, val terms: String, val asset: String)

private val notices = buildList {
    add(Notice("QPDF 12.4.3", "Apache 2.0", "QPDF-LICENSE.txt"))
    add(Notice("QPDF", "Attribution", "QPDF-NOTICE.txt"))
    add(Notice("zlib", "zlib licence", "zlib-LICENSE.txt"))
    add(Notice("libjpeg-turbo", "JPEG library licences", "libjpeg-turbo-LICENSE.txt"))
    add(Notice("Independent JPEG Group", "IJG licence", "IJG-README.txt"))
    add(Notice("Android NDK", "Runtime notices", "NDK-NOTICE.txt"))
    add(Notice("Android NDK toolchain", "Compiler notices", "NDK-toolchain-NOTICE.txt"))
    if (BuildConfig.OCR_TOOLS) {
        add(Notice("Tesseract", "Apache 2.0", "licenses/tesseract.txt"))
        add(Notice("Tesseract4Android 4.9.0", "Apache 2.0", "licenses/wrapper.txt"))
        add(Notice("English OCR model", "Tessdata fast", "licenses/tessdata_fast.txt"))
        add(Notice("Leptonica", "BSD-style licence", "licenses/leptonica.txt"))
        add(Notice("JPEG for OCR", "IJG licence", "licenses/libjpeg.txt"))
        add(Notice("libpng", "PNG licence", "licenses/libpng.txt"))
    }
}

@Composable
internal fun LicencePage(selected: String?, select: (String?) -> Unit) {
    val assets = LocalContext.current.assets
    val entry = notices.find { it.asset == selected }
    var query by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val back = { select(null) }
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (entry == null) {
            HerbSearch(query, "Search licences") { query = it.take(100) }
            val matches = notices.filter { (it.name + " " + it.terms).contains(query.trim(), true) }
            if (matches.isEmpty()) Text("No matching licences", Modifier.padding(vertical = 20.dp))
            LazyColumn(state = list) {
                items(matches, key = { it.asset }) { item ->
                    SettingsEntry(item.name, item.terms, R.drawable.ic_shell_document) { select(item.asset) }
                }
            }
        } else key(entry.asset) {
            TextButton(onClick = back) { Text("All licences") }
            Text(entry.name, style = DocumentTypography.screenTitle)
            val paragraphs by produceState<List<String>?>(null, entry) {
                value = withContext(Dispatchers.IO) {
                    try {
                        assets.open(entry.asset).bufferedReader().use { reader ->
                            reader.lineSequence().chunked(20).map { it.joinToString("\n") }.toList()
                        }
                    } catch (_: java.io.IOException) { listOf("This notice could not be opened.") }
                }
            }
            if (paragraphs == null) LinearProgressIndicator()
            LazyColumn(contentPadding = PaddingValues(vertical = 16.dp)) {
                items(paragraphs.orEmpty()) { Text(it, style = DocumentTypography.body) }
            }
        }
    }
}
