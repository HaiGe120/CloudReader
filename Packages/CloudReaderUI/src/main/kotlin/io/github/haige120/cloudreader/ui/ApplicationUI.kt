package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.model.BookRecord

@Composable
fun CloudReaderTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = cloudReaderColorScheme(darkTheme), content = content)
}

/** Keep foreground/background pairs together on every Kotlin platform. */
fun cloudReaderColorScheme(darkTheme: Boolean): ColorScheme =
    if (darkTheme) darkColorScheme(
        primary = Color(0xFFB9CDB9), secondary = Color(0xFFD4BA9E), background = Color(0xFF20211E), surface = Color(0xFF292A26),
        onPrimary = Color(0xFF203425), onSecondary = Color(0xFF382B1D),
        onBackground = Color(0xFFF0EEE6), onSurface = Color(0xFFF0EEE6), onSurfaceVariant = Color(0xFFD2D5C9),
        secondaryContainer = Color(0xFF354438), onSecondaryContainer = Color(0xFFE0EBDD), surfaceVariant = Color(0xFF33372F),
        primaryContainer = Color(0xFF354438), onPrimaryContainer = Color(0xFFE0EBDD),
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF63312D), onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF969B8F),
    ) else lightColorScheme(
        primary = Color(0xFF536D59), secondary = Color(0xFF80654B), background = Color(0xFFF7F3E9), surface = Color(0xFFFFFDF7),
        onPrimary = Color.White, onSecondary = Color.White,
        onSurface = Color(0xFF292621), onBackground = Color(0xFF292621), onSurfaceVariant = Color(0xFF4D5549),
        secondaryContainer = Color(0xFFE1E8DC), onSecondaryContainer = Color(0xFF29382D), surfaceVariant = Color(0xFFEAE8DE),
        primaryContainer = Color(0xFFE1E8DC), onPrimaryContainer = Color(0xFF29382D),
        error = Color(0xFF9C3229), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF70786A),
    )

/** Device-local display options. They never change the user's books or synced reading positions. */
data class LibraryLayout(val showNavigation: Boolean = false, val showContinueReading: Boolean = false) {
    companion object {
        const val NAVIGATION = "library.showNavigation"
        const val CONTINUE_READING = "library.showContinueReading"
    }
}

private class ShelfControls(
    val navigate: (AppDestination) -> Unit,
    val layout: LibraryLayout,
    val onLayoutChange: (LibraryLayout) -> Unit,
)

private val LocalShelfControls = compositionLocalOf<ShelfControls?> { null }

