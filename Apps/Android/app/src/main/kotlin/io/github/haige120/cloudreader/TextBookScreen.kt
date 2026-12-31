package io.github.haige120.cloudreader

import android.content.Context
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.ui.graphics.luminance
import io.github.haige120.cloudreader.ui.CompactReadingProgress
import io.github.haige120.cloudreader.ui.FindInBookDialog
import io.github.haige120.cloudreader.ui.FindInBookState
import io.github.haige120.cloudreader.ui.MatchBar
import io.github.haige120.cloudreader.core.reader.BookEdition
import io.github.haige120.cloudreader.core.reader.BookSearchIndex
import io.github.haige120.cloudreader.core.reader.ReadingPlace
import io.github.haige120.cloudreader.core.reader.ReadingPoint
import io.github.haige120.cloudreader.ui.ReaderHeader
import io.github.haige120.cloudreader.ui.ReaderNavigation
import io.github.haige120.cloudreader.ui.cloudReaderColorScheme
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.style.LineHeightSpan
import android.text.StaticLayout
import android.text.TextPaint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ViewTreeObserver
import androidx.appcompat.widget.AppCompatTextView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.rememberUpdatedState
import androidx.core.view.doOnLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.widget.ScrollView
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.data.toDomain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private class ReaderViewState(var textSize: Float, var font: String, var restoring: Boolean = true, var content: String? = null)

@Composable
fun TextBookScreen(app: CloudReaderApp, book: BookRecord, onClose: () -> Unit, onAsk: (String, String?) -> Unit) {
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var edition by remember(book.id) { mutableStateOf<String?>(null) }
    var contents by remember(book.id) { mutableStateOf<String?>(null) }
    var error by remember(book.id) { mutableStateOf<String?>(null) }
    var loadAttempt by remember(book.id) { mutableIntStateOf(0) }
    val favorite by remember(book.id) { app.readerFavorite(book) }.collectAsState(book.isBookmarked)
    val fontSizeSetting by app.preferences.observe("reader.fontSize", "20").collectAsState(initial = "20")
    val fontSetting by app.preferences.observe("reader.font", "serif").collectAsState(initial = "serif")
    val themeSetting by app.preferences.observe("reader.theme", "system").collectAsState(initial = "system")
    val customBackground by app.preferences.observe("reader.customBackground", "#F8F4EB").collectAsState(initial = "#F8F4EB")
    val customForeground by app.preferences.observe("reader.customForeground", "#292621").collectAsState(initial = "#292621")
    val layoutSetting by app.preferences.observe("reader.layout", "scroll").collectAsState(initial = "scroll")
    val fontSize = fontSizeSetting.toFloatOrNull()?.coerceIn(14f, 38f) ?: 20f
    val readerSession = remember(book.id) {
        app.sessions.create(book)
    }
    fun flushProgress() { app.applicationScope.launch { readerSession.flush() } }
    var currentProgress by rememberSaveable(book.id) { mutableStateOf(book.progress) }
    var location by rememberSaveable(book.id) { mutableStateOf(book.localLocation) }

    DisposableEffect(lifecycleOwner, book.id) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) flushProgress() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            flushProgress()
        }
    }

    val place = ReadingPlace.decode(location, edition, currentProgress)
    val facingOffset = contents?.let { text ->
        place?.offset?.takeIf { it <= text.length } ?: validTextOffset(location, text.length) ?: textOffsetForProgress(currentProgress, text.length)
    } ?: 0

    LaunchedEffect(book.id, loadAttempt) {
        error = null
        val file = app.library.fileFor(book)
        if (file == null) { error = "The local book file is missing."; return@LaunchedEffect }
        runCatching { withContext(Dispatchers.IO) { BookEdition.read(file).token to decodeText(file.readBytes()) } }
            .onSuccess { (token, text) -> edition = token; contents = text; app.library.opened(book) }
            .onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                error = "This text file could not be opened: ${it.localizedMessage ?: "unknown error"}"
            }
    }

    // Match the iOS opening page without changing the imported text, excerpts or stored UTF-16 offsets.
    val titlePrefix = remember(book.title) { book.title.takeIf(String::isNotBlank)?.let { "$it\n\n" }.orEmpty() }
    val displayText = remember(titlePrefix, contents) { contents?.let { titlePrefix + it } }
    val displayOffset = if (facingOffset > 0) titlePrefix.length + facingOffset else 0
    TextReaderContent(
        bookId = book.id,
        title = book.title,
        contents = displayText,
        error = error,
        progress = currentProgress,
        initialProgress = currentProgress,
        initialOffset = displayOffset,
        facingOffset = displayOffset,
        sourceStart = titlePrefix.length,
        initialY = place?.y ?: 0.0,
        isFavorite = favorite,
        onToggleFavorite = { app.applicationScope.launch { app.library.bookmark(book) } },
        onRetry = { loadAttempt++ },
        appearance = TextReaderAppearance(fontSize, fontSetting, themeSetting, customBackground, customForeground, layoutSetting),
        appTheme = remember(app) { app.preferences.observe("app.appearance", "system") }.collectAsState(initial = "system").value,
        onSettingChanged = { key, value -> scope.launch { app.preferences.set(key, value) } },
        onPosition = { fraction, displayPosition, y ->
            val offset = (displayPosition - titlePrefix.length).coerceAtLeast(0)
            currentProgress = fraction
            val locator = ReadingPlace(0, offset, y).encode(edition ?: return@TextReaderContent, fraction)
            location = locator
            readerSession.checkpoint(fraction, locator)
        },
        onClose = { flushProgress(); onClose() },
        onAsk = { selected ->
            val nearby = contents?.let { text ->
                val offset = facingOffset.coerceIn(0, text.length)
                text.substring((offset - 3000).coerceAtLeast(0), (offset + 6000).coerceAtMost(text.length))
            }
            onAsk(selected, nearby)
        },
    )
}

