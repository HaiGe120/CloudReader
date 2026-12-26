package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.Image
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

@Composable
fun CloudReaderShell(destination: AppDestination, onDestination: (AppDestination) -> Unit,
    snackbar: SnackbarHostState, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        Scaffold(containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) }, bottomBar = {
                if (!wide) NavigationBar {
                    AppDestination.entries.forEach { item -> NavigationBarItem(
                        selected = destination == item, onClick = { onDestination(item) },
                        icon = { Text(when(item) { AppDestination.LIBRARY -> "▤"; AppDestination.ASSISTANT -> "✦"; AppDestination.SETTINGS -> "⚙" }) },
                        label = { Text(item.label) }) }
                }
            }) { insets ->
            Row(Modifier.fillMaxSize().padding(insets)) {
                if (wide) Column(Modifier.width(170.dp).fillMaxHeight().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("CLOUDREADER", letterSpacing = 2.sp, style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(16.dp))
                    AppDestination.entries.forEach { item ->
                        if (destination == item) FilledTonalButton(onClick = { onDestination(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.label) }
                        else TextButton(onClick = { onDestination(item) }, modifier = Modifier.fillMaxWidth()) { Text(item.label) }
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) { content() }
            }
        }
    }
}

@Composable
fun LibraryContent(books: List<BookRecord>, search: String, favoritesOnly: Boolean, syncStatus: String,
    onSearch: (String) -> Unit, onFavorites: () -> Unit, onImport: () -> Unit, onSync: () -> Unit,
    onOpen: (BookRecord) -> Unit, onAsk: (BookRecord) -> Unit, onFavorite: (BookRecord) -> Unit, onRemove: (BookRecord) -> Unit,
    onRename: (BookRecord, String) -> Unit, cover: @Composable (BookRecord) -> ImageBitmap? = { null }) {
    val state = remember(books, search, favoritesOnly) { LibraryPresentation(books, search, favoritesOnly) }
    var removing by remember { mutableStateOf<BookRecord?>(null) }
    var renameID by rememberSaveable { mutableStateOf<String?>(null) }
    var title by rememberSaveable { mutableStateOf("") }
    fun rename(book: BookRecord) {
        title = book.title
        renameID = book.id
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp && maxHeight >= 480.dp
        val inset = if (maxWidth < 400.dp) 12.dp else 22.dp
        val feature = state.continuing ?: state.ordered.firstOrNull()?.takeIf { wide }
        Column(Modifier.fillMaxSize().padding(horizontal = inset)) {
            Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Library", fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, fontSize = 30.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                TextButton(onClick = onSync, contentPadding = PaddingValues(6.dp)) { Text("Sync now") }
                FilledTonalButton(onClick = onImport, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("+ Import") }
            }
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (wide && feature != null) {
                    Column(Modifier.weight(.38f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        FeaturedBook(feature, cover, onOpen, ::rename)
                        Text(syncStatus, style = MaterialTheme.typography.bodyMedium)
                        Text("${books.size} ${if (books.size == 1) "book" else "books"} · ${books.count { it.isBookmarked }} saved",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                LazyVerticalGrid(columns = GridCells.Adaptive(140.dp), modifier = Modifier.weight(.62f).fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!wide || feature == null) {
                                Text(syncStatus, style = MaterialTheme.typography.labelMedium)
                                feature?.let { FeaturedBook(it, cover, onOpen, ::rename) }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Your shelf", fontFamily = FontFamily.Serif, fontSize = 23.sp, modifier = Modifier.weight(1f))
                                FilterChip(selected = favoritesOnly, onClick = onFavorites, label = { Text("Favorites") })
                            }
                            OutlinedTextField(search, onSearch, singleLine = true, label = { Text("Search your library") },
                                trailingIcon = if (search.isEmpty()) null else ({
                                    TextButton(onClick = { onSearch("") }) { Text("Clear") }
                                }), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
                            if (state.visible.isEmpty()) {
                                Text(if (books.isEmpty()) "Import a book to begin." else "No books match this view.",
                                    modifier = Modifier.padding(vertical = 20.dp))
                            }
                        }
                    }
                    items(state.visible, key = { it.id }) { book ->
                        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                BookCover(book, cover, Modifier.fillMaxWidth().aspectRatio(.72f)
                                    .clickable { onOpen(book) }.semantics { contentDescription = "Open ${book.title}" })
                                Text(book.title, fontFamily = FontFamily.Serif, maxLines = 2, minLines = 2,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { onOpen(book) })
                                Text(book.author ?: book.format.uppercase(), style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                LinearProgressIndicator(progress = { book.progress.toFloat() }, modifier = Modifier.fillMaxWidth().height(3.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconToggleButton(checked = book.isBookmarked, onCheckedChange = { onFavorite(book) },
                                        modifier = Modifier.semantics { contentDescription = if (book.isBookmarked) "Remove favorite" else "Add favorite" }) {
                                        Text(if (book.isBookmarked) "♥" else "♡", style = MaterialTheme.typography.titleLarge)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Text("${(book.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall)
                                    BookMenu(book, onRename = { rename(book) }, onAsk = { onAsk(book) }, onRemove = { removing = book })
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
private fun BookMenu(book: BookRecord, onRename: () -> Unit, onAsk: () -> Unit, onRemove: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.semantics { contentDescription = "Options for ${book.title}" }) {
            Text("•••", letterSpacing = 1.sp)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("Ask AI") }, onClick = { expanded = false; onAsk() })
            DropdownMenuItem(text = { Text("Rename") }, onClick = { expanded = false; onRename() })
            DropdownMenuItem(text = { Text("Remove from library", color = MaterialTheme.colorScheme.error) },
                onClick = { expanded = false; onRemove() })
        }
    }
}

@Composable
private fun FeaturedBook(book: BookRecord, cover: @Composable (BookRecord) -> ImageBitmap?,
    onOpen: (BookRecord) -> Unit, onRename: (BookRecord) -> Unit) {
    Card(onClick = { onOpen(book) }, shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BookCover(book, cover, Modifier.width(72.dp).height(102.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (book.lastOpenedAt == null) "READY TO READ" else "CONTINUE READING",
                    style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp)
                Text(book.title, fontFamily = FontFamily.Serif, fontSize = 22.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(progress = { book.progress.toFloat() }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${book.format.uppercase()} · ${(book.progress * 100).toInt()}%", style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = { onRename(book) }, contentPadding = PaddingValues(2.dp)) { Text("Rename") }
                }
            }
        }
    }
}

@Composable
private fun BookCover(book: BookRecord, cover: @Composable (BookRecord) -> ImageBitmap?, modifier: Modifier) {
    val artwork = cover(book)
    val style = modifier.clip(RoundedCornerShape(10.dp))
    if (artwork != null) {
        Image(artwork, contentDescription = null, contentScale = ContentScale.Fit,
            modifier = style.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        val swatches = listOf(0xFF436352, 0xFF80654B, 0xFF526D74, 0xFF8B5B50, 0xFF685974)
        val color = Color(swatches[(book.id.hashCode() and Int.MAX_VALUE) % swatches.size])
        BoxWithConstraints(style.background(Brush.linearGradient(listOf(color, Color(0xff232822)))).padding(10.dp)) {
            if (maxWidth > 90.dp) Text("CLOUDREADER", color = Color.White.copy(alpha = .8f), fontSize = 8.sp, letterSpacing = 1.sp)
            Text(book.title, modifier = Modifier.align(Alignment.CenterStart), color = Color.White, fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold, fontSize = if (maxWidth > 90.dp) 18.sp else 12.sp,
                lineHeight = if (maxWidth > 90.dp) 22.sp else 14.sp,
                maxLines = if (maxWidth > 90.dp) 4 else 3, overflow = TextOverflow.Ellipsis)
            Text(book.format.uppercase(), modifier = Modifier.align(Alignment.BottomStart), color = Color.White,
                style = MaterialTheme.typography.labelSmall)
        }
    }
}
