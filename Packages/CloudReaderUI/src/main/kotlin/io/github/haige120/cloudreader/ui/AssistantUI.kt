package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.text.style.TextOverflow
import io.github.haige120.cloudreader.core.application.conversationsFor
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haige120.cloudreader.core.model.ChatRecord

/** Render exactly the current source, even if a previous chat has a different passage. */
data class BookContextPreview(
    val title: String?,
    val description: String?,
    val selected: String?,
    val nearby: String?,
) {
    val available get() = listOf(title, description, selected, nearby).any { !it.isNullOrBlank() }
}

@Composable
private fun BookContextConsent(
    preview: BookContextPreview, included: Boolean, busy: Boolean, compact: Boolean, onConsent: (Boolean) -> Unit,
) {
    var review by remember(preview, included) { mutableStateOf(false) }
    val selection = preview.selected?.takeIf(String::isNotBlank)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Checkbox(included, onCheckedChange = onConsent, enabled = !busy)
        Column(Modifier.weight(1f)) {
            Text(if (selection != null) "Include book details and highlighted text" else "Include book details and excerpts")
            if (!compact) Text("Included excerpts are saved and synced with this chat.",
                style = MaterialTheme.typography.labelSmall)
        }
        if (included) TextButton(onClick = { review = true }) { Text("Review") }
    }
    if (included && !compact) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            preview.title?.takeIf(String::isNotBlank)?.let {
                Text(it, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            (selection ?: preview.nearby ?: preview.description)?.takeIf(String::isNotBlank)?.let {
                Text(it.take(280).dropLastWhile(Char::isHighSurrogate), style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (included && review) AlertDialog(
        onDismissRequest = { review = false },
        title = { Text("Book context") },
        text = {
            SelectionContainer {
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Book" to preview.title, "Brief description" to preview.description,
                        "Highlighted text" to selection, "Nearby text" to preview.nearby).forEach { (label, text) ->
                        if (!text.isNullOrBlank()) {
                            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(text.take(18_000).dropLastWhile(Char::isHighSurrogate))
                        }
                    }
                    Text("Selection and nearby text can each use up to 18,000 characters.",
                        style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { review = false }) { Text("Done") } },
    )
}

@Composable
fun AssistantContent(chats: List<ChatRecord>, active: ChatRecord?, draft: String, busy: Boolean,
    includeContext: Boolean, contextPreview: BookContextPreview?, error: String?, profileLabel: String,
    onDraft: (String) -> Unit, onSelect: (String) -> Unit, onNew: () -> Unit,
    onConsent: (Boolean) -> Unit, onSend: () -> Unit, onCancel: () -> Unit, onRetry: () -> Unit,
    onDelete: () -> Unit, onShare: (() -> Unit)? = null, keyboardSend: Boolean = false,
    composerModifier: Modifier = Modifier, bookID: String? = null, onRead: (() -> Unit)? = null,
    shareLabel: String = "Share") {
    var deleting by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var allBooks by remember(bookID) { mutableStateOf(false) }
    val history = remember(chats, bookID, allBooks) { conversationsFor(chats, bookID.takeUnless { allBooks }) }
    val messages = rememberLazyListState()
    LaunchedEffect(active?.id, active?.messages?.size, busy) {
        val count = active?.messages.orEmpty().size
        if (count > 0) messages.scrollToItem(count - 1)
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Ask CloudReader", fontFamily = FontFamily.Serif, fontSize = 24.sp)
                Text(profileLabel, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            onRead?.let { TextButton(onClick = it) { Text("Read") } }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            TextButton(onClick = onNew, enabled = !busy) { Text("New") }
            TextButton(onClick = { historyOpen = true }, enabled = !busy) { Text("History (${history.size})") }
            onShare?.let { TextButton(onClick = it) { Text(shareLabel) } }
            if (active != null) TextButton(onClick = { deleting = true }) { Text("Delete") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = messages, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (active?.messages.isNullOrEmpty()) item {
                Column(Modifier.padding(vertical = 36.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("What are you reading today?", fontFamily = FontFamily.Serif, fontSize = 24.sp)
                    Text("Questions go to the AI service you configure. Saved conversations sync with your library.")
                }
            }
            items(active?.messages.orEmpty(), key = { it.id }) { message ->
                Card(colors = CardDefaults.cardColors(containerColor = if (message.role == "user") MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)) {
                    SelectionContainer {
                        val text = remember(message.text) {
                            androidx.compose.ui.text.buildAnnotatedString {
                                append(message.text)
                                val start = message.text.lastIndexOf("\n\nSources\n")
                                if (start >= 0) Regex("https?://[^\\s]+").findAll(message.text, start).forEach { link ->
                                    addLink(androidx.compose.ui.text.LinkAnnotation.Url(link.value), link.range.first, link.range.last + 1)
                                }
                            }
                        }
                        Text(text, modifier = Modifier.fillMaxWidth().padding(14.dp))
                    }
                }
            }
            if (busy) item { CircularProgressIndicator() }
        }
        val keyboardVisible = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
        if (contextPreview?.available == true) {
            BookContextConsent(contextPreview, includeContext, busy, keyboardVisible, onConsent)
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 3) }
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        if (keyboardSend && keyboardVisible) TextButton(onClick = { keyboard?.hide() }) { Text("Hide keyboard") }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(draft, onDraft, label = { Text("Ask a question") }, modifier = composerModifier.weight(1f), maxLines = 5, enabled = !busy,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction =
                    if (keyboardSend) androidx.compose.ui.text.input.ImeAction.Send else androidx.compose.ui.text.input.ImeAction.Default),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { if (draft.isNotBlank() && !busy) onSend() }))
            if (busy) TextButton(onClick = onCancel) { Text("Stop") }
            else {
                if (error != null) TextButton(onClick = onRetry) { Text("Retry") }
                Button(onClick = onSend, enabled = draft.isNotBlank()) { Text("Send") }
            }
        }
    }
    if (historyOpen) AlertDialog(onDismissRequest = { historyOpen = false }, title = { Text("Conversation history") },
        text = {
            Column {
                if (bookID != null) Row {
                    FilterChip(selected = !allBooks, onClick = { allBooks = false }, label = { Text("This book") })
                    Spacer(Modifier.width(8.dp))
                    FilterChip(selected = allBooks, onClick = { allBooks = true }, label = { Text("All chats") })
                }
                if (history.isEmpty()) Text("No saved conversations yet.")
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(history, key = { it.id }) { chat ->
                        TextButton(onClick = { historyOpen = false; onSelect(chat.id) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(chat.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                chat.bookTitle?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { historyOpen = false }) { Text("Done") } })
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete conversation?") },
        text = { Text("Its deletion will sync to your selected destinations.") },
        confirmButton = { TextButton(onClick = { deleting = false; onDelete() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } })
}
