package com.simplecraft.pdfcraft.reader

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.simplecraft.pdfcraft.ui.theme.DocumentSpacing

@Composable
internal fun ReaderPage(
    state: ReaderState,
    session: ReaderSession,
    onClose: () -> Unit,
    onDetails: () -> Unit,
    onShare: () -> Unit,
    onChoose: () -> Unit,
    onRotate: (() -> Unit)? = null,
    onOrganise: (() -> Unit)? = null,
    onCompress: (() -> Unit)? = null,
    onConvert: ((Int) -> Unit)? = null,
    onEdit: ((Int) -> Unit)? = null,
    onOcr: ((Int) -> Unit)? = null,
    onContent: ((Int) -> Unit)? = null,
    showBookmarks: Boolean = false,
    consumeBookmarks: () -> Unit = {},
) {
    if (state is ReaderState.Locked || state is ReaderState.Ready && state.requiresPassword) com.simplecraft.pdfcraft.ProtectScreen()
    val export = rememberTextExport(session)
    if (state is ReaderState.Ready) {
        PremiumReader(state, session, onClose, onDetails, onShare, onChoose, export, onRotate, onOrganise, onCompress, onConvert, onEdit, onOcr, onContent, showBookmarks, consumeBookmarks)
        return
    }
    Column(Modifier.fillMaxSize()) {
        ReaderHeader(state.name ?: "PDF reader", onClose)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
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
                is ReaderState.Ready -> Unit
            }
        }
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
    HerbDialog(properties = androidx.compose.ui.window.DialogProperties(securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn), onDismissRequest = onClose, title = { Text("Open locked PDF") },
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
internal fun ReaderFailure(failure: PdfFailure, retry: () -> Unit, choose: () -> Unit) {
    val message = when (failure) {
        PdfFailure.TEXT_UNAVAILABLE -> "This page does not expose usable text."
        PdfFailure.TEXT_LIMIT -> "This text exceeds the reader’s limit."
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
