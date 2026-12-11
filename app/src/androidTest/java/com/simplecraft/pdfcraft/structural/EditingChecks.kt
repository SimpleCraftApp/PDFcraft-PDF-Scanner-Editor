package com.simplecraft.pdfcraft.structural

import android.content.Context
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import kotlin.system.measureTimeMillis

internal suspend fun verifyEditing(context: Context, fixtures: Context, retain: Boolean): String = withTimeout(120_000) {
    val sourceDir = File(context.filesDir, "documents/edit-test-" + UUID.randomUUID()).apply { check(mkdirs()) }
    val destinationDir = File(context.cacheDir, "edit-test-" + UUID.randomUUID())
    try {
        fun copy(name: String): File = File(sourceDir, name).also { file ->
            fixtures.assets.open("editing/" + name).use { from -> file.outputStream().use { from.copyTo(it) } }
        }
        fun input(file: File): StructuralInput =
            StructuralInput.granted(context, FileProvider.getUriForFile(context, context.packageName + ".documents", file)) { true }
        val original = copy("forms.pdf")
        val source = input(original)
        val protected = input(copy("protected.pdf"))
        val transaction = StructuralTransaction(context)
        val (hash, report) = transaction.snapshot(source)
        check(report.pages == 2 && report.features and FORMS != 0)
        val fields = transaction.editingFields(source, 0, hash)
        check(fields.map { it.name } == listOf("Name", "Accepted"))
        check(fields[0].value == "Before" && fields[1].options == listOf("/Off", "/Yes"))
        val annotations = EditKind.entries.filter { it != EditKind.FIELD }.mapIndexed { index, kind ->
            val x = 950 + index % 4 * 1900
            val y = 1200 + index / 4 * 1400
            PdfEdit(kind, 0, listOf(EditPoint(x, y), EditPoint(x + 1450, y + 560)),
                color = if (kind == EditKind.HIGHLIGHT) 0xf0be2a else 0x162c57,
                text = when (kind) { EditKind.NOTE -> "Comment"; EditKind.TEXT -> "Label"; EditKind.STAMP -> "Approved"; else -> "" })
        }
        val valueChanges = listOf(PdfEdit(EditKind.FIELD, 0, field = 0, text = "Stage Seven"),
            PdfEdit(EditKind.FIELD, 0, field = 1, text = "/Yes"))
        val operation = Operation.Edit(annotations + valueChanges)
        val publisher = PrivateDestination(context, destinationDir)
        val output = listOf("edited.pdf")
        lateinit var result: CompletedJob
        val elapsed = measureTimeMillis {
            result = transaction.execute(listOf(source.expecting(hash)), operation, output, byteArrayOf(), publisher)
        }
        val file = File(checkNotNull(result.outputs.single().path))
        check(file.isFile && result.reports.single().pages == 2)
        val (newHash, _) = transaction.snapshot(source)
        check(newHash == hash)
        val (protectedHash, protectedReport) = transaction.snapshot(protected)
        check(protectedReport.features and SIGNATURE != 0)
        val signature = transaction.editingFields(protected, -1, protectedHash).single()
        check(signature.name == "Signature sample" && signature.value.contains("out of bounds"))
        check(runCatching {
            transaction.execute(listOf(protected), operation, output, byteArrayOf(), publisher)
        }.exceptionOrNull().let { it is StructuralException && it.error == StructuralError.SIGNED_DOCUMENT })
        check(runCatching {
            transaction.execute(listOf(source), operation, output, byteArrayOf(), publisher) {
                if (it == Phase.VALIDATING) throw CancellationException("Cancelled before publication")
            }
        }.exceptionOrNull() is CancellationException)
        check(destinationDir.listFiles()?.size == 1)
        if (retain) file.copyTo(File(context.cacheDir, "stage7-editing-independent.pdf"), overwrite = true)
        val native = result.reports.single()
        "Verified 12 annotation appearances, two form edits, preserved source and signed-document protection. " +
            "End-to-end " + elapsed + "ms, native write " + native.writeMs + "ms, reopen " + native.validateMs + "ms."
    } finally {
        destinationDir.deleteRecursively()
        sourceDir.deleteRecursively()
    }
}
