package com.simplecraft.pdfcraft.ocr

import android.content.Context
import android.net.Uri
import com.simplecraft.pdfcraft.BuildConfig
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal data class OcrModel(val id: String, val language: String, val script: String, val bytes: Long, val sha256: String)
internal const val MODEL_REVISION = "87416418657359cb625c412a48b6e1d6d41c29bd"
internal val ocrModels = listOf(
    OcrModel("eng", "English", "Latin", 4113088, "7d4322bd2a7749724879683fc3912cb542f19906c83bcc1a52132556427170b2"),
    OcrModel("fra", "French", "Latin", 1130365, "ced037562e8c80c13122dece28dd477d399af80911a28791a66a63ac1e3445ca"),
    OcrModel("hin", "Hindi", "Devanagari", 1122751, "4c73ffc59d497c186b19d1e90f5d721d678ea6b2e277b719bee4e2af12271825"),
)
private val catalog = ocrModels.associateBy(OcrModel::id)

internal class OcrModels(private val context: Context) {
    val root = File(context.noBackupFilesDir, "ocr-tessdata-fast-" + MODEL_REVISION.take(12))
    private val directory get() = File(root, "tessdata")

    fun bundled() {
        check(BuildConfig.OCR_TOOLS)
        val english = ocrModels.first()
        if (!installed(english)) context.assets.open("tessdata/eng.traineddata").use { install(english, it) }
    }

    fun installed(model: OcrModel): Boolean {
        val file = File(directory, model.id + ".traineddata")
        return runCatching { catalog[model.id] == model && file.length() == model.bytes && file.inputStream().use { digest(it) } == model.sha256 }
            .getOrDefault(false)
    }

    fun import(model: OcrModel, uri: Uri) {
        require(model.id != "eng" && uri.scheme == "content")
        val source = context.contentResolver.openInputStream(uri) ?: error("Model file unavailable.")
        source.use { install(model, it) }
    }

    fun remove(model: OcrModel): Boolean {
        require(model.id != "eng" && catalog[model.id] == model)
        return Files.deleteIfExists(File(directory, model.id + ".traineddata").toPath())
    }

    fun qualifiedLanguages(selection: String): Boolean {
        if (selection.length !in 3..11) return false
        val ids = selection.split('+')
        return ids.size in 1..3 && ids.distinct() == ids && ids.all { catalog[it]?.let(::installed) == true }
    }

    private fun install(model: OcrModel, source: InputStream) {
        require(catalog[model.id] == model)
        check(directory.isDirectory || directory.mkdirs()) { "Model storage unavailable." }
        val temporary = File.createTempFile(model.id + "-", ".part", directory)
        try {
            temporary.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var bytes = 0L
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    bytes += count
                    require(bytes <= model.bytes) { "Model file exceeds the catalogue size." }
                    output.write(buffer, 0, count)
                }
                require(bytes == model.bytes) { "Model file is incomplete or incompatible." }
                output.fd.sync()
            }
            require(temporary.inputStream().use { digest(it) } == model.sha256) { "Model checksum does not match the trusted catalogue." }
            Files.move(temporary.toPath(), File(directory, model.id + ".traineddata").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    private fun digest(stream: InputStream): String {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}
