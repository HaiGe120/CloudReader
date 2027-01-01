package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.core.model.BookRecord

private fun countLabel(count: Int) = if (count == 1) "1 book" else "$count books"

@Composable
internal fun LibraryHeader(controls: ShelfControls?, current: BookRecord?, count: Int, onOpen: (BookRecord) -> Unit,
    onImport: () -> Unit, onSync: () -> Unit, status: String) {
    val scale = LocalDensity.current.fontScale
    val heading = @Composable {
        Text("Library", Modifier.semantics { heading() }, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold,
            fontSize = 34.sp, lineHeight = 40.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val buttons = @Composable {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (controls != null) Glass {
                Row(Modifier.padding(horizontal = 3.dp)) {
                    ActionIcon("Ask AI", Glyph.ASK, { controls.navigate(AppDestination.ASSISTANT) })
                    ViewOptions(controls, current, count, onOpen, onSync, status, scale >= 1.5f)
                    ActionIcon("Settings", Glyph.SETTINGS, { controls.navigate(AppDestination.SETTINGS) })
                }
            }
            Glass { ActionIcon("Import books", Glyph.ADD, onImport, size = 23.dp) }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp)) {
        if (maxWidth < 222.dp + 126.dp * scale) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { heading(); buttons() }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) { heading(); buttons() }
    }
}

@Composable
private fun ViewOptions(controls: ShelfControls, current: BookRecord?, count: Int, onOpen: (BookRecord) -> Unit,
    onSync: () -> Unit, status: String, large: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    val layout = controls.layout
    val focus = LocalFocusManager.current
    fun close() { expanded = false; sorting = false }
    fun update(next: LibraryLayout) { close(); controls.onLayoutChange(next) }
    Box {
        ActionIcon("View and sort", Glyph.SORT, {
            // A popup can otherwise restore search focus and pan the toolbar out of the window.
            focus.clearFocus(force = true)
            expanded = true
        }, tint = MaterialTheme.colorScheme.primary)
        DropdownMenu(expanded, ::close, modifier = Modifier.widthIn(min = 226.dp, max = 310.dp),
            shape = RoundedCornerShape(20.dp), containerColor = MaterialTheme.colorScheme.surface) {
            if (sorting) {
                DropdownMenuItem(text = { Text("Sort by") }, leadingIcon = { Mark(Glyph.BACK, size = 16.dp) },
                    onClick = { sorting = false })
                HorizontalDivider()
                ShelfOrder.entries.forEach { order ->
                    MenuChoice(order.label, layout.order == order) { update(layout.copy(order = order)) }
                }
            } else {
                MenuChoice("Covers", !layout.list && !large, !large) { update(layout.copy(list = false)) }
                MenuChoice("List", layout.list || large, !large) { update(layout.copy(list = true)) }
                DropdownMenuItem(text = { Text("Sort by") }, onClick = { sorting = true },
                    trailingIcon = { Text(layout.order.label, color = MaterialTheme.colorScheme.primary) })
                HorizontalDivider()
                MenuChoice("Navigation bar", layout.showNavigation) { update(layout.copy(showNavigation = !layout.showNavigation)) }
                MenuChoice("Continue Reading", layout.showContinueReading) {
                    update(layout.copy(showContinueReading = !layout.showContinueReading))
                }
                if (current != null && !layout.showContinueReading) {
                    DropdownMenuItem(text = { Text("Resume ${current.title}", maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        onClick = { close(); onOpen(current) })
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Sync now") }, onClick = { close(); onSync() },
                    leadingIcon = { Mark(Glyph.SYNC) }, modifier = Modifier.semantics { stateDescription = status })
                Text(countLabel(count), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MenuChoice(label: String, active: Boolean, enabled: Boolean = true, choose: () -> Unit) {
    DropdownMenuItem(text = { Text(label) }, onClick = choose, enabled = enabled,
        trailingIcon = { if (active) Mark(Glyph.CHECK, MaterialTheme.colorScheme.primary, 17.dp) },
        modifier = Modifier.semantics { toggleableState = ToggleableState(active) })
}

@Composable
internal fun LibraryFilters(filter: ShelfFilter, choose: (ShelfFilter) -> Unit) {
    val choices = listOf(ShelfFilter.ALL, ShelfFilter.READING, ShelfFilter.FAVORITES, ShelfFilter.FINISHED)
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 250.dp * scale || scale >= 1.5f) {
            var menu by remember { mutableStateOf(false) }
            Glass {
                TextButton(onClick = { menu = true }, modifier = Modifier.semantics { contentDescription = "Filter books" }) {
                    Text(filter.label)
                    Spacer(Modifier.width(12.dp))
                    Mark(Glyph.DOWN, size = 16.dp)
                }
            }
            DropdownMenu(menu, { menu = false }) {
                choices.forEach { item -> MenuChoice(item.label, item == filter) { menu = false; choose(item) } }
            }
        } else Segments(choices, filter, ShelfFilter::label, choose,
            Modifier.widthIn(max = 440.dp).fillMaxWidth(), small = maxWidth < 350.dp * scale)
    }
}

@Composable
internal fun ReadingDock(book: BookRecord?, progress: Double?, elapsed: Long, cover: @Composable (BookRecord) -> ImageBitmap?,
    onOpen: (BookRecord) -> Unit, query: String, edit: (String) -> Unit, searching: Boolean, onToggle: () -> Unit,
    focusSearch: Boolean, onFocused: () -> Unit, modifier: Modifier = Modifier) {
    val large = LocalDensity.current.fontScale >= 1.5f
    Row(modifier.widthIn(max = 580.dp).fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
        if (searching) {
            Glass(Modifier.weight(1f)) {
                val requester = remember { FocusRequester() }
                val focus = LocalFocusManager.current
                LaunchedEffect(focusSearch) {
                    if (focusSearch) {
                        requester.requestFocus()
                        onFocused()
                    }
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Mark(Glyph.SEARCH, size = 17.dp)
                    BasicTextField(query, edit, Modifier.weight(1f).focusRequester(requester).onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { onToggle(); true } else false
                    }.semantics { contentDescription = "Search title or author" }, singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = LocalContentColor.current),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        decorationBox = { textField ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) Text("Search title or author", maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    color = LocalContentColor.current.copy(alpha = .65f))
                                textField()
                            }
                        })
                    if (query.isNotEmpty()) ActionIcon("Clear search", Glyph.CLOSE, { edit(""); requester.requestFocus() }, size = 16.dp)
                }
            }
        } else if (book != null) {
            Glass(Modifier.weight(1f), 35.dp) {
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { onOpen(book) }
                    .semantics { contentDescription = "Continue reading ${book.title}" }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!large) BookCover(book, cover, Modifier.width(35.dp).height(50.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(book.title, fontFamily = FontFamily.Serif, fontSize = 17.sp, lineHeight = 21.sp,
                            fontWeight = FontWeight.Bold, maxLines = if (large) 2 else 1, overflow = TextOverflow.Ellipsis)
                        val info = listOfNotNull("Continue", progress?.let(::readingPercentage),
                            elapsed.takeIf { it >= 1000 && !large }?.let(ReadingTimer::formatted))
                        Text(info.joinToString(" · "), fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = LocalContentColor.current.copy(alpha = .8f))
                    }
                    if (!large) Mark(Glyph.BOOK, MaterialTheme.colorScheme.primary, 22.dp)
                }
            }
        }
        Glass {
            ActionIcon(if (searching) "Close search" else "Search library",
                if (searching) Glyph.CLOSE else Glyph.SEARCH, onToggle, Modifier.size(58.dp), size = 24.dp)
        }
    }
}

