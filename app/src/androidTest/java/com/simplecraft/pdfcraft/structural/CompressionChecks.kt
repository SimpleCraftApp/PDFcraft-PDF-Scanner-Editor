package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.ParcelFileDescriptor
import com.simplecraft.pdfcraft.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.random.Random
import kotlin.system.measureTimeMillis

internal suspend fun verifyCompression(context: Context): String = withTimeout(120_000) {
    check(BuildConfig.STRUCTURAL_TOOLS)
    val workspace = File(context.cacheDir, "compression-check-${UUID.randomUUID()}").apply { check(mkdir()) }
    try {
        val input = File(workspace, "original.pdf").apply { writeCompressionFixture(this) }
        val source = StructuralInput({
            AssetFileDescriptor(ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY), 0, input.length())
        })
        val before = privateRead(input) { fingerprint(it, MAX_BYTES) }
        val transaction = StructuralTransaction(context)
        val outputs = File(workspace, "outputs").apply { check(mkdir()) }
        val destination = PrivateDestination(context, outputs, "COMPRESS")
        val (size, inspection) = transaction.inspectCompression(source)
        check(size == before.bytes && inspection.images?.images == 1 && inspection.pages == 1)
        val metrics = mutableListOf<String>()
        suspend fun run(name: String, request: CompressionRequest): CompressionOutcome {
            val phases = arrayListOf<Phase>()
            lateinit var result: CompletedJob
            val ms = measureTimeMillis {
                result = transaction.execute(listOf(source), Operation.Compress(request), listOf("$name.pdf"),
                    byteArrayOf(), destination, phases::add)
            }
            val outcome = checkNotNull(result.compression)
            val artifact = File(checkNotNull(result.outputs.single().path))
            check(artifact.length() == outcome.outputBytes && artifact.length() < size)
            check(result.reports.single().pages == 1 && phases.last() == Phase.COMPLETE)
            check(privateRead(input) { fingerprint(it, MAX_BYTES) } == before)
            metrics += "$name=${outcome.outputBytes}B/${outcome.attempts}attempts/${ms}ms"
            return outcome
        }
        val lossless = run("lossless", CompressionRequest(CompressionSettings(0, 0)))
        val quality = CompressionSettings(300, 92)
        val miss = run("target-miss", CompressionRequest(quality, TargetCompression(1024, 120, 60, allowGray = true)))
        check(miss.attempts == 4 && miss.outputBytes > 1024 && miss.outputBytes < lossless.outputBytes)
        val hit = run("target-hit", CompressionRequest(quality, TargetCompression(before.bytes / 2)))
        check(hit.outputBytes <= before.bytes / 2 && hit.attempts in 1..3)
        val completed = outputs.listFiles()?.size
        try {
            transaction.execute(listOf(source), Operation.Compress(CompressionRequest(quality)),
                listOf("Cancelled.pdf"), byteArrayOf(), destination) { phase ->
                if (phase == Phase.PROCESSING) throw CancellationException("Cancel before native processing")
            }
            error("Expected cancellation")
        } catch (_: CancellationException) {
            check(outputs.listFiles()?.size == completed)
        }
        run("after-cancel", CompressionRequest(CompressionSettings(120, 62)))
        "source=${before.bytes}B ${metrics.joinToString(" ")}"
    } finally {
        workspace.deleteRecursively()
    }
}

private fun writeCompressionFixture(file: File) {
    val pdf = ByteArrayOutputStream()
    fun ascii(value: String) = pdf.write(value.toByteArray(Charsets.US_ASCII))
    fun stream(dictionary: String, bytes: ByteArray) {
        ascii("<< /Length ${bytes.size} $dictionary >>\nstream\n")
        pdf.write(bytes)
        ascii("\nendstream\n")
    }
    val offsets = mutableListOf<Int>()
    fun obj(body: () -> Unit) {
        offsets += pdf.size()
        ascii("${offsets.size} 0 obj\n")
        body()
        ascii("\nendobj\n")
    }
    ascii("%PDF-1.4\n")
    obj { ascii("<< /Type /Catalog /Pages 2 0 R >>") }
    obj { ascii("<< /Type /Pages /Count 1 /Kids [3 0 R] >>") }
    obj { ascii("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] /Resources " +
        "<< /XObject << /Scan 5 0 R >> /Font << /F1 6 0 R >> >> /Contents 4 0 R >>") }
    val content = "q 200 0 0 150 28 70 cm /Scan Do Q\n" +
        "BT /F1 12 Tf 28 360 Td (Searchable fixture) Tj ET\n" + "q Q\n".repeat(20_000)
    obj { stream("", content.toByteArray(Charsets.US_ASCII)) }
    val noise = Random(61)
    val pixels = ByteArray(1000 * 750 * 3) { noise.nextInt(190, 256).toByte() }
    obj { stream("/Type /XObject /Subtype /Image /Width 1000 /Height 750 /ColorSpace /DeviceRGB /BitsPerComponent 8", pixels) }
    obj { ascii("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>") }
    val xref = pdf.size()
    ascii("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n")
    offsets.forEach { ascii(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
    ascii("trailer\n<< /Size ${offsets.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
    file.writeBytes(pdf.toByteArray())
}