internal data class TextReaderAppearance(
    val fontSize: Float = 20f,
    val font: String = "serif",
    val theme: String = "system",
    val customBackground: String = "#F8F4EB",
    val customForeground: String = "#292621",
    val layout: String = "scroll",
)

// This content boundary also lets reader interactions be verified without opening a real library.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TextReaderContent(
    bookId: String,
    title: String,
    contents: String?,
    error: String? = null,
    progress: Double = 0.0,
    initialProgress: Double = 0.0,
    initialOffset: Int = 0,
    facingOffset: Int = 0,
    sourceStart: Int = 0,
    initialY: Double = 0.0,
    appearance: TextReaderAppearance = TextReaderAppearance(),
    appTheme: String = "system",
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    onSettingChanged: (String, String) -> Unit,
    onProgress: (Double, Int) -> Unit = { _, _ -> },
    onPosition: (Double, Int, Double) -> Unit = { value, offset, _ -> onProgress(value, offset) },
    onClose: () -> Unit,
    onAsk: (String) -> Unit,
) {
    val context = LocalContext.current
    DisposableEffect(bookId, context) {
        onDispose { WordTranslation.clear(context) }
    }
    var controlsVisible by rememberSaveable(bookId) { mutableStateOf(false) }
    var appearanceVisible by rememberSaveable(bookId) { mutableStateOf(false) }
    val systemDark = when (appTheme) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val palette = EpubReaderAppearance(theme = appearance.theme, customBackground = appearance.customBackground,
        customForeground = appearance.customForeground).palette(systemDark)
    val paper = Color(palette.background)
    val ink = Color(palette.foreground)
    val currentToggle by rememberUpdatedState { controlsVisible = !controlsVisible }
    val currentAsk by rememberUpdatedState(onAsk)
    val currentPoint by rememberUpdatedState(ReadingPoint(progress, ReadingPlace(0,
        (facingOffset - sourceStart).coerceAtLeast(0), initialY)))
    val record by rememberUpdatedState(onPosition)
    var match by remember(bookId) { mutableStateOf<IntRange?>(null) }
    var jump by remember(bookId) { mutableIntStateOf(0) }
    val finder = remember(bookId, contents, sourceStart) {
        contents?.let {
            val text = it.drop(sourceStart)
            FindInBookState(BookSearchIndex.text(text), { currentPoint },
                visit = { hit ->
                    val start = sourceStart + hit.place.offset
                    match = start until start + hit.length
                    jump++
                    record(hit.place.offset.toDouble() / text.length.coerceAtLeast(1), start, hit.place.y)
                },
                restore = { point ->
                    val offset = point.place?.offset ?: 0
                    jump++
                    record(point.progress, if (offset == 0) 0 else sourceStart + offset, point.place?.y ?: 0.0)
                }, clear = { match = null })
        }
    }
    DisposableEffect(context, finder) {
        val activity = context as? MainActivity
        activity?.openBookSearch = finder?.let { it::open }
        onDispose { activity?.openBookSearch = null }
    }
    BackHandler { if (finder?.active == true) finder.back() else onClose() }
    ReaderSystemBars(paper)

    MaterialTheme(colorScheme = cloudReaderColorScheme(paper.luminance() < .179f).copy(surface = paper, onSurface = ink)) {
        Surface(Modifier.fillMaxSize(), color = paper, contentColor = ink) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).clipToBounds()) {
                Box(Modifier.fillMaxSize().clipToBounds()) {
                    when {
                        contents != null && appearance.layout in listOf("single", "facing") -> FacingTextPages(
                            text = contents, offset = facingOffset, fontSize = appearance.fontSize, font = appearance.font, palette = palette,
                            facing = appearance.layout == "facing", controlsVisible = controlsVisible,
                            onPageChanged = { fraction, offset -> record(fraction, offset, 0.0) },
                            match = match, jump = jump, onSeekStart = { finder?.dismiss() },
                            onAsk = { currentAsk(it) },
                            onContentTap = { currentToggle() },
                        )
                        contents != null -> SingleScrollText(
                            text = contents, initialOffset = initialOffset, fontSize = appearance.fontSize, font = appearance.font, palette = palette,
                            initialProgress = initialProgress,
                            controlsVisible = controlsVisible, progress = progress,
                            onScroll = { fraction, offset, y -> record(fraction, offset, y) },
                            initialY = initialY, match = match, jump = jump, onSeekStart = { finder?.dismiss() },
                            onAsk = { currentAsk(it) },
                            onContentTap = { currentToggle() },
                        )
                        error != null -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Text(error)
                            if (onRetry != null) TextButton(onClick = onRetry) { Text("Try again", color = ink) }
                        }
                        else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Opening book…", color = ink.copy(alpha = 0.7f)) }
                    }
                }
                if (finder != null) FindInBookDialog(finder)
                if (finder?.active == true) MatchBar(finder)
                else if (controlsVisible || error != null) {
                    ReaderHeader(title, isFavorite, onClose, { onAsk("") }, onToggleFavorite,
                        { appearanceVisible = true }, { controlsVisible = false }, onFind = finder?.let { it::open })
                } else if (contents != null) {
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        CompactReadingProgress(progress) { controlsVisible = true }
                    }
                }
            }
        }
        if (appearanceVisible) {
            ModalBottomSheet(onDismissRequest = { appearanceVisible = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Reading appearance", style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { appearanceVisible = false }) { Text("Done") }
                    }
                    Text("Page layout", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = appearance.layout == "scroll", onClick = { onSettingChanged("reader.layout", "scroll") }, label = { Text("Scrolling") })
                        FilterChip(selected = appearance.layout == "single", onClick = { onSettingChanged("reader.layout", "single") }, label = { Text("One page") })
                        FilterChip(selected = appearance.layout == "facing", onClick = { onSettingChanged("reader.layout", "facing") }, label = { Text("Facing pages") })
                    }
                    Text("Pages turn horizontally, with two pages on wide screens.", style = MaterialTheme.typography.bodySmall)
                    Text("Page color", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        listOf("system", "light", "sepia", "dark", "custom").forEach { theme ->
                            FilterChip(selected = appearance.theme == theme, onClick = { onSettingChanged("reader.theme", theme) }, label = { Text(theme.replaceFirstChar(Char::uppercase)) })
                        }
                    }
                    if (appearance.theme == "custom") {
                        Text("Paper", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("#F8F4EB", "#FFFEF8", "#E6E8D8", "#F2DEC2", "#232322").forEach { value ->
                                ColorChoice(value, appearance.customBackground == value) { onSettingChanged("reader.customBackground", value) }
                            }
                        }
                        Text("Ink", style = MaterialTheme.typography.labelMedium)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            listOf("#292621", "#3C332A", "#1D3A2A", "#F2EFE8", "#FFFFFF").forEach { value ->
                                ColorChoice(value, appearance.customForeground == value) { onSettingChanged("reader.customForeground", value) }
                            }
                        }
                    }
                    Text("Typography", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("serif" to "Serif", "sans" to "Sans", "mono" to "Mono").forEach { (value, label) ->
                            FilterChip(selected = appearance.font == value, onClick = { onSettingChanged("reader.font", value) }, label = { Text(label) })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Text size", style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { onSettingChanged("reader.fontSize", (appearance.fontSize - 1f).coerceAtLeast(14f).toInt().toString()) }) { Icon(Icons.Filled.Remove, "Smaller text") }
                            Text("${appearance.fontSize.toInt()} pt")
                            IconButton(onClick = { onSettingChanged("reader.fontSize", (appearance.fontSize + 1f).coerceAtMost(38f).toInt().toString()) }) { Icon(Icons.Filled.Add, "Larger text") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReaderSystemBars(paper: Color) {
    val context = LocalContext.current
    val activity = remember(context) { readerActivity(context) } ?: return
    val light = androidx.core.graphics.ColorUtils.calculateLuminance(paper.toArgbCompat()) > 0.179
    DisposableEffect(activity, light) {
        val window = activity.window
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val oldStatus = controller.isAppearanceLightStatusBars
        val oldNavigation = controller.isAppearanceLightNavigationBars
        controller.show(WindowInsetsCompat.Type.systemBars())
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
        onDispose {
            controller.isAppearanceLightStatusBars = oldStatus
            controller.isAppearanceLightNavigationBars = oldNavigation
        }
    }
}

@Composable
private fun TextNavigation(
    progress: Double, canPrevious: Boolean, canNext: Boolean, status: String = "",
    onTurn: (Int) -> Unit, onSeek: (Double) -> Unit,
) {
    ReaderNavigation(progress, status, { onTurn(-1) }, { onTurn(1) }, onSeek,
        canPrevious = canPrevious, canNext = canNext)
}

@Composable
private fun SingleScrollText(
    text: String, initialOffset: Int, fontSize: Float, font: String, palette: EpubReaderPalette,
    initialProgress: Double, controlsVisible: Boolean, progress: Double,
    initialY: Double, match: IntRange?, jump: Int, onSeekStart: () -> Unit,
    onScroll: (Double, Int, Double) -> Unit, onAsk: (String) -> Unit, onContentTap: () -> Unit,
) {
    val currentScroll by rememberUpdatedState(onScroll)
    val holder = remember { arrayOfNulls<ScrollView>(1) }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val margin = (maxWidth * .045f).coerceIn(22.dp, 42.dp)
        key(constraints.maxWidth, constraints.maxHeight, jump) {
            AndroidView(
                modifier = Modifier.padding(bottom = 24.dp).padding(horizontal = margin).widthIn(max = 780.dp).fillMaxSize().clipToBounds(),
                factory = { ctx ->
                    val scroll = ScrollView(ctx).apply {
                        isFillViewport = true
                        isVerticalScrollBarEnabled = false
                        overScrollMode = ScrollView.OVER_SCROLL_NEVER
                        // AndroidView can draw native descendants outside its Compose allocation.
                        // Clip the scrolling text at the actual viewport, including during flings.
                        outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                        clipToOutline = true
                    }
                    holder[0] = scroll
                    val view = selectableText(ctx, onAsk, onContentTap).apply { setPadding(0, 0, 0, 0); includeFontPadding = false }
                    scroll.addView(view)
                    scroll.tag = ReaderViewState(fontSize, font)
                    scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
                        val total = view.height - scroll.height
                        if (total > 0 && !(scroll.tag as ReaderViewState).restoring) {
                            val fraction = (scrollY.toDouble() / total).coerceIn(0.0, 1.0)
                            val layout = view.layout
                            val line = layout?.getLineForVertical((scrollY + scroll.height / 4 - view.totalPaddingTop).coerceAtLeast(0)) ?: 0
                            val y = ((layout?.getLineTop(line) ?: scrollY) - scrollY).toDouble() / scroll.height.coerceAtLeast(1)
                            val offset = if (scrollY == 0) 0 else layout?.getLineStart(line) ?: textOffsetForProgress(fraction, text.length)
                            currentScroll(fraction, offset, if (scrollY == 0) 0.0 else y.coerceIn(0.0, 1.0))
                        }
                    }
                    scroll
                },
                update = { scroll ->
                    val textView = scroll.getChildAt(0) as TextView
                    val state = scroll.tag as ReaderViewState
                    val needsRestore = state.content !== text || state.textSize != fontSize || state.font != font
                    if (needsRestore) state.restoring = true
                    textView.textSize = fontSize
                    if (needsRestore) textView.text = paragraphText(text, textView.textSize)
                    textView.markMatch(match, 0)
                    textView.setLineSpacing(textView.textSize * .26f, 1f)
                    textView.typeface = typeface(font)
                    textView.setTextColor(palette.foreground)
                    textView.setBackgroundColor(palette.background)
                    scroll.setBackgroundColor(palette.background)
                    if (needsRestore) scroll.doOnLayout {
                        val total = (textView.height - scroll.height).coerceAtLeast(0)
                        val layout = textView.layout
                        val targetY = when {
                            initialProgress >= 1.0 -> total
                            layout != null -> layout.getLineTop(layout.getLineForOffset(initialOffset.coerceIn(0, text.length))) -
                                (initialY * scroll.height).toInt()
                            else -> (initialProgress * total).toInt()
                        }
                        scroll.scrollTo(0, targetY.coerceIn(0, total))
                        state.restoring = false
                    }
                    state.textSize = fontSize
                    state.font = font
                    state.content = text
                },
            )
        }
        if (controlsVisible) TextNavigation(progress, progress > 0, progress < 1,
            onTurn = { direction -> holder[0]?.let { it.smoothScrollBy(0, (direction * it.height * 0.85).toInt()) } },
            onSeek = { value -> onSeekStart(); holder[0]?.let { it.scrollTo(0, ((it.getChildAt(0).height - it.height).coerceAtLeast(0) * value).toInt()) } },
        )
    }
}

/** Overlay the match without changing paragraph layout, selection or source offsets. */
private class SearchHighlight : android.text.style.BackgroundColorSpan(0x80ffbf26.toInt())

private fun TextView.markMatch(match: IntRange?, start: Int) {
    val text = text as? android.text.Spannable ?: return
    val left = (match?.first?.minus(start) ?: 0).coerceAtLeast(0)
    val right = (match?.last?.plus(1)?.minus(start) ?: 0).coerceAtMost(text.length)
    val highlights = text.getSpans(0, text.length, SearchHighlight::class.java)
    val existing = highlights.singleOrNull()
    if (existing != null && text.getSpanStart(existing) == left && text.getSpanEnd(existing) == right) return
    highlights.forEach(text::removeSpan)
    if (left < right) text.setSpan(SearchHighlight(), left, right, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/** Use one span for the whole passage. Preserve every UTF-16 offset used for selection and resume. */
internal fun paragraphText(text: String, size: Float): CharSequence {
    if ('\n' !in text) return text
    val gap = (size * .55f).toInt()
    val spacing = LineHeightSpan { source, start, end, _, _, metrics ->
        if (end > start && source[end - 1] == '\n') {
            metrics.descent += gap
            metrics.bottom += gap
        }
    }
    return SpannableString(text).apply { setSpan(spacing, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
}

/** Measure with the native page's font, line spacing, wrapping and scaled pixel size. */
internal suspend fun measuredTextPages(text: String, width: Int, height: Int, paint: TextPaint, spacing: Float): List<Int> {
    val starts = mutableListOf<Int>()
    // Bound temporary line tables for long books. Partition only at safe UTF-16 boundaries.
    val styled = paragraphText(text, paint.textSize)
    val chunks = pageStartOffsets(text, 64 * 1024)
    chunks.forEachIndexed { index, start ->
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val end = chunks.getOrElse(index + 1) { text.length }
        val layout = StaticLayout.Builder.obtain(styled, start, end, paint, width.coerceAtLeast(1))
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setLineSpacing(spacing, 1f).setIncludePad(false).build()
        var line = 0
        while (line < layout.lineCount && layout.getLineStart(line) < end) {
            starts += layout.getLineStart(line)
            val bottom = layout.getLineTop(line) + height
            line++
            while (line < layout.lineCount && layout.getLineBottom(line) <= bottom) line++
        }
    }
    return starts.ifEmpty { listOf(0) }
}

@Composable
private fun FacingTextPages(
    text: String, offset: Int, fontSize: Float, font: String, palette: EpubReaderPalette,
    match: IntRange?, jump: Int, onSeekStart: () -> Unit,
    facing: Boolean, controlsVisible: Boolean, onPageChanged: (Double, Int) -> Unit, onAsk: (String) -> Unit, onContentTap: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val reportPageChanged by rememberUpdatedState(onPageChanged)
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val columns = if (facing && maxWidth >= 700.dp) 2 else 1
        val margin = (maxWidth * .045f).coerceIn(22.dp, 42.dp)
        val width = with(density) { (constraints.maxWidth - 2 * margin.roundToPx() - (columns - 1) * 28.dp.roundToPx()) / columns }
        val height = constraints.maxHeight - with(density) { 24.dp.roundToPx() }
        val size = with(density) { fontSize.sp.toPx() }
        val spacing = size * .26f
        key(text, width, height, font, size, columns) {
            val result by produceState<List<Int>?>(null) {
                val paint = TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = size
                    typeface = typeface(font)
                }
                value = withContext(Dispatchers.Default) { measuredTextPages(text, width, height, paint, spacing) }
            }
            val pageStarts = result
            if (pageStarts == null) {
                Text("Preparing pages…", Modifier.align(Alignment.Center))
            } else {
                val count = pageStarts.size
                val spreadCount = (count + columns - 1) / columns
                val initialSpread = pageStarts.indexOfLast { it <= offset }.coerceAtLeast(0) / columns
                val pager = key(jump) { rememberPagerState(initialPage = initialSpread, pageCount = { spreadCount }) }
                LaunchedEffect(pager) {
                    // Preserve the precise source offset on reflow. Only actual page turns replace it.
                    var previous = initialSpread
                    snapshotFlow { pager.settledPage }.collect { spread ->
                        if (spread != previous) {
                            previous = spread
                            val first = spread * columns
                            reportPageChanged(first.toDouble() / count, pageStarts[first])
                        }
                    }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().padding(bottom = 24.dp).clipToBounds()) { spread ->
                        Row(Modifier.fillMaxSize().padding(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            repeat(columns) { column ->
                                val index = spread * columns + column
                                val start = pageStarts.getOrElse(index) { text.length }
                                val end = pageStarts.getOrElse(index + 1) { text.length }
                                val passage = text.substring(start, end)
                                AndroidView(
                                    modifier = Modifier.weight(1f).fillMaxSize(),
                                    factory = { ctx -> selectableText(ctx, onAsk, onContentTap).apply {
                                        includeFontPadding = false
                                        breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
                                        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
                                    } },
                                    update = { tv ->
                                        if (tv.text.toString() != passage) tv.text = paragraphText(passage, size)
                                        tv.markMatch(match, start)
                                        tv.textSize = fontSize
                                        tv.setLineSpacing(spacing, 1f)
                                        tv.typeface = typeface(font)
                                        tv.setTextColor(palette.foreground)
                                        tv.setBackgroundColor(palette.background)
                                    },
                                )
                            }
                        }
                    }
                    if (controlsVisible) TextNavigation(
                        pager.currentPage * columns.toDouble() / count, pager.canScrollBackward, pager.canScrollForward,
                        status = "Page ${pager.currentPage * columns + 1} of $count",
                        onTurn = { direction -> scope.launch { pager.animateScrollToPage((pager.currentPage + direction).coerceIn(0, spreadCount - 1)) } },
                        onSeek = { fraction -> onSeekStart(); scope.launch { pager.scrollToPage((fraction * count).toInt().coerceAtMost(count - 1) / columns) } },
                    )
                }
            }
        }
    }
}

internal fun pageStartOffsets(text: String, targetSize: Int): List<Int> {
    if (text.isEmpty()) return listOf(0)
    require(targetSize > 0)
    val starts = mutableListOf(0)
    val breaks = charArrayOf('\n', ' ', '\t', '\r')
    var start = 0
    while (start < text.length) {
        var end = (start + targetSize).coerceAtMost(text.length)
        if (end < text.length) {
            val lower = start + (targetSize * 0.7).toInt()
            for (i in end - 1 downTo lower + 1) if (text[i] in breaks) { end = i + 1; break }
        }
        if (end < text.length && end > 0 && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
        if (end <= start) end = start + Character.charCount(text.codePointAt(start))
        start = end
        starts += start
    }
    starts.removeAt(starts.lastIndex)
    return starts
}

@Composable
private fun ColorChoice(value: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(16.dp).background(Color(android.graphics.Color.parseColor(value)), RoundedCornerShape(50)))
            Text(value.removePrefix("#"), style = MaterialTheme.typography.labelSmall)
        }
    })
}

