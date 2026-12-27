package io.github.haige120.cloudreader.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.reader.*
import io.github.haige120.cloudreader.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.*
import kotlin.math.roundToInt

@Composable
fun DesktopReader(book: BookRecord, cache: Path, settings: DesktopSettings, secrets: DesktopSecrets, appDark: Boolean, onClose: () -> Unit,
    onPosition: (Double,String) -> Unit, onAsk: (String, String) -> Unit, onFavorite: (Boolean) -> Unit = {}) = key(book.id) {
    val fixed = book.format == BookFormat.PDF || book.format == BookFormat.CBZ
    var translation by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(false) }
    var appearanceOpen by remember { mutableStateOf(false) }
    var chaptersOpen by remember { mutableStateOf(false) }
    var favorite by remember(book.isFavorite) { mutableStateOf(book.isFavorite) }
    var appearance by remember { mutableStateOf(ReadingAppearance(
        fontSize = settings.get("reader.fontSize","20").toIntOrNull() ?: 20,
        family = settings.get("reader.fontFamily","Serif"), theme = settings.get("reader.theme","System"),
        layout = runCatching { ReaderLayout.valueOf(settings.get("reader.layout","PAGE")) }.getOrDefault(ReaderLayout.PAGE),
        customBackground=settings.get("reader.customBackground","#fffdf7"),customForeground=settings.get("reader.customForeground","#292621")).validated()) }
    var status by remember { mutableStateOf("Opening…") }
    var chapter by remember { mutableIntStateOf(0) }
    var openError by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableDoubleStateOf(book.progress.takeIf(Double::isFinite)?.coerceIn(0.0,1.0) ?: 0.0) }
    var host by remember { mutableStateOf<DesktopReaderHost?>(null) }
    val resolved = if (appearance.theme == "System") appearance.copy(theme = if (appDark) "Dark" else "Light") else appearance.validated()
    val paper = ComposeColor(Color.decode(resolved.paperColor()).rgb)
    val ink = if (paper.luminance() < .179f) ComposeColor.White else ComposeColor.Black
    val chrome = cloudReaderColorScheme(paper.luminance() < .179f).copy(surface = paper, onSurface = ink, primary = ink)
    var attempt by remember { mutableIntStateOf(0) }
    val prepared by key(attempt) {
        produceState<Result<PreparedPublication>?>(null) {
            var temporary: java.io.File? = null
            try {
                value = withContext(Dispatchers.IO) {
                    runCatching {
                        when (book.format) {
                            BookFormat.EPUB, BookFormat.FB2, BookFormat.CBZ ->
                                PublicationLoader.prepare(book.sourcePath.toFile(), cache.toFile(), book.format.extension)
                                    .also { temporary = it.root }
                            BookFormat.TXT -> {
                                val text = TxtContentReader().open(book).use { it.text }
                                val dir = Files.createTempDirectory(Files.createDirectories(cache), "text-").toFile()
                                temporary = dir
                                val file = java.io.File(dir,"text.html")
                                val escaped = text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;")
                                file.writeText("<html><head><meta charset=\"utf-8\"></head><body><article style=\"white-space:pre-wrap\">$escaped</article></body></html>")
                                PreparedPublication(dir, listOf(PublicationChapter(book.title,file)))
                            }
                            BookFormat.PDF -> PreparedPublication(cache.toFile())
                            else -> error("This ${book.format} book is saved in your library. Reading this format is not yet supported.")
                        }
                    }
                }
                awaitDispose { }
            } finally {
                // Only the unique staging directory belongs to this reader. Never remove the shared PDF cache.
                temporary?.let { directory -> withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { directory.deleteRecursively() } }
            }
        }
    }
    val latestAsk by rememberUpdatedState(onAsk)
    val latestPosition by rememberUpdatedState(onPosition)
    val overlay = remember(attempt) {
        if (book.format == BookFormat.CBZ || !settings.get(TRANSLATE_WORDS).toBoolean()) null
        else DesktopTranslationLayer(settings) { word, language -> translateDesktopWord(settings, secrets, word, language) }
    }
    DisposableEffect(overlay) { onDispose { overlay?.close() } }
    val actions = remember(overlay) {
        ReaderActions(toggle = { controls = !controls }, ask = { text, nearby -> latestAsk(text, nearby) },
            translate = { overlay?.clear(); translation = ReaderTranslation.englishWord(it) ?: it.trim() },
            highlight = overlay?.let { it::highlight },
            note = { overlay?.clear(); note = it }, failed = { overlay?.clear(); openError = it })
    }
    val publication = prepared?.getOrNull()
    MaterialTheme(colorScheme = chrome) {
        Column(Modifier.fillMaxSize()) {
            if (controls) ReaderToolbar(book.title, status, onClose, { host?.previous() }, { host?.next() },
                { appearanceOpen = true }, { host?.selection(actions.ask) }, { controls = false },
                onTranslate = if (book.format != BookFormat.CBZ) {
                    { host?.selectedText(actions.translate) }
                } else null,
                isFavorite = favorite, onToggleFavorite = {
                    favorite = !favorite
                    onFavorite(favorite)
                })
            val result = prepared
            if (result == null || result.isFailure || openError != null) {
                Column(Modifier.weight(1f).fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)) {
                    if (result == null) CircularProgressIndicator()
                    else Text(openError ?: result.exceptionOrNull()?.message ?: "Could not open this book.")
                    Row {
                        TextButton(onClick = onClose) { Text("Back to library") }
                        if (result != null && book.format in setOf(BookFormat.EPUB, BookFormat.CBZ, BookFormat.FB2, BookFormat.TXT, BookFormat.PDF))
                            TextButton(onClick = { openError = null; attempt++ }) { Text("Try again") }
                    }
                }
            } else if (publication != null) {
                DisposableEffect(publication) {
                    var active = true
                    val update: (Double, String) -> Unit = { fraction, location ->
                        progress = fraction
                        chapter = (host as? ReflowDesktopHost)?.chapterIndex ?: 0
                        latestPosition(fraction, location)
                    }
                    // On cold startup JFXPanel pumps the Swing event queue while starting
                    // WebKit. Creating it inside a Compose frame can re-enter the renderer.
                    SwingUtilities.invokeLater {
                        if (!active) return@invokeLater
                        runCatching {
                            when (book.format) {
                                BookFormat.PDF -> PdfDesktopHost(book, { status = it }, update, actions)
                                BookFormat.CBZ -> ComicDesktopHost(book, publication, { status = it }, update, actions)
                                else -> ReflowDesktopHost(book, publication, { status = it }, update, actions.toggle, actions)
                            }
                        }.onSuccess { if (active) host = it else it.close() }
                            .onFailure { if (active) openError = it.message ?: "Couldn’t start the reader." }
                    }
                    onDispose { active = false; host?.close(); host = null }
                }
                val reader = host
                if (reader == null) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    SwingPanel(factory = { overlay?.attach(reader.component) ?: reader.component },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        update = {
                            reader.appearance(resolved)
                            overlay?.theme(paper.luminance() < .179f)
                        }, background = paper)
                    ReaderProgress(controls, progress, reader, chapter, publication.chapters.size, fixed,
                        showControls = { controls = true }, showChapters = { chaptersOpen = true })
                }
            }
        }
    }
    if (chaptersOpen && publication != null) {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = chapter)
        AlertDialog(onDismissRequest = { chaptersOpen = false }, title = { Text("Contents") }, text = {
            LazyColumn(state = list, modifier = Modifier.heightIn(max = 440.dp)) {
                items(publication.chapters.size) { index ->
                    TextButton(onClick = {
                        (host as? ReflowDesktopHost)?.openChapter(index)
                        chaptersOpen = false
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text("${index + 1}.  ${publication.chapters[index].title}", Modifier.weight(1f),
                            maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (chapter == index) Text("Current", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { chaptersOpen = false }) { Text("Close") } })
    }
    note?.let { text ->
        AlertDialog(onDismissRequest = { note = null }, title = { Text("Note") }, text = {
            SelectionContainer { Text(text, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) }
        }, confirmButton = { TextButton(onClick = { note = null }) { Text("Close") } })
    }
    translation?.let { DesktopWordTranslation(it, settings, secrets) { translation = null } }
    if (appearanceOpen) AppearanceDialog(appearance, { next ->
        appearance = next
        settings.save(mapOf("reader.fontSize" to next.fontSize.toString(), "reader.fontFamily" to next.family, "reader.theme" to next.theme, "reader.layout" to next.layout.name,"reader.customBackground" to next.customBackground,"reader.customForeground" to next.customForeground))
    }, showTypography = !fixed) { appearanceOpen = false }
}

@Composable
private fun ReaderProgress(controls: Boolean, progress: Double, reader: DesktopReaderHost, chapter: Int, chapters: Int,
    fixed: Boolean, showControls: () -> Unit, showChapters: () -> Unit) {
    var preview by remember(controls) { mutableStateOf<Float?>(null) }
    val value = preview ?: progress.toFloat()
    val label = "${(value * 100).roundToInt()}%"
    Surface {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            if (controls) {
                if (chapters > 1 && reader is ReflowDesktopHost) {
                    IconButton(onClick = { reader.openChapter(chapter - 1) }, enabled = chapter > 0,
                        modifier = Modifier.semantics { contentDescription = "Previous chapter" }) { Text("«") }
                    TextButton(onClick = showChapters) { Text("Contents · ${chapter + 1}/$chapters") }
                    IconButton(onClick = { reader.openChapter(chapter + 1) }, enabled = chapter < chapters - 1,
                        modifier = Modifier.semantics { contentDescription = "Next chapter" }) { Text("»") }
                }
                if (fixed) {
                    TextButton(onClick = { reader.zoomBy(.8) }, modifier = Modifier.semantics { contentDescription = "Zoom out" }) { Text("−") }
                    TextButton(onClick = { reader.zoomBy(0.0) }) { Text("Fit") }
                    TextButton(onClick = { reader.zoomBy(1.25) }, modifier = Modifier.semantics { contentDescription = "Zoom in" }) { Text("+") }
                }
                Slider(value, { preview = it }, Modifier.weight(1f).padding(horizontal = 12.dp)
                    .semantics { contentDescription = "Reading position" },
                    onValueChangeFinished = {
                        preview?.let { reader.seek(it.toDouble()) }
                        preview = null
                    })
                Text(label, style = MaterialTheme.typography.labelMedium)
            } else {
                TextButton(onClick = showControls, contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().heightIn(min = 32.dp)
                        .semantics { contentDescription = "Reading progress $label. Show reading controls" }) {
                    LinearProgressIndicator(progress = { value }, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    Text(label, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

internal fun ReadingAppearance.paperColor() = when (theme) {
    "Dark" -> "#20211e"
    "Sepia" -> "#f3e8d0"
    "Custom" -> customBackground
    else -> "#fffdf7"
}

internal data class ReaderActions(
    val toggle: () -> Unit = {},
    val ask: (String, String) -> Unit = { _, _ -> },
    val translate: (String) -> Unit = {},
    val highlight: ((DesktopHighlight?) -> Unit)? = null,
    val note: (String) -> Unit = {},
    val failed: (String) -> Unit = {},
)

internal interface DesktopReaderHost : AutoCloseable {
    val component: JComponent
    fun next()
    fun previous()
    fun seek(progress: Double)
    fun zoomBy(factor: Double) {}
    fun appearance(value: ReadingAppearance)
    fun selection(callback: (String, String) -> Unit)
    fun selectedText(callback: (String) -> Unit) = selection { text, _ -> callback(text) }
}
