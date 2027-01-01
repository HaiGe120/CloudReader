package io.github.haige120.cloudreader.desktop

import androidx.compose.foundation.background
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.awt.RenderSettings
import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.reader.*
import io.github.haige120.cloudreader.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.*

@Composable
fun DesktopReader(book: BookRecord, cache: Path, settings: DesktopSettings, secrets: DesktopSecrets, appDark: Boolean, onClose: () -> Unit,
    onPosition: (Double,String) -> Unit, onAsk: (String, String) -> Unit, onFavorite: (Boolean) -> Unit = {},
    onAnchor: (Double, String) -> Unit = { _, _ -> },
    timer: ReadingTimer? = null) = key(book.id) {
    val fixed = book.format == BookFormat.PDF || book.format == BookFormat.CBZ
    var translation by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(false) }
    var appearanceOpen by remember { mutableStateOf(false) }
    var chaptersOpen by remember { mutableStateOf(false) }
    var favorite by remember(book.isFavorite) { mutableStateOf(book.isFavorite) }
    var appearance by remember { mutableStateOf(settings.readerAppearance()) }
    var status by remember { mutableStateOf("Opening…") }
    var turns by remember { mutableStateOf(PageTurns()) }
    var chapter by remember { mutableIntStateOf(0) }
    var openError by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableDoubleStateOf(book.progress.takeIf(Double::isFinite)?.coerceIn(0.0,1.0) ?: 0.0) }
    var host by remember { mutableStateOf<DesktopReaderHost?>(null) }
    var ready by remember { mutableStateOf(false) }
    val time = remember(timer) { timer?.Session(book.id.value) }
    val reading = ready && host != null && openError == null && androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    DisposableEffect(time) { onDispose { time?.close() } }
    DisposableEffect(time, reading) {
        if (reading) time?.resume()
        onDispose { if (reading) time?.pause() }
    }
    LaunchedEffect(time, reading) {
        if (reading && time != null) while (true) {
            kotlinx.coroutines.delay(ReadingTimer.CHECKPOINT_MS)
            time.checkpoint()
        }
    }
    val resolved = appearance.resolveSystem(appDark)
    val paper = ComposeColor(Color.decode(resolved.paperColor()).rgb)
    val ink = ComposeColor(Color.decode(resolved.inkColor()).rgb)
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
                                file.writeText(plainTextDocument(book.title, text))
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
    val latestAnchor by rememberUpdatedState(onAnchor)
    val overlay = remember(attempt) {
        if (book.format == BookFormat.CBZ || !settings.get(TRANSLATE_WORDS).toBoolean()) null
        else DesktopTranslationLayer(settings) { word, language -> translateDesktopWord(settings, secrets, word, language) }
    }
    DisposableEffect(overlay) { onDispose { overlay?.close() } }
    val actions = remember(overlay) {
        ReaderActions(toggle = { controls = !controls }, checkpoint = { fraction, location ->
            progress = fraction
            latestPosition(fraction, location)
        }, anchor = { value, location -> latestAnchor(value, location) }, navigation = { turns = it; ready = true },
            ask = { text, nearby -> latestAsk(text, nearby) },
            translate = { overlay?.clear(); translation = ReaderTranslation.englishWord(it) ?: it.trim() },
            highlight = overlay?.let { layer ->
                { selection ->
                    if (selection != null) controls = false
                    layer.highlight(selection)
                }
            },
            note = { overlay?.clear(); note = it }, failed = { overlay?.clear(); openError = it })
    }
    val publication = prepared?.getOrNull()
    MaterialTheme(colorScheme = chrome) {
        Box(Modifier.fillMaxSize().background(paper), contentAlignment = Alignment.Center) {
            val result = prepared
            if (result == null || result.isFailure || openError != null) {
                Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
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
                    val update: (Double, String) -> Unit = { _, _ ->
                        chapter = (host as? ReflowDesktopHost)?.chapterIndex ?: 0
                    }
                    // On cold startup JFXPanel pumps the Swing event queue while starting
                    // WebKit. Creating it inside a Compose frame can re-enter the renderer.
                    SwingUtilities.invokeLater {
                        if (!active) return@invokeLater
                        runCatching {
                            when (book.format) {
                                BookFormat.PDF -> PdfDesktopHost(book, { status = it }, update, actions)
                                BookFormat.CBZ -> ComicDesktopHost(book, publication, { status = it }, update, actions)
                                else -> ReflowDesktopHost(book, publication, { status = it }, update, actions.toggle, actions, resolved)
                            }
                        }.onSuccess { reader ->
                            if (active) {
                                reader.appearance(resolved)
                                host = reader
                            } else reader.close()
                        }.onFailure { if (active) openError = it.message ?: "Couldn’t start the reader." }
                    }
                    onDispose { active = false; ready = false; host?.close(); host = null }
                }
                val reader = host
                if (reader == null) {
                    CircularProgressIndicator()
                } else {
                    val finder = reader.find
                    if (finder != null) FindInBookDialog(finder)
                    DisposableEffect(reader, finder) {
                        val keys = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager()
                        val shortcut = java.awt.KeyEventDispatcher { event ->
                            when {
                                event.id != java.awt.event.KeyEvent.KEY_PRESSED || !reader.component.isShowing ||
                                    SwingUtilities.getWindowAncestor(reader.component)?.isActive != true -> false
                                appearanceOpen && event.keyCode == java.awt.event.KeyEvent.VK_ESCAPE -> {
                                    appearanceOpen = false
                                    true
                                }
                                !appearanceOpen && finder != null && event.keyCode == java.awt.event.KeyEvent.VK_F &&
                                    (event.isControlDown || event.isMetaDown) -> {
                                    finder.open()
                                    true
                                }
                                else -> false
                            }
                        }
                        keys.addKeyEventDispatcher(shortcut)
                        onDispose { keys.removeKeyEventDispatcher(shortcut) }
                    }
                    val displayProgress = publication.progressMap?.display(progress) ?: progress
                    val header = rememberUpdatedState<@Composable () -> Unit> {
                        MaterialTheme(colorScheme = chrome) {
                            if (finder?.active == true) MatchBar(finder)
                            else ReaderHeader(book.title, favorite, onClose, onAsk = { reader.selection(actions.ask) },
                                onFavorite = { favorite = !favorite; onFavorite(favorite) },
                                onAppearance = { appearanceOpen = true }, onHide = { controls = false },
                                onFind = finder?.let { it::open },
                                onTranslate = if (book.format != BookFormat.CBZ) {
                                    { reader.selectedText(actions.translate) }
                                } else null)
                        }
                    }
                    val footer = rememberUpdatedState<@Composable () -> Unit> {
                        MaterialTheme(colorScheme = chrome) {
                            if (!controls) CompactReadingProgress(displayProgress, time.takeIf { ready }) { controls = true }
                            else ReaderNavigation(displayProgress, status.substringAfterLast(" · "), reader::previous, reader::next,
                                onSeek = { value ->
                                    finder?.dismiss()
                                    reader.seek(publication.progressMap?.portable(value) ?: value)
                                },
                                canPrevious = turns.previous, canNext = turns.next,
                                extra = when {
                                    fixed -> { { ZoomControls(reader) } }
                                    reader is ReflowDesktopHost && publication.chapters.size > 1 -> { {
                                        ChapterControls(chapter, publication.chapters.size, publication.chapters[chapter].title,
                                            { reader.openChapter(it) }) { chaptersOpen = true }
                                    } }
                                    else -> null
                                })
                        }
                    }
                    val options = rememberUpdatedState<@Composable () -> Unit> {
                        if (appearanceOpen) AppearancePanel(appearance, { _, next ->
                            if (appearance != next) {
                                settings.save(mapOf(
                                    "reader.fontSize" to next.fontSize.toString(), "reader.fontFamily" to next.family,
                                    "reader.theme" to next.theme, "reader.layout" to next.layout.name,
                                    "reader.customBackground" to next.customBackground, "reader.customForeground" to next.customForeground,
                                ))
                                appearance = next
                            }
                        }, showTypography = !fixed, pdf = book.format == BookFormat.PDF, paper = paper) { appearanceOpen = false }
                    }
                    SwingPanel(factory = {
                        val surface = ReaderSurface(overlay?.attach(reader.component) ?: reader.component,
                            fixed || publication.chapters.size > 1, { header.value() }, { footer.value() }, { options.value() })
                        // On X11 a lightweight reader can be painted behind the Compose canvas.
                        // A native peer keeps WebKit, selection and the progress strip together.
                        if (System.getProperty("os.name") == "Linux") LinuxReaderPanel(surface) else surface
                    }, modifier = Modifier.fillMaxSize(), update = {
                        reader.appearance(resolved)
                        overlay?.theme(paper.luminance() < .179f)
                        val surface = if (it is LinuxReaderPanel) it.surface else it as ReaderSurface
                        surface.update(controls || finder?.active == true, appearanceOpen, Color.decode(resolved.paperColor()))
                    }, background = paper)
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

}

/**
 * WebKit and PDF are Swing components, which paint above the parent Compose canvas.
 * Keep the controls in the same Swing stack and reserve a constant progress strip.
 * Revealing the controls must never rewrap a paragraph or scroll the PDF viewport.
 */
@OptIn(ExperimentalComposeUiApi::class)
private class ReaderSurface(
    private val reader: JComponent, private val hasExtraRow: Boolean,
    header: @Composable () -> Unit, footer: @Composable () -> Unit, options: @Composable () -> Unit,
) : JLayeredPane() {
    private fun panel(content: @Composable () -> Unit) = ComposePanel(renderSettings = RenderSettings.SwingGraphics()).apply {
        isOpaque = false
        isRequestFocusEnabled = false
        setContent(content)
    }
    private val top = panel(header)
    private val bottom = panel(footer)
    private val appearance = panel(options).apply {
        isRequestFocusEnabled = true
        isVisible = false
    }

    init {
        add(reader)
        setLayer(top, PALETTE_LAYER)
        setLayer(bottom, PALETTE_LAYER)
        add(top)
        add(bottom)
        setLayer(appearance, MODAL_LAYER)
        add(appearance)
        isOpaque = true
    }

    fun update(expanded: Boolean, editing: Boolean, paper: Color) {
        background = paper
        top.isVisible = expanded && !editing
        bottom.isVisible = !editing
        if (appearance.isVisible != editing) {
            appearance.isVisible = editing
            if (editing) appearance.requestFocusInWindow() else reader.requestFocusInWindow()
        }
        revalidate()
        repaint()
    }

    override fun doLayout() {
        reader.setBounds(0, 0, width, (height - 24).coerceAtLeast(0))
        appearance.setBounds(0, 0, width, height)
        val topWidth = minOf(width, 704)
        top.setBounds((width - topWidth) / 2, 0, topWidth, 56)
        val bottomWidth = if (top.isVisible) minOf(width, 604) else width
        val bottomHeight = if (!top.isVisible) 24 else if (hasExtraRow) 114 else 66
        bottom.setBounds((width - bottomWidth) / 2, height - bottomHeight, bottomWidth, bottomHeight)
    }
}

@Composable
private fun ZoomControls(reader: DesktopReaderHost) {
    TextButton(onClick = { reader.zoomBy(.8) }, modifier = Modifier.semantics { contentDescription = "Zoom out" }) { Text("−") }
    TextButton(onClick = { reader.zoomBy(0.0) }) { Text("Fit") }
    TextButton(onClick = { reader.zoomBy(1.25) }, modifier = Modifier.semantics { contentDescription = "Zoom in" }) { Text("+") }
}

// A generated title keeps plain-text offsets, search and AI context relative to the original file.
internal fun plainTextDocument(title: String, text: String): String {
    fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val attribute = escape(title).replace("\"", "&quot;")
    return """<!DOCTYPE html><html><head><meta charset="utf-8"><style>article::before{content:attr(data-title);display:block;margin-bottom:1.55em}</style></head><body><article data-title="$attribute" style="white-space:pre-wrap">${escape(text)}</article></body></html>"""
}

internal fun DesktopSettings.readerAppearance() = ReadingAppearance(
    fontSize = get("reader.fontSize", "20").toIntOrNull() ?: 20,
    family = get("reader.fontFamily", "Serif"), theme = get("reader.theme", "System"),
    layout = get("reader.layout").let { saved -> ReaderLayout.entries.find { it.name == saved } } ?: ReaderLayout.SCROLL,
    customBackground = get("reader.customBackground", "#F8F4EB"),
    customForeground = get("reader.customForeground", "#292621")
).validated()

internal fun ReadingAppearance.resolveSystem(dark: Boolean): ReadingAppearance =
    if (theme != "System") validated()
    else copy(theme = "Custom", customBackground = if (dark) "#000000" else "#FFFFFF",
        customForeground = if (dark) "#FFFFFF" else "#000000")

internal fun ReadingAppearance.paperColor() = when (theme) {
    "Dark" -> "#131416"
    "Sepia" -> "#F4ECDB"
    "Light" -> "#FBFAF7"
    "Custom" -> customBackground
    else -> "#FFFFFF"
}

internal fun ReadingAppearance.inkColor() = when (theme) {
    "Dark" -> "#E0DED6"
    "Sepia" -> "#403326"
    "Light" -> "#212121"
    "Custom" -> customForeground
    else -> "#000000"
}

internal data class ReaderActions(
    val toggle: () -> Unit = {},
    val checkpoint: (Double, String) -> Unit = { _, _ -> },
    val anchor: (Double, String) -> Unit = { _, _ -> },
    val navigation: (PageTurns) -> Unit = {},
    val ask: (String, String) -> Unit = { _, _ -> },
    val translate: (String) -> Unit = {},
    val highlight: ((DesktopHighlight?) -> Unit)? = null,
    val note: (String) -> Unit = {},
    val failed: (String) -> Unit = {},
)

internal interface DesktopReaderHost : AutoCloseable {
    val component: JComponent
    val find: FindInBookState? get() = null
    fun next()
    fun previous()
    fun seek(progress: Double)
    fun zoomBy(factor: Double) {}
    fun appearance(value: ReadingAppearance)
    fun selection(callback: (String, String) -> Unit)
    fun selectedText(callback: (String) -> Unit) = selection { text, _ -> callback(text) }
}


private class LinuxReaderPanel(val surface: ReaderSurface) : java.awt.Panel(java.awt.BorderLayout()) {
    init { add(surface, java.awt.BorderLayout.CENTER) }
}
