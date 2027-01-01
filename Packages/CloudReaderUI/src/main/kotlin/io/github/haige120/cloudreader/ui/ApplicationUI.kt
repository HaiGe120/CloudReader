package io.github.haige120.cloudreader.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.lazy.grid.GridItemSpan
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
        primary = Color(0xFF9ED6BF), secondary = Color(0xFFD4BA9E), background = Color(0xFF20211E), surface = Color(0xFF292A26),
        onPrimary = Color(0xFF203425), onSecondary = Color(0xFF382B1D),
        onBackground = Color(0xFFF0EEE6), onSurface = Color(0xFFF0EEE6), onSurfaceVariant = Color(0xFFD2D5C9),
        secondaryContainer = Color(0xFF354438), onSecondaryContainer = Color(0xFFE0EBDD), surfaceVariant = Color(0xFF33372F),
        primaryContainer = Color(0xFF354438), onPrimaryContainer = Color(0xFFE0EBDD),
        error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF63312D), onErrorContainer = Color(0xFFFFDAD6),
        outline = Color(0xFF969B8F), outlineVariant = Color(0xFF535750),
        surfaceContainer = Color(0xFF292A26), surfaceContainerHigh = Color(0xFF30312D),
        surfaceContainerHighest = Color(0xFF3D403A), surfaceTint = Color(0xFF9ED6BF),
    ) else lightColorScheme(
        primary = Color(0xFF2E6352), secondary = Color(0xFF80654B), background = Color(0xFFF7F3E9), surface = Color(0xFFFFFDF7),
        onPrimary = Color.White, onSecondary = Color.White,
        onSurface = Color(0xFF292621), onBackground = Color(0xFF292621), onSurfaceVariant = Color(0xFF4D5549),
        secondaryContainer = Color(0xFFE1E8DC), onSecondaryContainer = Color(0xFF29382D), surfaceVariant = Color(0xFFEAE8DE),
        primaryContainer = Color(0xFFE1E8DC), onPrimaryContainer = Color(0xFF29382D),
        error = Color(0xFF9C3229), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
        outline = Color(0xFF70786A), outlineVariant = Color(0xFFD9D9CE),
        surfaceContainer = Color(0xFFFFFDF7), surfaceContainerHigh = Color(0xFFF9F6EF),
        surfaceContainerHighest = Color(0xFFEAE8DE), surfaceTint = Color(0xFF2E6352),
    )

/** Device-local display options. They never change the user's books or synced reading positions. */
data class LibraryLayout(
    val showNavigation: Boolean = false,
    val showContinueReading: Boolean = true,
    val list: Boolean = false,
    val order: ShelfOrder = ShelfOrder.DEFAULT,
) {
    companion object {
        const val LIST = "library.list"
        const val ORDER = "library.order"
        const val NAVIGATION = "library.showNavigation"
        const val CONTINUE_READING = "library.showContinueReading"
        val keys = setOf(NAVIGATION, CONTINUE_READING, LIST, ORDER)
        fun load(read: (String) -> String?) = LibraryLayout(
            showNavigation = read(NAVIGATION)?.toBooleanStrictOrNull() ?: false,
            showContinueReading = read(CONTINUE_READING)?.toBooleanStrictOrNull() ?: true,
            list = read(LIST)?.toBooleanStrictOrNull() ?: false,
            order = ShelfOrder.fromPreference(read(ORDER)),
        )
    }

    fun changesFrom(previous: LibraryLayout) = buildMap {
        if (showNavigation != previous.showNavigation) put(NAVIGATION, showNavigation.toString())
        if (showContinueReading != previous.showContinueReading) put(CONTINUE_READING, showContinueReading.toString())
        if (list != previous.list) put(LIST, list.toString())
        if (order != previous.order) put(ORDER, order.name)
    }
}

internal class ShelfControls(
    val navigate: (AppDestination) -> Unit,
    val layout: LibraryLayout,
    val onLayoutChange: (LibraryLayout) -> Unit,
    val onStorage: () -> Unit,
)

private val LocalShelfControls = compositionLocalOf<ShelfControls?> { null }