@Composable
internal fun FeaturedBook(book: BookRecord, author: String?, progress: Double?, elapsed: Long,
    cover: @Composable (BookRecord) -> ImageBitmap?, onOpen: (BookRecord) -> Unit) {
    val shape = RoundedCornerShape(30.dp)
    Box(Modifier.fillMaxWidth().shadow(8.dp, shape).clip(shape)
        .background(Brush.linearGradient(listOf(Color(0xff45635c), Color(0xff26403d))))
        .clickable(role = Role.Button) { onOpen(book) }.semantics {
            contentDescription = if (book.lastOpenedAt != null) "Continue reading ${book.title}" else "Start reading ${book.title}"
        }) {
        Box(Modifier.size(242.dp).align(Alignment.TopEnd).offset(85.dp, (-70).dp).background(Color.White.copy(alpha = .08f), CircleShape))
        Box(Modifier.align(Alignment.TopEnd).padding(18.dp)) { Mark(Glyph.OPEN, Color.White.copy(alpha = .8f), 16.dp) }
        Row(Modifier.fillMaxWidth().heightIn(min = 254.dp).padding(22.dp), verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                Text(if (book.lastOpenedAt == null) "READY TO READ" else "CONTINUE READING", color = Color.White.copy(alpha = .8f),
                    fontSize = 10.sp, lineHeight = 14.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Bold)
                Text(book.title, fontFamily = FontFamily.Serif, color = Color.White, fontWeight = FontWeight.Bold,
                    fontSize = 25.sp, lineHeight = 29.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (author != null) Text(author, color = Color.White.copy(alpha = .85f), style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (progress != null) {
                    ProgressLine(progress, Color.White)
                    Text("${readingPercentage(progress)} read", color = Color.White.copy(alpha = .85f),
                        style = MaterialTheme.typography.bodySmall)
                }
                if (elapsed >= 1000) Row(horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Mark(Glyph.CLOCK, Color.White, 14.dp)
                    Text(ReadingTimer.formatted(elapsed), fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall, color = Color.White)
                }
            }
            BookCover(book, cover, Modifier.fillMaxWidth(.32f).aspectRatio(.70f).rotate(3f))
        }
    }
}

@Composable
internal fun SyncSummary(books: List<BookRecord>, status: String, lastSync: String?, open: () -> Unit, sync: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Glass(radius = 24.dp) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open)
            .semantics { contentDescription = "Sync & Storage" }.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Mark(Glyph.SYNC, colors.primary, 15.dp)
                Text("LIBRARY SYNC", style = MaterialTheme.typography.labelSmall, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                Mark(Glyph.OPEN, size = 14.dp)
            }
            Text(status, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("${countLabel(books.size)}   ·   ${books.count { it.isBookmarked }} saved", style = MaterialTheme.typography.bodySmall)
            if (lastSync != null) Text("Last synced $lastSync", style = MaterialTheme.typography.bodySmall)
            if (status == "Your shelf is ready offline") {
                Text("Connect storage to share this shelf with your other devices.", style = MaterialTheme.typography.bodySmall)
            } else TextButton(onClick = sync) { Text("Sync now") }
        }
    }
}

