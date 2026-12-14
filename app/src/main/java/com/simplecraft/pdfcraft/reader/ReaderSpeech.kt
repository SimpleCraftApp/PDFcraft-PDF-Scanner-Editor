package com.simplecraft.pdfcraft.reader

import com.simplecraft.pdfcraft.ui.components.HerbDialog
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.BreakIterator
import java.util.Locale

internal fun isOfflineSpeechVoice(networkRequired: Boolean, features: Set<String>): Boolean =
    !networkRequired && "notInstalled" !in features

internal fun speechSegments(text: String, max: Int = 420): List<String> {
    require(max >= 2)
    val sentences = BreakIterator.getSentenceInstance(Locale.ROOT).apply { setText(text) }
    return buildList {
        var from = sentences.first()
        var end = sentences.next()
        while (end != BreakIterator.DONE) {
            while (from < end) {
                var stop = unicodeEnd(text, minOf(end, from + max))
                if (stop < end) {
                    val space = text.lastIndexOf(' ', stop - 1)
                    if (space > from + max / 2) stop = space + 1
                }
                text.substring(from, stop).trim().takeIf(String::isNotEmpty)?.let(::add)
                from = stop
            }
            end = sentences.next()
        }
    }
}

private class ReaderSpeech(
    context: Context, private val session: ReaderSession, private val scope: CoroutineScope,
    firstPage: Int, private val count: Int, private val passage: String?,
) {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val audio = app.getSystemService(AudioManager::class.java)
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener({ if (it < 0) pause() }, main).build()
    private var focused = false
    private var closed = false
    private var load: Job? = null
    private var utterance: String? = null
    private var serial = 0L
    private var engine: TextToSpeech? = null
    var voices by mutableStateOf(emptyList<Voice>())
        private set
    var voice by mutableStateOf<Voice?>(null)
    var ready by mutableStateOf(false)
        private set
    var page by mutableIntStateOf(firstPage)
        private set
    var segments by mutableStateOf(emptyList<String>())
        private set
    var segment by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var status by mutableStateOf<String?>(null)
        private set
    var nextPages by mutableStateOf(passage == null)
    var rate by mutableFloatStateOf(1f)
    var pitch by mutableFloatStateOf(1f)

    fun start() {
        engine = TextToSpeech(app) { result ->
            main.post {
                if (closed) return@post
                ready = true
                val tts = engine
                if (result != TextToSpeech.SUCCESS || tts == null) {
                    status = "No Android speech engine is available."
                    return@post
                }
                voices = tts.voices.orEmpty().filter { isOfflineSpeechVoice(it.isNetworkConnectionRequired, it.features) }
                    .sortedWith(compareBy<Voice> { it.locale.language != Locale.getDefault().language }
                        .thenBy { it.locale.toLanguageTag() }.thenBy { it.name })
                voice = voices.firstOrNull()
                if (voice == null) status = "No installed offline voice is available."
                tts.setAudioAttributes(attributes)
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        main.post { if (!closed && playing && utteranceId == utterance) advance() }
                    }
                    @Deprecated("Legacy speech callback")
                    override fun onError(utteranceId: String?) {
                        main.post { if (!closed && utteranceId == utterance) fail("The offline voice could not read this segment.") }
                    }
                })
            }
        }
    }

    fun play() {
        if (closed || voice == null || loading) return
        if (!focused) {
            if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                status = "Audio is in use. Try again when it is available."
                return
            }
            focused = true
        }
        playing = true
        if (segments.isEmpty()) loadPage(page) else speak()
    }

    fun pause() {
        load?.cancel()
        load = null
        loading = false
        playing = false
        utterance = null
        engine?.stop()
        if (focused) audio.abandonAudioFocusRequest(focus)
        focused = false
    }

    fun stop() {
        pause()
        segment = 0
    }

    fun skip(delta: Int) {
        if (segments.isEmpty()) return
        segment = (segment + delta).coerceIn(0, segments.lastIndex)
        if (playing) speak()
    }

    fun close() {
        closed = true
        pause()
        segments = emptyList()
        engine?.shutdown()
        engine = null
    }

    private fun advance() {
        if (segment < segments.lastIndex) { segment++; speak() }
        else if (nextPages && passage == null && page + 1 < count) loadPage(page + 1)
        else stop()
    }

    private fun loadPage(target: Int) {
        loading = true
        load?.cancel()
        load = scope.launch {
            try {
                val pages = if (nextPages && passage == null) target until count else target..target
                for (index in pages) {
                    val extracted = if (passage != null) PdfPageText(passage, false) else session.extractPage(index, background = true)
                    if (extracted.partial) { fail("Page ${index + 1} exceeds the speech text limit."); return@launch }
                    val parts = speechSegments(extracted.text, minOf(420, TextToSpeech.getMaxSpeechInputLength()))
                    if (parts.isEmpty()) continue
                    page = index
                    segments = parts
                    segment = 0
                    loading = false
                    if (playing) speak()
                    return@launch
                }
                fail(if (pages.first == pages.last) "This page has no text that can be read aloud."
                    else "No more pages with usable text.")
            } catch (e: CancellationException) { throw e }
            catch (_: PdfException) { fail("Text could not be loaded for speech.") }
        }
    }

    private fun speak() {
        val tts = engine ?: return fail("The speech engine is unavailable.")
        val chosen = voice ?: return fail("Choose an installed offline voice.")
        val text = segments.getOrNull(segment) ?: return stop()
        if (!isOfflineSpeechVoice(chosen.isNetworkConnectionRequired, chosen.features) ||
            tts.setVoice(chosen) != TextToSpeech.SUCCESS || tts.voice?.name != chosen.name ||
            tts.voice?.isNetworkConnectionRequired != false
        ) return fail("The selected offline voice is unavailable.")
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
        val id = (++serial).toString()
        utterance = id
        status = null
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) fail("Speech could not start.")
    }

    private fun fail(message: String) {
        pause()
        status = message
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSpeechPanel(session: ReaderSession, page: Int, count: Int, passage: String?, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember(session, passage) { ReaderSpeech(context, session, scope, page, count, passage) }
    DisposableEffect(player) { player.start(); onDispose { player.close() } }
    val lifecycle = (context.readerActivity() as? LifecycleOwner)?.lifecycle
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.pause() }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    var chooseVoice by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = dismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text("Read aloud", style = MaterialTheme.typography.titleMedium)
            if (!player.ready || player.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            player.status?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp)) }
            if (player.voices.isNotEmpty()) {
                TextButton(onClick = { chooseVoice = true }) {
                    Text("Offline voice · ${player.voice?.locale?.getDisplayName().orEmpty()}")
                }
                Text(if (passage == null) "Page ${player.page + 1} of $count" else "Selected passage",
                    style = MaterialTheme.typography.labelMedium)
                if (player.segments.isNotEmpty()) {
                    Text("Segment ${player.segment + 1} of ${player.segments.size}", style = MaterialTheme.typography.labelSmall)
                    Text(player.segments[player.segment], maxLines = 2, style = MaterialTheme.typography.bodyMedium)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(onClick = { player.skip(-1) }, enabled = player.segment > 0) { Text("Previous") }
                    TextButton(onClick = { if (player.playing) player.pause() else player.play() }) {
                        Text(if (player.playing) "Pause" else "Play")
                    }
                    TextButton(onClick = { player.skip(1) }, enabled = player.segment + 1 < player.segments.size) { Text("Next") }
                    TextButton(onClick = player::stop, enabled = player.playing || player.segments.isNotEmpty()) { Text("Stop") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Rate", Modifier.width(50.dp))
                    Slider(player.rate, { player.rate = it }, Modifier.weight(1f).semantics { contentDescription = "Speech rate" },
                        valueRange = .6f..1.6f)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Pitch", Modifier.width(50.dp))
                    Slider(player.pitch, { player.pitch = it }, Modifier.weight(1f).semantics { contentDescription = "Speech pitch" },
                        valueRange = .6f..1.6f)
                }
                if (passage == null) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(player.nextPages, { player.nextPages = it })
                    Text("Continue to the next page")
                }
            }
        }
    }
    if (chooseVoice) HerbDialog(onDismissRequest = { chooseVoice = false }, title = { Text("Installed offline voices") },
        text = { LazyColumn(Modifier.heightIn(max = 300.dp)) {
            items(player.voices, key = { it.name }) { option ->
                TextButton(onClick = { player.pause(); player.voice = option; chooseVoice = false }) {
                    Text("${option.locale.getDisplayName()} · ${option.name}")
                }
            }
        } }, confirmButton = { TextButton(onClick = { chooseVoice = false }) { Text("Close") } })
}
