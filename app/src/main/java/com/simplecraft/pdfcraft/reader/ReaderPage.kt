package com.simplecraft.pdfcraft.reader

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing

@Composable
internal fun ReaderPage(
    state: ReaderState,
    session: ReaderSession,
    onPage: (Int) -> Unit,
    onClose: () -> Unit,
    onDetails: () -> Unit,
    onChoose: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { session.sizeChanged(it.width, it.height) },
            contentAlignment = Alignment.Center) {
            when (state) {
                ReaderState.Closed, ReaderState.Closing -> CircularProgressIndicator()
                is ReaderState.Opening -> {
                    val copied = state.copied
                    val total = state.total
                    Column(Modifier.padding(DocumentSpacing.screen), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(DocumentSpacing.item)) {
                        Text(if (copied == null) "Opening PDF…" else "Preparing PDF…")
                        if (copied != null && total != null && total > 0) {
                            LinearProgressIndicator(progress = { (copied.toDouble() / total).toFloat().coerceIn(0f, 1f) })
                        } else CircularProgressIndicator()
                        TextButton(onClick = onClose) { Text("Cancel") }
                    }
                }
                is ReaderState.Locked -> PasswordDialog(state.retry, session::submitPassword, onClose)
                is ReaderState.Failed -> ReaderFailure(state.reason, session::retry, onChoose)
                is ReaderState.Ready -> when {
                    state.bitmap != null -> {
                        val bitmap = remember(state.bitmap) { state.bitmap.asImageBitmap() }
                        Image(bitmap, "PDF page ${state.page + 1} of ${state.count}", Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit)
                    }
                    state.pageFailure != null -> ReaderFailure(state.pageFailure, { onPage(state.page) }, onChoose)
                    else -> CircularProgressIndicator()
                }
            }
        }
        if (state is ReaderState.Ready) {
            ReaderControls(state, onPage)
            if (!state.capabilities.enhancedAppearances) {
                Text("This Android version may omit some form values or annotations.",
                    Modifier.padding(horizontal = DocumentSpacing.screen),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (state !is ReaderState.Locked) {
            TextButton(onClick = onDetails, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Document details") }
        }
    }
}

@Composable
private fun ReaderControls(state: ReaderState.Ready, onPage: (Int) -> Unit) {
    var jumping by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { onPage(state.page - 1) }, enabled = state.page > 0) { Text("Previous") }
        TextButton(onClick = { jumping = true }) { Text("${state.page + 1} of ${state.count}") }
        TextButton(onClick = { onPage(state.page + 1) }, enabled = state.page + 1 < state.count) { Text("Next") }
    }
    if (jumping) {
        var text by remember { mutableStateOf((state.page + 1).toString()) }
        val page = text.toIntOrNull()?.takeIf { it in 1..state.count }
        fun submit() { if (page != null) { jumping = false; onPage(page - 1) } }
        AlertDialog(onDismissRequest = { jumping = false }, title = { Text("Go to page") },
            text = {
                OutlinedTextField(text, { value ->
                    if (value.length <= state.count.toString().length && value.all(Char::isDigit)) text = value
                }, label = { Text("Page number") }, singleLine = true, isError = text.isNotEmpty() && page == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }))
            },
            confirmButton = { TextButton(onClick = ::submit, enabled = page != null) { Text("Go") } },
            dismissButton = { TextButton(onClick = { jumping = false }) { Text("Cancel") } })
    }
}

@Composable
private fun PasswordDialog(retry: Boolean, onPassword: (String) -> Unit, onClose: () -> Unit) {
    var password by remember { mutableStateOf("") }
    fun submit() {
        if (password.isNotEmpty()) {
            onPassword(password)
            password = ""
        }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text("Open locked PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(DocumentSpacing.item)) {
                Text(if (retry) "The password was rejected, or this PDF uses unsupported encryption."
                    else "Enter the PDF password if you have one. This Android renderer may also reject unsupported encryption.")
                OutlinedTextField(password, { if (it.length <= MAX_PASSWORD_LENGTH) password = it },
                    singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }))
            }
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = password.isNotEmpty()) { Text("Open PDF") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } })
}

@Composable
private fun ReaderFailure(failure: PdfFailure, retry: () -> Unit, choose: () -> Unit) {
    val message = when (failure) {
        PdfFailure.ACCESS_REVOKED -> "PDF access expired. Choose the file again to restore access."
        PdfFailure.SOURCE_CHANGED -> "The PDF changed while it was open. Reopen it to see the current file."
        PdfFailure.SOURCE_UNAVAILABLE -> "The file or its storage provider is unavailable."
        PdfFailure.SOURCE_LIMIT -> "This PDF exceeds the reader’s file size or page count limit."
        PdfFailure.STORAGE_LIMIT -> "There isn’t enough free space to prepare this PDF."
        PdfFailure.PASSWORD_UNAVAILABLE -> "This PDF is locked or uses unsupported encryption. This Android version cannot open it with a password."
        PdfFailure.UNSUPPORTED_OR_DAMAGED -> "This PDF is damaged or uses a format this Android renderer cannot open."
        PdfFailure.PASSWORD_REQUIRED_OR_UNSUPPORTED, PdfFailure.PASSWORD_REJECTED_OR_UNSUPPORTED ->
            "This PDF could not be unlocked."
        PdfFailure.INVALID_PAGE, PdfFailure.RENDER_FAILED -> "This page could not be displayed."
        PdfFailure.MEMORY_LIMIT -> "There isn’t enough memory to display this page."
        PdfFailure.WORKER_FAILED -> "The PDF renderer stopped or took too long. Try opening the PDF again."
        PdfFailure.READER_BUSY -> "A PDF is already open in another window."
    }
    Column(Modifier.padding(DocumentSpacing.screen), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DocumentSpacing.item)) {
        Text(message)
        if (failure in setOf(PdfFailure.SOURCE_CHANGED, PdfFailure.SOURCE_UNAVAILABLE, PdfFailure.STORAGE_LIMIT, PdfFailure.RENDER_FAILED,
                PdfFailure.MEMORY_LIMIT, PdfFailure.WORKER_FAILED, PdfFailure.READER_BUSY)) {
            TextButton(onClick = retry) { Text("Try again") }
        }
        if (failure == PdfFailure.ACCESS_REVOKED || failure == PdfFailure.SOURCE_UNAVAILABLE) {
            TextButton(onClick = choose) { Text("Choose PDF") }
        }
    }
}
