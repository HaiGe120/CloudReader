package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.horizontalScroll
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

@Composable
fun AssistantContent(chats: List<ChatRecord>, active: ChatRecord?, draft: String, busy: Boolean,
    includeContext: Boolean, contextPreview: String?, error: String?, profileLabel: String,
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
        if (contextPreview != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(includeContext, onCheckedChange = onConsent, enabled = !busy)
                Column(Modifier.weight(1f)) {
                    Text("Include book details and excerpts")
                    Text("Selection and nearby text can each use up to 18,000 characters. Included excerpts are saved and synced with this chat.", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (includeContext && !keyboardVisible) Text(contextPreview.take(240), style = MaterialTheme.typography.bodySmall,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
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