@Composable
fun CloudReaderShell(destination: AppDestination, onDestination: (AppDestination) -> Unit,
    snackbar: SnackbarHostState, layout: LibraryLayout, onLayoutChange: (LibraryLayout) -> Unit,
    onStorage: () -> Unit = { onDestination(AppDestination.SETTINGS) },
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
            Row(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets)) {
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
                Box(Modifier.weight(1f).fillMaxHeight().imePadding()) {
                    CompositionLocalProvider(LocalShelfControls provides ShelfControls(onDestination, layout, onLayoutChange, onStorage)) {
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
    onFinish: ((BookRecord) -> Unit)? = null, lookup: ((BookRecord) -> ShelfDetails?)? = null,
    elapsed: (String) -> Long = { 0L }, lastSync: String? = null,
    searchRequest: Int = 0, onSearchHandled: () -> Unit = {},
    searchBackHandler: @Composable (close: () -> Unit) -> Unit = {}) {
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
    val controls = LocalShelfControls.current
    val layout = controls?.layout ?: LibraryLayout()
    val state = remember(books, search, filter, details.toMap(), layout.order) {
        LibraryPresentation(books, search, favoritesOnly, filter, details.toMap(), layout.order)
    }
    var searching by rememberSaveable { mutableStateOf(search.isNotEmpty()) }
    // Restoring the shelf or moving the dock must not reopen the keyboard.
    var focusSearch by remember { mutableStateOf(false) }
    LaunchedEffect(searchRequest) {
        if (searchRequest > 0) {
            searching = true
            focusSearch = true
            onSearchHandled()
        }
    }
    fun toggleSearch() {
        if (searching) onSearch("")
        searching = !searching
        focusSearch = searching
    }
    if (searching) searchBackHandler(::toggleSearch)
    fun chooseFilter(candidate: ShelfFilter) {
        if (favoritesOnly != (candidate == ShelfFilter.FAVORITES)) onFavorites()
        otherFilter = if (candidate == ShelfFilter.FAVORITES) ShelfFilter.ALL.name else candidate.name
    }
    var menuId by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<BookRecord?>(null) }
    var renameID by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    fun rename(book: BookRecord) {
        title = book.title
        renameID = book.id
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val scale = LocalDensity.current.fontScale
    val list = layout.list || scale >= 1.5f
    val narrowing = filter != ShelfFilter.ALL || search.isNotBlank()
    val grid = key(filter, search, layout.order, list) {
        androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    }
    BoxWithConstraints(Modifier.fillMaxSize()
        .background(if (dark) Color(0xff161616) else Color(0xfffaf9f5))
        .background(Brush.verticalGradient(listOf(Color(0xffe6b069).copy(alpha = if (dark) .23f else .18f),
            Color.Transparent), endY = with(LocalDensity.current) { 380.dp.toPx() })),
        contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= 850.dp && maxHeight >= 480.dp && scale < 1.5f
        val inset = if (wide) 28.dp else if (maxWidth < 365.dp) 14.dp else 20.dp
        val feature = if (layout.showContinueReading && !narrowing) state.continuing else null
        val column = if (wide && layout.showContinueReading && !narrowing)
            feature ?: state.ordered.firstOrNull { it.progress < 1.0 } else null
        val minCover = (if (maxWidth >= 600.dp) 138.dp else 94.dp) * scale.coerceAtLeast(1f)
        Column(Modifier.widthIn(max = 1450.dp).fillMaxSize().padding(horizontal = inset)) {
            LibraryHeader(controls, state.continuing, books.size, onOpen, onImport, onSync, syncStatus)
            if (books.isEmpty()) {
                EmptyShelf(onImport)
                return@Column
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                if (column != null) {
                    Column(Modifier.width(minOf(360.dp, this@BoxWithConstraints.maxWidth * .36f)).verticalScroll(rememberScrollState())
                        .padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        FeaturedBook(column, state.author(column), state.percentage(column), elapsed(column.id), cover, onOpen)
                        SyncSummary(books, syncStatus, lastSync, controls?.onStorage ?: onSync, onSync)
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    LazyVerticalGrid(columns = if (list) GridCells.Fixed(1) else GridCells.Adaptive(minCover),
                        state = grid, modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(if (list) 14.dp else 21.dp),
                        contentPadding = PaddingValues(bottom = if (searching || (!wide && feature != null)) 105.dp else 84.dp)) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            LibraryFilters(filter, ::chooseFilter)
                        }
                        if (state.visible.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                            EmptySelection(filter, search) { onSearch(""); chooseFilter(ShelfFilter.ALL) }
                        }
                        items(state.visible, key = { it.id }) { book ->
                            BookTile(book, state.author(book), state.percentage(book), list, cover,
                                onOpen = { onOpen(book) }, onLongClick = { menuId = book.id }, onFavorite = { onFavorite(book) }) {
                                BookMenu(book, menuId == book.id, { menuId = if (it) book.id else null },
                                    onFavorite = { onFavorite(book) }, onFinish = onFinish,
                                    onRename = { rename(book) }, onAsk = { onAsk(book) }, onRemove = { removing = book })
                            }
                        }
                    }
                    ReadingDock(feature?.takeUnless { wide }, feature?.let(state::percentage),
                        feature?.let { elapsed(it.id) } ?: 0L, cover, onOpen, search, onSearch,
                        searching, onToggle = ::toggleSearch, focusSearch = focusSearch,
                        onFocused = { focusSearch = false }, modifier = Modifier.align(if (wide) Alignment.BottomCenter else Alignment.BottomEnd))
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
        ActionIcon("Actions for ${book.title}", Glyph.MORE, { expand(true) }, Modifier.size(44.dp), MaterialTheme.colorScheme.primary)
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
