package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.haige120.cloudreader.core.reader.BookMatch
import io.github.haige120.cloudreader.core.reader.BookSearchIndex
import io.github.haige120.cloudreader.core.reader.ReadingPoint
import io.github.haige120.cloudreader.core.reader.SearchResults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One origin across result changes and new queries. Closing keeps the visited place. */
class FindInBookState(
    val index: BookSearchIndex,
    private val capture: () -> ReadingPoint,
    private val visit: (BookMatch) -> Unit,
    private val restore: (ReadingPoint) -> Unit,
    private val clear: () -> Unit = {},
) {
    var showing by mutableStateOf(false)
    var query by mutableStateOf("")
    var selected by mutableIntStateOf(-1)
        private set
    var results by mutableStateOf(SearchResults())
        private set
    private var origin: ReadingPoint? = null
    val active get() = selected in results.matches.indices
    fun open() { showing = true }
    fun select(index: Int, list: SearchResults = results) {
        if (index !in list.matches.indices) return
        if (origin == null) origin = capture()
        results = list
        selected = index
        showing = false
        visit(list.matches[index])
    }
    fun back() {
        val saved = origin ?: return
        dismiss()
        restore(saved)
    }
    fun dismiss() {
        showing = false
        selected = -1
        origin = null
        results = SearchResults()
        clear()
    }
}

@Composable
fun FindInBookDialog(state: FindInBookState) {
    if (!state.showing) return
    val query = state.query
    var limit by remember(query) { mutableIntStateOf(100) }
    var results by remember(query) { mutableStateOf<SearchResults?>(null) }
    var failed by remember(query) { mutableStateOf(false) }
    var searching by remember(query, limit) { mutableStateOf(true) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(query, limit) {
        if (query.isBlank()) return@LaunchedEffect
        delay(180)
        try {
            results = withContext(Dispatchers.IO) { state.index.search(query, limit) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally { searching = false }
    }
    AlertDialog(
        onDismissRequest = { state.showing = false },
        title = { Text("Find in Book") },
        confirmButton = { TextButton(onClick = { state.showing = false }) { Text("Close") } },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 510.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = query, onValueChange = { state.query = it.take(512) },
                    singleLine = true, label = { Text("Find words or a phrase") },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus))
                val found = results
                when {
                    query.isBlank() -> Text("Search the text of this book.")
                    failed -> Text("This book could not be searched.")
                    found == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    else -> {
                        val count = found.matches.size
                        val label = when {
                            !found.hasText && found.skippedSections == 0 -> "This book has no searchable text."
                            count == 0 -> "No matches"
                            found.hasMore -> "First $count matches"
                            count == 1 -> "1 match"
                            else -> "$count matches"
                        }
                        Text(label, style = MaterialTheme.typography.labelLarge)
                        if (found.skippedSections > 0) Text("Some sections could not be read.",
                            style = MaterialTheme.typography.bodySmall)
                        key(query) {
                            LazyColumn(Modifier.weight(1f, fill = false)) {
                                itemsIndexed(found.matches) { index, hit ->
                                    Column(Modifier.fillMaxWidth().clickable { state.select(index, found) }
                                        .padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(hit.sectionTitle, color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                                        Text(buildAnnotatedString {
                                            append(hit.before)
                                            withStyle(SpanStyle(fontWeight = FontWeight.Bold,
                                                background = MaterialTheme.colorScheme.tertiaryContainer,
                                                color = MaterialTheme.colorScheme.onTertiaryContainer)) { append(hit.match) }
                                            append(hit.after)
                                        }, style = MaterialTheme.typography.bodyMedium)
                                    }
                                    HorizontalDivider()
                                }
                                if (found.hasMore) item {
                                    TextButton(onClick = { limit += 100 }, enabled = !searching) {
                                        Text(if (searching) "Searching…" else "Show more results")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
fun MatchBar(state: FindInBookState) {
    if (!state.active) return
    val index = state.selected
    val total = state.results.matches.size
    Surface(Modifier.fillMaxWidth(), tonalElevation = 3.dp, shadowElevation = 2.dp) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            TextButton(onClick = state::back, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Back") }
            IconButton(onClick = { state.select(index - 1) }, enabled = index > 0,
                modifier = Modifier.semantics { contentDescription = "Previous match" }) { Text("‹", style = MaterialTheme.typography.headlineMedium) }
            TextButton(onClick = state::open, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 2.dp)) {
                Text((index + 1).toString() + " of " + total + if (state.results.hasMore) "+" else "", maxLines = 1)
            }
            IconButton(onClick = { state.select(index + 1) }, enabled = index + 1 < total,
                modifier = Modifier.semantics { contentDescription = "Next match" }) { Text("›", style = MaterialTheme.typography.headlineMedium) }
            IconButton(onClick = state::dismiss, modifier = Modifier.semantics { contentDescription = "Close matches" }) {
                Text("×", style = MaterialTheme.typography.headlineSmall)
            }
        }
    }
}