/** The same native selection behavior applies to the scrolling, single and facing readers. */
internal class SelectableBookText @JvmOverloads constructor(
    context: Context,
    private val changed: (String, Rect?) -> Unit = { text, anchor ->
        WordTranslation.selectionChanged(context, text, anchor)
    },
) : AppCompatTextView(context) {
    private var watching = false
    private val trackPosition = ViewTreeObserver.OnPreDrawListener {
        if (watching) updateSelection()
        true
    }
    private var lastWord: String? = null
    private var lastAnchor: Rect? = null

    override fun performLongClick(): Boolean {
        // Android 12's Editor starts a drag on a second hold inside an existing
        // selection. A selected line break produces a zero-width drag shadow and
        // crashes View.startDragAndDrop. Collapse only invisible selections so
        // the new hold follows the normal native word-selection path.
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        val passage = text as? android.text.Spannable
        if (passage != null && start >= 0 && end in (start + 1)..passage.length &&
            (start until end).all { passage[it].isWhitespace() || passage[it].category == CharCategory.FORMAT }) {
            android.text.Selection.setSelection(passage, start)
        }
        return super.performLongClick()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (!isAttachedToWindow) return
        val length = kotlin.math.abs(selEnd - selStart)
        if (selStart < 0 || selEnd < 0 || length !in 1..120) {
            stopWatching()
            return
        }
        if (!watching) {
            watching = true
            // Parent scrolling and page swipes change the screen rect without
            // necessarily changing the selection offsets or the TextView layout.
            viewTreeObserver.addOnPreDrawListener(trackPosition)
        }
        updateSelection()
    }

    private fun updateSelection() {
        val start = minOf(selectionStart, selectionEnd)
        val end = maxOf(selectionStart, selectionEnd)
        val lines = layout
        if (lines == null || start < 0 || end - start !in 1..120 || end > text.length) return
        val first = lines.getLineForOffset(start)
        val last = lines.getLineForOffset(end - 1)
        val x1 = lines.getPrimaryHorizontal(start)
        val x2 = if (end == lines.getLineEnd(last)) lines.getLineRight(last) else lines.getPrimaryHorizontal(end)
        val bounds = RectF(
            if (first == last) minOf(x1, x2) else 0f, lines.getLineTop(first).toFloat(),
            if (first == last) maxOf(x1, x2) else lines.width.toFloat(), lines.getLineBottom(last).toFloat(),
        )
        bounds.offset((totalPaddingLeft - scrollX).toFloat(), (totalPaddingTop - scrollY).toFloat())
        val anchor = readerSelectionAnchor(bounds)
        val word = if (anchor != null) text.subSequence(start, end).toString() else null
        if (lastWord != word || lastAnchor != anchor) {
            lastWord = word
            lastAnchor = anchor
            changed(word.orEmpty(), anchor)
        }
    }

    fun stopWatching() {
        if (watching) viewTreeObserver.removeOnPreDrawListener(trackPosition)
        watching = false
        if (lastWord != null) changed("", null)
        lastWord = null
        lastAnchor = null
    }

    override fun onDetachedFromWindow() {
        stopWatching()
        super.onDetachedFromWindow()
    }
}

