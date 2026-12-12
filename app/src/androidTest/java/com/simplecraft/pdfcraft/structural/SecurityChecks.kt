package com.simplecraft.pdfcraft.structural

import android.content.Context
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlin.system.measureTimeMillis

internal suspend fun verifySecurity(context: Context, fixtures: Context): String {
    val root = File(context.filesDir, "documents/security-" + UUID.randomUUID()).apply { check(mkdirs()) }
    val transaction = StructuralTransaction(context)
    val destination = PrivateDestination(context, File(root, "output"))
    fun uri(file: File) = FileProvider.getUriForFile(context, context.packageName + ".documents", file)
    val pdf = File(root, "source.pdf")
    try {
        fixtures.assets.open("content/content.pdf").use { input -> pdf.outputStream().use { input.copyTo(it) } }
        val source = securityInput(context, uri(pdf))
        val hash = transaction.snapshot(source).first
        val user = generatedPassword()
        val owner = generatedPassword()
        suspend fun transform(file: File, action: Int, vararg fields: String): File {
            val job = transaction.execute(listOf(securityInput(context, uri(file))), Operation.Security(action, 0),
                listOf("Test.pdf"), fields.joinToString(31.toChar().toString()).toByteArray(), destination)
            return File(checkNotNull(job.outputs.single().path))
        }
        val encryption = measureTimeMillis {
            val protected = transform(pdf, 0, "", user, owner)
            val encrypted = securityInput(context, uri(protected))
            check(transaction.inspect(encrypted, user.toByteArray()).requireSuccess().features and ENCRYPTED != 0)
            check(transaction.inspect(encrypted, byteArrayOf()).error == StructuralError.PASSWORD)
            check(runCatching { transform(protected, 2, user, "", "") }.isFailure)
            val next = generatedPassword()
            val rotated = transform(protected, 1, owner, generatedPassword(), next)
            val plain = transform(rotated, 2, next, "", "")
            check(transaction.snapshot(securityInput(context, uri(plain))).second.pages == 2)
        }
        val raster = measureTimeMillis {
            val output = rasterCopy(context, uri(pdf), hash, listOf(Removal(0, 0, 0, 10000, 1500)), destination)
            File(checkNotNull(output.single().path)).copyTo(File(context.cacheDir, "stage10-proof.pdf"), overwrite = true)
        }
        val clean = rasterCopy(context, uri(pdf), hash, emptyList(), destination)
        File(checkNotNull(clean.single().path)).copyTo(File(context.cacheDir, "stage10-clean.pdf"), overwrite = true)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val store = PrivateStore(context, File(root, "test-vault")) { key }
        val vault = measureTimeMillis {
            store.importPdf(uri(pdf))
            val sealed = store.entries().single()
            val original = sealed.readBytes()
            check(!original.decodeToString().contains("%PDF-"))
            val other = PrivateStore(context, sealed.parentFile!!) {
                KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            }
            check(runCatching { other.view(sealed, 0) }.isFailure)
            for (length in listOf(4, 72, original.size - 1)) {
                sealed.writeBytes(original.copyOf(length))
                check(runCatching { store.export(sealed, destination) }.isFailure)
            }
            sealed.writeBytes(original)
            val preview = store.view(sealed, 0)
            check(preview.second == 2)
            preview.first.recycle()
            val exported = store.export(sealed, destination)
            check(File(checkNotNull(exported.single().path)).readBytes().contentEquals(pdf.readBytes()))
            sealed.appendBytes(byteArrayOf(1))
            check(runCatching { store.view(sealed, 0) }.isFailure)
            val damaged = sealed.readBytes().dropLast(1).toByteArray()
            damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
            sealed.writeBytes(damaged)
            check(runCatching { store.export(sealed, destination) }.isFailure)
            check(sealed.delete() && store.entries().isEmpty())
        }
        check(transaction.snapshot(source).first == hash)
        return "passwordRoundTripMs=$encryption rasterMs=$raster vaultTestKeyMs=$vault"
    } finally { root.deleteRecursively() }
}
