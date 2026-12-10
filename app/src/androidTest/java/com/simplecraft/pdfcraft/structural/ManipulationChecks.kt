package com.simplecraft.pdfcraft.structural

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.os.ParcelFileDescriptor
import com.simplecraft.pdfcraft.BuildConfig
import kotlinx.coroutines.withTimeout
import java.io.File
import java.security.MessageDigest

internal suspend fun verifyManipulation(context: Context) = withTimeout(120_000) {
    check(BuildConfig.STRUCTURAL_TOOLS)
    val staging = File(context.cacheDir, "processing-check-${java.util.UUID.randomUUID()}").apply { check(mkdir()) }
    try {
        val first = unadornedPdf(File(staging, "first.pdf"), listOf(300, 330, 360))
        val other = unadornedPdf(File(staging, "other.pdf"), listOf(400, 430, 460))
        fun source(file: File) = StructuralInput({
            AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length())
        })
        fun hash(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).toList()
        val originals = listOf(first, other).map(::hash)
        val transaction = StructuralTransaction(context)
        val target = File(staging, "outputs").apply { mkdir() }
        val destination = PrivateDestination(context, target, "EXTRACT")
        val operations = listOf(
            Triple(Operation.Merge(listOf(PageRef(1, 0), PageRef(0, 1))), listOf(first, other), listOf(2)),
            Triple(Operation.SplitRanges(listOf(0..0, 1..2)), listOf(first), listOf(1, 2)),
            Triple(Operation.Extract(listOf(0, 2)), listOf(first), listOf(2)),
            Triple(Operation.Rotate(listOf(1), 90), listOf(first), listOf(3)),
            Triple(Operation.Delete(listOf(1)), listOf(first), listOf(2)),
            Triple(Operation.Duplicate(listOf(0, 0)), listOf(first), listOf(5)),
        )
        for ((operation, documents, counts) in operations) {
            val phases = ArrayList<Phase>()
            val result = transaction.execute(documents.map(::source), operation,
                counts.indices.map { "Output-$it.pdf" }, byteArrayOf(), destination, phases::add)
            check(phases.last() == Phase.COMPLETE && result.reports.map { it.pages } == counts)
            for ((index, uri) in result.outputs.withIndex()) {
                val output = File(checkNotNull(uri.path))
                IsolatedStructuralEngine(context).use { engine ->
                    privateRead(output) {
                        check(engine.inspect(it, byteArrayOf(), 30).pages == counts[index])
                        val geometry = engine.sample(it, intArrayOf(0))
                        if (operation is Operation.Merge) check(geometry.contentEquals(intArrayOf(2, 400, 500)))
                    }
                }
            }
            check(File(target, "${result.id}/result.json").isFile)
            check(listOf(first, other).map(::hash) == originals)
        }
        val invalid = runCatching {
            transaction.execute(listOf(source(first)), Operation.Delete(listOf(0, 1, 2)),
                listOf("Invalid.pdf"), byteArrayOf(), destination)
        }.exceptionOrNull()
        check((invalid as? StructuralException)?.error == StructuralError.INVALID_REQUEST)
        check(target.listFiles()?.size == operations.size)
    } finally { staging.deleteRecursively() }
}