private fun selectableText(context: android.content.Context, onAsk: (String) -> Unit, onContentTap: () -> Unit): TextView = SelectableBookText(context).apply {
    // Observe taps without consuming events: TextView keeps native long-press selection,
    // ScrollView keeps vertical drags, and the pager keeps horizontal swipes.
    var selectionAtDown = false
    var selecting = false
    val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            selectionAtDown = hasSelection() || selecting
            return true
        }
        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (!selectionAtDown && !hasSelection() && !selecting) onContentTap()
            return false
        }
    })
    setOnTouchListener { _, event -> detector.onTouchEvent(event); false }
    setTextIsSelectable(true)
    textSize = 20f
    setTextColor(Color(0xFF292621).toArgbCompat())
    setPadding(0, 0, 0, 0)
    customSelectionActionModeCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            selecting = true
            WordTranslation.addAction(context, menu)
            menu.add(0, 1901, 0, "Ask CloudReader").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            if (item.itemId != 1901 && item.itemId != WordTranslation.MENU_ID) return false
            val start = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
            val end = maxOf(selectionStart, selectionEnd).coerceIn(start, minOf(text.length, start + 18_000))
            val excerpt = text.subSequence(start, end).toString().trim()
            if (item.itemId == WordTranslation.MENU_ID) WordTranslation.show(context, excerpt)
            else if (excerpt.isNotEmpty()) onAsk(excerpt)
            mode.finish()
            return true
        }
        override fun onDestroyActionMode(mode: ActionMode) {
            selecting = false
            stopWatching()
        }
    }
}

internal fun decodeText(bytes: ByteArray): String = when {
    bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
    bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
    else -> String(bytes, Charsets.UTF_8)
}

private fun typeface(font: String): Typeface = when (font) { "sans" -> Typeface.SANS_SERIF; "mono" -> Typeface.MONOSPACE; else -> Typeface.SERIF }
private fun Color.toArgbCompat(): Int = android.graphics.Color.argb((alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())
