package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.haige120.cloudreader.core.application.*

@Composable
fun ReaderToolbar(title: String, progress: String, onClose: () -> Unit, onPrevious: () -> Unit, onNext: () -> Unit,
    onAppearance: () -> Unit, onAsk: () -> Unit, onHide: () -> Unit, onTranslate: (() -> Unit)? = null,
    isFavorite: Boolean = false, onToggleFavorite: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.onSurface) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp)) {
            val compact = maxWidth < 800.dp
            val actions = @Composable {
                TextButton(onClick = onPrevious, contentPadding = PaddingValues(6.dp),
                    modifier = Modifier.semantics { contentDescription = "Previous page" }) { Text(if (compact) "Previous" else "‹") }
                TextButton(onClick = onNext, contentPadding = PaddingValues(6.dp),
                    modifier = Modifier.semantics { contentDescription = "Next page" }) { Text(if (compact) "Next" else "›") }
                TextButton(onClick = onAppearance, contentPadding = PaddingValues(4.dp),
                    modifier = Modifier.semantics { contentDescription = "Reading appearance" }) { Text("Aa") }
                TextButton(onClick = onAsk, contentPadding = PaddingValues(4.dp)) { Text("Ask AI") }
                onTranslate?.let { TextButton(onClick = it, contentPadding = PaddingValues(4.dp)) { Text("Translate") } }
            }
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onClose) { Text("Back") }
                    Column(Modifier.weight(1f)) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(progress, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
                    }
                    onToggleFavorite?.let {
                        IconToggleButton(checked = isFavorite, onCheckedChange = { _ -> it() },
                            modifier = Modifier.semantics { contentDescription = if (isFavorite) "Remove favorite" else "Add favorite" }) {
                            Text(if (isFavorite) "♥" else "♡", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    if (!compact) actions()
                    TextButton(onClick = onHide) { Text("Hide") }
                }
                if (compact) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.SpaceEvenly) { actions() }
            }
        }
    }
}

@Composable
fun AppearanceDialog(value: ReadingAppearance, onChange: (ReadingAppearance) -> Unit, showTypography: Boolean = true,
    onDismiss: () -> Unit) {
    var background by remember { mutableStateOf(value.customBackground) }
    var foreground by remember { mutableStateOf(value.customForeground) }
    val hex = remember { Regex("#[0-9a-fA-F]{6}") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Reading appearance") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (showTypography) {
                Text("Text size · ${value.fontSize}")
                Slider(value.fontSize.toFloat(), { onChange(value.copy(fontSize = it.toInt()).validated()) }, valueRange = 14f..38f)
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    listOf("Serif", "Sans", "Mono").forEach { family ->
                        TextButton(onClick = { onChange(value.copy(family = family)) }) { Text(if (family == value.family) "✓ $family" else family) }
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("System", "Light", "Sepia", "Dark").forEach { theme ->
                    TextButton(onClick = { onChange(value.copy(theme = theme)) }, contentPadding = PaddingValues(4.dp)) {
                        Text(if (value.theme == theme) "✓ $theme" else theme)
                    }
                }
            }
            TextButton(onClick = { onChange(value.copy(theme = "Custom")) }) { Text(if (value.theme == "Custom") "✓ Custom colors" else "Custom colors") }
            if (value.theme == "Custom") {
                OutlinedTextField(background, {
                    background = it
                    if (hex.matches(it)) onChange(value.copy(customBackground = it))
                }, singleLine = true, isError = !hex.matches(background), label = { Text("Page color (#RRGGBB)") })
                if (showTypography) OutlinedTextField(foreground, {
                    foreground = it
                    if (hex.matches(it)) onChange(value.copy(customForeground = it))
                }, singleLine = true, isError = !hex.matches(foreground), label = { Text("Text color (#RRGGBB)") })
            }
            ReaderLayout.entries.forEach { layout ->
                TextButton(onClick = { onChange(value.copy(layout = layout)) }) {
                    Text((if (value.layout == layout) "✓ " else "") + when (layout) {
                        ReaderLayout.SCROLL -> "Scrolling"
                        ReaderLayout.PAGE -> "One page"
                        ReaderLayout.SPREAD -> "Two pages on wide windows"
                    })
                }
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}