@Composable
fun CloudReaderShell(destination: AppDestination, onDestination: (AppDestination) -> Unit,
    snackbar: SnackbarHostState, layout: LibraryLayout, onLayoutChange: (LibraryLayout) -> Unit,
    content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        // The library has its own permanent menu. Other destinations always keep a way back.
        val showNavigation = destination != AppDestination.LIBRARY || layout.showNavigation
        val colors = MaterialTheme.colorScheme
        val navigationBackground = if (colors.background.luminance() < .5f) Color(0xff1c1c1e) else Color(0xfffafafa)
        Scaffold(containerColor = if (destination == AppDestination.LIBRARY) navigationBackground else colors.background,
            snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
                if (showNavigation && !wide) NavigationBar(containerColor = navigationBackground, tonalElevation = 0.dp) {
                    AppDestination.entries.forEach { item -> NavigationBarItem(
                        selected = destination == item, onClick = { onDestination(item) },
                        colors = NavigationBarItemDefaults.colors(selectedTextColor = colors.primary,
                            selectedIconColor = colors.primary, indicatorColor = colors.primaryContainer),
                        icon = { Text(when(item) { AppDestination.LIBRARY -> "▤"; AppDestination.ASSISTANT -> "✦"; AppDestination.SETTINGS -> "⚙" }) },
                        label = { Text(item.label) }) }
                }
            }) { insets ->
            Row(Modifier.fillMaxSize().padding(insets)) {
                if (showNavigation && wide) Column(Modifier.width(170.dp).fillMaxHeight().background(navigationBackground).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (destination == AppDestination.LIBRARY) {
                        Spacer(Modifier.height(32.dp))
                    } else {
                        Text("CLOUDREADER", letterSpacing = 2.sp, style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.height(16.dp))
                    }
                    AppDestination.entries.forEach { item ->
                        if (destination == item) FilledTonalButton(onClick = { onDestination(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.label) }
                        else TextButton(onClick = { onDestination(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.label) }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    CompositionLocalProvider(LocalShelfControls provides ShelfControls(onDestination, layout, onLayoutChange)) {
                        content()
                    }
                }
            }
        }
    }
}

@Composable
fun LibraryContent(books: List<BookRecord>, search: String, favoritesOnly: Boolean, syncStatus: String,
    onSearch: (String) -> Unit, onFavorites: () -> Unit, onImport: () -> Unit, onSync: () -> Unit,
    onOpen: (BookRecord) -> Unit, onAsk: (BookRecord) -> Unit, onFavorite: (BookRecord) -> Unit, onRemove: (BookRecord) -> Unit,
    onRename: (BookRecord, String) -> Unit, cover: @Composable (BookRecord) -> ImageBitmap? = { null },
    onFinish: ((BookRecord) -> Unit)? = null, lookup: ((BookRecord) -> ShelfDetails?)? = null) {
    var otherFilter by rememberSaveable { mutableStateOf(ShelfFilter.ALL.name) }
    val filter = if (favoritesOnly) ShelfFilter.FAVORITES else ShelfFilter.valueOf(otherFilter)
    val details = remember(books) { mutableStateMapOf<String, ShelfDetails>() }
    LaunchedEffect(books) {
        if (lookup != null) for (book in books) {
            if (book.author.isNullOrBlank() || book.format == "epub") {
                withContext(Dispatchers.IO) { lookup(book) }?.let { details[book.id] = it }
            }
        }
    }
    val state = remember(books, search, filter, details.toMap()) {
        LibraryPresentation(books, search, favoritesOnly, filter, details.toMap())
    }
    var menuId by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<BookRecord?>(null) }
    var renameID by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    fun rename(book: BookRecord) {
        title = book.title
        renameID = book.id
    }
    val ink = MaterialTheme.colorScheme.onBackground
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val muted = ink.copy(alpha = .68f)
    val controls = LocalShelfControls.current
    BoxWithConstraints(Modifier.fillMaxSize().background(if (dark) Color.Black else Color(0xfff2f2f7)).drawBehind {
        val radius = minOf(390.dp.toPx(), size.width * .74f).coerceAtLeast(1f)
        drawRect(Brush.radialGradient(
            listOf(if (dark) Color(0x805e4529) else Color(0x99efbe93), Color.Transparent),
            center = Offset(size.width - radius * .33f, 0f), radius = radius))
    }, contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 800.dp && maxHeight >= 480.dp
        val inset = when {
            wide -> 30.dp
            maxWidth < 370.dp -> 14.dp
            else -> 22.dp
        }
        val showReading = controls?.layout?.showContinueReading ?: true
        val feature = if (showReading) state.continuing ?: state.ordered.firstOrNull()?.takeIf { wide } else null
        val readingColumn = wide && feature != null
        val featureWidth = minOf(400.dp, maxWidth * .38f)
        val fontScale = LocalDensity.current.fontScale
        val tight = maxWidth < 480.dp || fontScale > 1.15f
        val mini = maxWidth < 380.dp || (maxWidth < 480.dp && fontScale > 1.15f)
        val aiIconOnly = maxWidth < 416.dp || fontScale > 1.05f
        // Keep full touch targets when large text leaves too little room for the title.
        val stacked = maxWidth < 320.dp || (maxWidth < 380.dp && fontScale > 1.05f) ||
            (maxWidth < 480.dp && fontScale > 1.45f)
        Column(Modifier.widthIn(max = 1450.dp).fillMaxSize().padding(horizontal = inset)) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(if (tight) 4.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (controls != null) LibraryLayoutMenu(controls, state.continuing, onOpen)
                if (stacked) Spacer(Modifier.weight(1f)) else Column(Modifier.weight(1f)) {
                    if (!mini) Text("CLOUDREADER", color = muted, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                        fontSize = if (tight) 9.sp else 11.sp, lineHeight = 15.sp, maxLines = 1)
                    Text("Library", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                        fontSize = if (mini) 19.sp else if (tight) 28.sp else 34.sp, lineHeight = 40.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!readingColumn) {
                    ShelfAction("Sync now", onSync, Modifier.semantics { stateDescription = syncStatus }) {
                        Text("↻", fontSize = 23.sp)
                    }
                }
                if (controls != null) {
                    ShelfAction("Ask AI", { controls.navigate(AppDestination.ASSISTANT) }) {
                        Text(if (aiIconOnly) "✦" else "✦  Ask AI", fontSize = if (aiIconOnly) 19.sp else 14.sp,
                            fontWeight = FontWeight.SemiBold)
                    }
                }
                ShelfAction("+ Import", onImport) {
                    Text(if (wide) "+ Import" else "+", fontSize = if (wide) 14.sp else 26.sp,
                        fontWeight = FontWeight.SemiBold)
                }
            }
            if (stacked) Text("Library", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                fontSize = 24.sp, modifier = Modifier.padding(bottom = 12.dp))
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                if (readingColumn) {
                    Column(Modifier.width(featureWidth).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        FeaturedBook(feature, state.percentage(feature), cover, onOpen, ::rename, wide = true)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(syncStatus, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            TextButton(onClick = onSync) { Text("Sync now") }
                        }
                        Text("${books.size} ${if (books.size == 1) "book" else "books"} · ${books.count { it.isBookmarked }} saved",
                            color = muted)
                    }
                }
                LazyVerticalGrid(columns = GridCells.Adaptive(if (wide) 176.dp else if (tight) 128.dp else 142.dp),
                    modifier = Modifier.weight(1f).fillMaxHeight(), horizontalArrangement = Arrangement.spacedBy(17.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (!readingColumn) {
                                if (syncStatus != "Your shelf is ready offline") {
                                    Text(syncStatus, color = muted, style = MaterialTheme.typography.labelMedium)
                                }
                                feature?.let { FeaturedBook(it, state.percentage(it), cover, onOpen, ::rename) }
                            }
                            ShelfSearch(search, onSearch)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("All books", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
                                    fontSize = 25.sp, lineHeight = 30.sp, modifier = Modifier.weight(1f))
                                Text("${state.visible.size} ${if (state.visible.size == 1) "book" else "books"}",
                                    color = muted, fontSize = 13.sp)
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ShelfFilter.entries.forEach { candidate ->
                                    FilterChip(selected = filter == candidate, onClick = {
                                        if (favoritesOnly != (candidate == ShelfFilter.FAVORITES)) onFavorites()
                                        otherFilter = if (candidate == ShelfFilter.FAVORITES) ShelfFilter.ALL.name else candidate.name
                                    }, label = { Text(candidate.label) }, shape = RoundedCornerShape(50))
                                }
                            }
                            if (state.visible.isEmpty()) {
                                Text(if (books.isEmpty()) "Import a book to begin." else "No books match this view.",
                                    modifier = Modifier.padding(vertical = 20.dp))
                            }
                        }
                    }
                    items(state.visible, key = { it.id }) { book ->
                        Column(Modifier.fillMaxWidth()) {
                            Box {
                                BookCover(book, cover, Modifier.fillMaxWidth().aspectRatio(.72f)
                                    .combinedClickable(onClick = { onOpen(book) }, onLongClick = { menuId = book.id }).semantics { contentDescription = "Open ${book.title}" })
                                IconToggleButton(checked = book.isBookmarked, onCheckedChange = { onFavorite(book) },
                                    modifier = Modifier.align(Alignment.TopEnd).semantics {
                                        contentDescription = if (book.isBookmarked) "Remove favorite" else "Add favorite"
                                    }) {
                                    Box(Modifier.size(27.dp).background(Color.Black.copy(alpha = .36f), CircleShape),
                                        contentAlignment = Alignment.Center) {
                                        Text(if (book.isBookmarked) "♥" else "♡", color = Color.White, fontSize = 17.sp)
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).clickable { onOpen(book) }.padding(vertical = 3.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(book.title, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
                                        fontSize = 15.sp, lineHeight = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(state.author(book) ?: book.format.uppercase(), fontSize = 10.sp, lineHeight = 14.sp,
                                        fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = muted,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                BookMenu(book, menuId == book.id, { menuId = if (it) book.id else null },
                                    onFavorite = { onFavorite(book) }, onFinish = onFinish, onRename = { rename(book) }, onAsk = { onAsk(book) }, onRemove = { removing = book })
                            }
                            val progress = state.percentage(book)
                            if (progress != null && book.progress > 0) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.weight(1f).height(3.dp))
                                    Text(readingPercentage(progress), style = MaterialTheme.typography.labelSmall, color = muted)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    renameID?.let { id ->
        val book = books.firstOrNull { it.id == id }
        if (book != null) AlertDialog(onDismissRequest = { renameID = null }, title = { Text("Rename book") },
            text = { OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Title") }) },
            confirmButton = { TextButton(enabled = title.isNotBlank(), onClick = {
                onRename(book, title.trim())
                renameID = null
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renameID = null }) { Text("Cancel") } })
    }
    removing?.let { book -> AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove from library?") },
        text = { Text("Remove ${book.title} and sync its deletion to your selected destinations? Your original imported file is kept.") },
        confirmButton = { TextButton(onClick = { onRemove(book); removing = null }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } }) }
}

@Composable
private fun BookMenu(book: BookRecord, expanded: Boolean, expand: (Boolean) -> Unit,
    onFavorite: () -> Unit, onFinish: ((BookRecord) -> Unit)?, onRename: () -> Unit, onAsk: () -> Unit, onRemove: () -> Unit) {
    Box {
        IconButton(onClick = { expand(true) }, modifier = Modifier.semantics { contentDescription = "Options for ${book.title}" }) {
            Text("•••", letterSpacing = 1.sp)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expand(false) }) {
            DropdownMenuItem(text = { Text(if (book.isBookmarked) "Remove from favorites" else "Add to favorites") },
                onClick = { expand(false); onFavorite() })
            if (onFinish != null && book.progress < 1) DropdownMenuItem(text = { Text("Mark as finished") },
                onClick = { expand(false); onFinish(book) })
            DropdownMenuItem(text = { Text("Ask AI") }, onClick = { expand(false); onAsk() })
            DropdownMenuItem(text = { Text("Rename") }, onClick = { expand(false); onRename() })
            DropdownMenuItem(text = { Text("Remove from library", color = MaterialTheme.colorScheme.error) },
                onClick = { expand(false); onRemove() })
        }
    }
}

@Composable
private fun FeaturedBook(book: BookRecord, progress: Double?, cover: @Composable (BookRecord) -> ImageBitmap?,
    onOpen: (BookRecord) -> Unit, onRename: (BookRecord) -> Unit, wide: Boolean = false) {
    Card(onClick = { onOpen(book) }, shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (wide) Color(0xff26403d) else MaterialTheme.colorScheme.surface.copy(alpha = .72f),
            contentColor = if (wide) Color.White else MaterialTheme.colorScheme.onSurface)) {
        Row(Modifier.fillMaxWidth().then(if (wide) Modifier.background(Brush.linearGradient(
            listOf(Color(0xff45635c), Color(0xff26403d)))) else Modifier).padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BookCover(book, cover, Modifier.width(72.dp).height(102.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (book.lastOpenedAt == null) "READY TO READ" else "CONTINUE READING",
                    style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp)
                Text(book.title, fontFamily = FontFamily.Serif, fontSize = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (progress != null) LinearProgressIndicator(progress = { progress.toFloat() }, modifier = Modifier.fillMaxWidth(),
                    color = if (wide) Color.White else MaterialTheme.colorScheme.primary,
                    trackColor = if (wide) Color.White.copy(alpha = .22f) else MaterialTheme.colorScheme.surfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(book.format.uppercase() + (progress?.let { " · " + readingPercentage(it) } ?: ""), style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { onRename(book) }, contentPadding = PaddingValues(2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = if (wide) Color.White else MaterialTheme.colorScheme.primary)) { Text("Rename") }
                }
            }
        }
    }
}

/** Kept outside the scrolling grid so the restore controls are always reachable. */
@Composable
private fun LibraryLayoutMenu(controls: ShelfControls, currentBook: BookRecord?, onOpen: (BookRecord) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val layout = controls.layout
    val ink = MaterialTheme.colorScheme.onBackground
    fun update(next: LibraryLayout) {
        expanded = false
        controls.onLayoutChange(next)
    }
    Box {
        ShelfAction("Library layout", { expanded = true }) {
            Canvas(Modifier.size(22.dp)) {
                val stroke = 1.65.dp.toPx()
                val r = 3.dp.toPx()
                drawRoundRect(ink, topLeft = Offset(stroke, r), size = Size(size.width - 2 * stroke, size.height - 2 * r),
                    cornerRadius = CornerRadius(r), style = Stroke(stroke))
                val x = size.width * .38f
                drawLine(ink, Offset(x, r), Offset(x, size.height - r), stroke)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 232.dp, max = 310.dp)) {
            LayoutChoice("Navigation bar", layout.showNavigation) {
                update(layout.copy(showNavigation = !layout.showNavigation))
            }
            LayoutChoice("Continue Reading", layout.showContinueReading) {
                update(layout.copy(showContinueReading = !layout.showContinueReading))
            }
            val resume = currentBook?.takeIf { !layout.showContinueReading }
            if (resume != null || !layout.showNavigation) HorizontalDivider()
            if (resume != null) {
                DropdownMenuItem(text = { Text("Resume ${resume.title}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = { expanded = false; onOpen(resume) })
            }
            if (!layout.showNavigation) {
                DropdownMenuItem(text = { Text(AppDestination.SETTINGS.label) },
                    onClick = { expanded = false; controls.navigate(AppDestination.SETTINGS) })
            }
        }
    }
}

@Composable
private fun LayoutChoice(label: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = onClick,
        trailingIcon = { Checkbox(checked, onCheckedChange = null) },
        modifier = Modifier.semantics { toggleableState = ToggleableState(checked) })
}

@Composable
private fun ShelfAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    val shape = RoundedCornerShape(50)
    Box(modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clip(shape)
        .background(Color.White.copy(alpha = if (ink.luminance() > .5f) .10f else .42f))
        .border(1.dp, ink.copy(alpha = .12f), shape)
        .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label }
        .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun ShelfSearch(search: String, onSearch: (String) -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    val shape = RoundedCornerShape(16.dp)
    val label = "Search your library"
    BasicTextField(value = search, onValueChange = onSearch, singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = label }
            .background(MaterialTheme.colorScheme.surface.copy(alpha = .55f), shape)
            .border(1.dp, ink.copy(alpha = .11f), shape).padding(horizontal = 15.dp),
        decorationBox = { field ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Canvas(Modifier.size(18.dp)) {
                    val accent = ink.copy(alpha = .55f)
                    val stroke = 1.6.dp.toPx()
                    drawCircle(accent, size.width * .34f, Offset(size.width * .4f, size.height * .4f), style = Stroke(stroke))
                    drawLine(accent, Offset(size.width * .65f, size.height * .65f), Offset(size.width, size.height), stroke)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (search.isEmpty()) Text(label, color = ink.copy(alpha = .55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
                if (search.isNotEmpty()) TextButton(onClick = { onSearch("") }) { Text("Clear") }
            }
        })
}

private val coverColors = listOf(
    Color(0xff4f6b63) to Color(0xff294540),
    Color(0xffb3614a) to Color(0xff6b332b),
    Color(0xff63709c) to Color(0xff3b456b),
    Color(0xffba9966) to Color(0xff78593b),
    Color(0xff916b78) to Color(0xff574057),
)

@Composable
private fun BookCover(book: BookRecord, cover: @Composable (BookRecord) -> ImageBitmap?, modifier: Modifier) {
    val artwork = cover(book)
    val shape = RoundedCornerShape(17.dp)
    val style = modifier.shadow(7.dp, shape).clip(shape)
    if (artwork != null) {
        Image(artwork, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = style.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        // Swift UUID.uuidString uses uppercase hexadecimal digits.
        val pair = coverColors[book.id.uppercase().sumOf { it.code } % coverColors.size]
        BoxWithConstraints(style.background(Brush.linearGradient(listOf(pair.first, pair.second)))) {
            val compact = maxWidth <= 90.dp
            val ruleWidth = maxWidth * .42f
            val padding = if (compact) 6.dp else 14.dp
            Box(Modifier.fillMaxHeight().width(7.dp).background(Color.Black.copy(alpha = .13f)))
            Column(Modifier.fillMaxSize().padding(start = 7.dp).padding(padding),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Canvas(Modifier.size(if (compact) 15.dp else 20.dp)) {
                    val ink = Color.White.copy(alpha = .78f)
                    val w = size.width * .75f
                    drawRoundRect(ink, size = Size(w, size.height), cornerRadius = CornerRadius(2.dp.toPx()),
                        style = Stroke(1.2.dp.toPx()))
                    drawLine(ink, Offset(0f, size.height * .82f), Offset(w, size.height * .82f), 1.2.dp.toPx())
                    drawLine(ink, Offset(w * .19f, 0f), Offset(w * .19f, size.height * .82f), 1.dp.toPx())
                }
                Spacer(Modifier.weight(1f))
                Text(book.title, color = Color.White, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
                    fontSize = if (compact) 11.sp else 15.sp, lineHeight = if (compact) 14.sp else 18.sp,
                    maxLines = if (compact) 1 else 3, overflow = TextOverflow.Ellipsis)
                Box(Modifier.width(ruleWidth).height(1.dp).background(Color.White.copy(alpha = .68f)))
            }
        }
    }
}