@Composable
private fun ProgressLine(progress: Double, tint: Color) {
    Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(tint.copy(alpha = .15f))) {
        Box(Modifier.fillMaxWidth(progress.toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(tint, CircleShape))
    }
}

@Composable
internal fun BookTile(book: BookRecord, author: String?, progress: Double?, list: Boolean,
    cover: @Composable (BookRecord) -> ImageBitmap?, onOpen: () -> Unit, onLongClick: () -> Unit, onFavorite: () -> Unit,
    menu: @Composable () -> Unit) {
    val muted = MaterialTheme.colorScheme.onBackground.copy(alpha = .7f)
    val artwork = @Composable {
        Box(if (list) Modifier.width(62.dp) else Modifier.fillMaxWidth()) {
            BookCover(book, cover, Modifier.fillMaxWidth().aspectRatio(.70f))
            if (book.id.equals("0E7B7B49-9652-4E82-BA2E-84F58CC90D46", true)) {
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                Text("DEMO", color = Color.White, fontSize = (9f / scale).sp, lineHeight = (11f / scale).sp,
                    fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(5.dp)
                        .background(Color.Black.copy(alpha = .55f), CircleShape).padding(horizontal = 5.dp, vertical = 3.dp))
            }
            if (book.isBookmarked) {
                Box(Modifier.align(if (list) Alignment.BottomEnd else Alignment.TopEnd).padding(4.dp)
                    .background(Color.Black.copy(alpha = .52f), CircleShape).padding(5.dp)
                    .semantics { contentDescription = "Favorite" }) { Mark(Glyph.HEART, Color.White, 13.dp, true) }
            }
        }
    }
    val info = @Composable {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(book.title, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Serif,
                fontSize = if (list) 17.sp else 15.sp, lineHeight = if (list) 21.sp else 18.sp,
                maxLines = if (list) 3 else 2, overflow = TextOverflow.Ellipsis)
            Text(author ?: book.format.uppercase(), color = muted, fontSize = if (list) 14.sp else 12.sp,
                lineHeight = if (list) 18.sp else 16.sp, maxLines = if (list) 2 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = if (list) 0.dp else 28.dp))
            if (progress != null && book.progress > 0) {
                Row(Modifier.padding(top = 3.dp, end = if (list) 0.dp else 28.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) { ProgressLine(progress, MaterialTheme.colorScheme.primary) }
                    if (list) Text(readingPercentage(progress), style = MaterialTheme.typography.labelSmall, color = muted)
                }
            }
        }
    }
    val open = Modifier.combinedClickable(role = Role.Button, onClick = onOpen,
        onLongClickLabel = "Book actions", onLongClick = onLongClick).semantics {
        contentDescription = "Open ${book.title}"
        if (progress != null) stateDescription = readingPercentage(progress)
        customActions = listOf(CustomAccessibilityAction(if (book.isBookmarked) "Remove favorite" else "Add favorite") {
            onFavorite()
            true
        })
    }
    Box(Modifier.fillMaxWidth()) {
        if (list) {
            Row(Modifier.fillMaxWidth().then(open).padding(end = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(15.dp)) { artwork(); Box(Modifier.weight(1f)) { info() } }
        } else {
            Column(Modifier.fillMaxWidth().then(open), verticalArrangement = Arrangement.spacedBy(8.dp)) { artwork(); info() }
        }
        Box(Modifier.align(if (list) Alignment.CenterEnd else Alignment.BottomEnd)
            .then(if (list) Modifier else Modifier.offset(8.dp, 8.dp))) { menu() }
    }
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
    val image = cover(book)
    val shape = RoundedCornerShape(6.dp)
    BoxWithConstraints(modifier.shadow(5.dp, shape).clip(shape), contentAlignment = Alignment.Center) {
        val compact = maxWidth < 75.dp
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant),
                contentScale = ContentScale.Fit)
        } else {
            val pair = coverColors[book.id.uppercase().sumOf { it.code } % coverColors.size]
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(pair.first, pair.second)))
                .padding(if (compact) 5.dp else 9.dp)
                .border(1.dp, Color.White.copy(alpha = .38f), RoundedCornerShape(2.dp)))
            if (compact) Mark(Glyph.COVER, Color.White, 16.dp)
            else Column(Modifier.fillMaxSize().padding(horizontal = 13.dp, vertical = 15.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
                Text(book.format.uppercase(), fontWeight = FontWeight.Bold, fontSize = 9.sp, lineHeight = 12.sp,
                    color = Color.White, letterSpacing = 1.6.sp, maxLines = 1)
                val size = (this@BoxWithConstraints.maxWidth.value * .15f).coerceIn(13f, 24f)
                Text(book.title, fontFamily = FontFamily.Serif, color = Color.White, fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis,
                    fontSize = size.sp, lineHeight = (size * 1.14f).sp)
                Mark(Glyph.COVER, Color.White, 13.dp)
            }
        }
        Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(if (compact) 4.dp else 7.dp)
            .background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = .16f),
                Color.White.copy(alpha = .14f), Color.Black.copy(alpha = .07f), Color.Transparent))))
    }
}

