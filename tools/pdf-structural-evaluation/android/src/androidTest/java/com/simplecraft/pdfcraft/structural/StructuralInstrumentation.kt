package com.simplecraft.pdfcraft.structural

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

class StructuralInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val output = Bundle()
        val result = runCatching { runBlocking { withTimeout(120_000) { exercise(targetContext) } } }
        output.putString("structural", if (result.isSuccess) "PASS" else "FAIL")
        result.exceptionOrNull()?.let { error -> output.putString("error",
            if (error is StructuralException) error.error.name else error.javaClass.simpleName) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, output)
    }
}

private suspend fun exercise(context: Context) {
    val fixture = File.createTempFile("structural-fixture-", ".pdf", context.cacheDir)
    var directory: File? = null
    try {
        withContext(Dispatchers.IO) {
            val pdf = PdfDocument()
            try {
                for (index in 0..2) {
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(300 + index * 31, 500, index + 1).create())
                    page.canvas.drawText("Synthetic page ${index + 1}", 20f, 50f, Paint().apply { textSize = 20f })
                    pdf.finishPage(page)
                }
                fixture.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
        }
        val original = privateRead(fixture) { withContext(Dispatchers.IO) { fingerprint(it, MAX_BYTES) } }
        val input = StructuralInput({
            AssetFileDescriptor(ParcelFileDescriptor.open(fixture, ParcelFileDescriptor.MODE_READ_ONLY), 0, fixture.length())
        })
        val transaction = StructuralTransaction(context)
        val phases = ArrayList<Phase>()
        val result = transaction.execute(listOf(input), Operation.Split(listOf(1)), listOf("one.pdf", "tail.pdf"),
            byteArrayOf(), PrivateDestination(context), phases::add)
        directory = File(checkNotNull(result.outputs.first().path)).parentFile
        check(result.reports.map { it.pages } == listOf(1, 2) && phases.last() == Phase.COMPLETE)
        check(Phase.VALIDATING in phases && Phase.VERIFYING in phases)
        val tail = File(checkNotNull(result.outputs.last().path))
        IsolatedStructuralEngine(context).use { engine ->
            privateRead(tail) {
                check(engine.inspect(it, byteArrayOf(), 30).requireSuccess().pages == 2)
                check(engine.sample(it, intArrayOf(0, 1)).contentEquals(intArrayOf(2, 331, 500, 362, 500)))
            }
        }
        val denied = StructuralInput(input.open, { false })
        val inaccessible = runCatching {
            transaction.execute(listOf(denied), Operation.Extract(listOf(0)), listOf("denied.pdf"),
                byteArrayOf(), PrivateDestination(context))
        }.exceptionOrNull()
        check((inaccessible as? StructuralException)?.error == StructuralError.SOURCE)

        val pipe = StructuralInput({
            val fds = ParcelFileDescriptor.createPipe()
            thread(name = "structural-fixture-pipe") {
                ParcelFileDescriptor.AutoCloseOutputStream(fds[1]).use { stream ->
                    fixture.inputStream().use { it.copyTo(stream) }
                }
            }
            AssetFileDescriptor(fds[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        })
        val publishing = CompletableDeferred<Unit>()
        val ready = CompletableDeferred<Unit>()
        val pausedDestination = object : OutputDestination {
            override suspend fun publish(id: UUID, names: List<String>, artifacts: List<Artifact>, inputUris: List<Uri>,
                sources: List<ParcelFileDescriptor>, phase: (Phase) -> Unit): List<Uri> {
                publishing.complete(Unit)
                ready.await()
                error("Cancelled job reached commit")
            }
        }
        val secret = byteArrayOf(65, 66)
        val cancelled = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.currentCoroutineContext()).launch {
            transaction.execute(listOf(pipe), Operation.Extract(listOf(2)), listOf("cancelled.pdf"), secret, pausedDestination)
        }
        publishing.await()
        cancelled.cancelAndJoin()
        check(cancelled.isCancelled && secret.all { it == 0.toByte() })
        val after = privateRead(fixture) { withContext(Dispatchers.IO) { fingerprint(it, MAX_BYTES) } }
        check(after == original)
        check(File(context.cacheDir, "pdf-structural-stage").listFiles().orEmpty().isEmpty())
    } finally {
        withContext(Dispatchers.IO) {
            fixture.delete()
            directory?.deleteRecursively()
        }
    }
}