@Composable
internal fun EmptySelection(filter: ShelfFilter, query: String, showAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val searching = query.isNotBlank()
        Mark(if (searching) Glyph.SEARCH else if (filter == ShelfFilter.FAVORITES) Glyph.HEART else Glyph.BOOK,
            MaterialTheme.colorScheme.primary, 36.dp)
        Text(when {
            searching -> "No matching books"
            filter == ShelfFilter.FAVORITES -> "No favorites yet"
            filter == ShelfFilter.READING -> "Nothing in progress"
            else -> "No finished books yet"
        }, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 22.sp, textAlign = TextAlign.Center)
        Text(when {
            searching -> "Try a different title or author."
            filter == ShelfFilter.FAVORITES -> "Use a book’s menu to add it to Favorites."
            filter == ShelfFilter.READING -> "Open a book to start reading."
            else -> "Read to the end or mark a book as finished."
        }, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(showAll) { Text("Show all books") }
    }
}

@Composable
internal fun EmptyShelf(onImport: () -> Unit) {
    Column(Modifier.widthIn(max = 650.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth().height(215.dp).clip(RoundedCornerShape(30.dp))
            .background(Brush.linearGradient(listOf(Color(0xffe8c79e), Color(0xffc2976b))))) {
            Box(Modifier.align(Alignment.TopStart).padding(24.dp)) { Mark(Glyph.ASK, Color.White, 26.dp) }
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 32.dp, bottom = 22.dp),
                verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                listOf(Triple(126, -8f, 0xff63594f), Triple(153, 2f, 0xffb0573d), Triple(112, 8f, 0xff426661)).forEach { (h, angle, color) ->
                    Box(Modifier.width(62.dp).height(h.dp).rotate(angle).shadow(9.dp, RoundedCornerShape(6.dp))
                        .background(Color(color)).padding(8.dp).border(1.dp, Color.White.copy(alpha = .42f)))
                }
            }
            Button(onImport, Modifier.align(Alignment.BottomStart).padding(18.dp)) {
                Mark(Glyph.ADD, size = 16.dp); Spacer(Modifier.width(7.dp)); Text("Import a book")
            }
        }
        Text("A home for every book.", fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 28.sp, lineHeight = 34.sp)
        Text("Read offline on this device. Your original files stay where they are.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
