package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class SettingsPage(val title: String) {
    GENERAL("Settings"), AI("AI settings"), STORAGE("Sync & Storage")
}

/** A surface and its text always use the same palette, including in dark mode. */
@Composable
fun SyncDestinationCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean = true,
    onSelected: (Boolean) -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val background = if (selected) colors.secondaryContainer else colors.surface
    val foreground = if (selected) colors.onSecondaryContainer else colors.onSurface
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        color = background, contentColor = foreground,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outline),
    ) {
        Column(Modifier.padding(8.dp)) {
            Row(
                Modifier.fillMaxWidth().toggleable(selected, enabled = enabled, role = Role.Checkbox, onValueChange = onSelected),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = selected, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(12.dp))
                Column(Modifier.weight(1f).padding(vertical = 8.dp, horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium)
                }
            }
            // A separate action row leaves room for long labels and larger system fonts.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

/** Readable summary first; verbose provider diagnostics remain available on demand. */
@Composable
fun ConnectionStatus(message: String, needsAttention: Boolean, onSetup: (() -> Unit)? = null) {
    var expanded by remember(message) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
        color = if (needsAttention) colors.errorContainer else colors.surfaceVariant,
        contentColor = if (needsAttention) colors.onErrorContainer else colors.onSurfaceVariant,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(message.substringBefore('\n'), style = MaterialTheme.typography.bodyMedium)
            onSetup?.let { TextButton(onClick = it, colors = ButtonDefaults.textButtonColors(contentColor = colors.onErrorContainer)) { Text("Google connection help") } }
            if (message.contains('\n')) {
                TextButton(onClick = { expanded = !expanded }, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
                    Text(if (expanded) "Hide technical details" else "Show technical details")
                }
                if (expanded) SelectionContainer { Text(message.substringAfter('\n'), style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
fun SettingsPane(page: SettingsPage, onPage: (SettingsPage) -> Unit,
    actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 760.dp).fillMaxSize().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (page != SettingsPage.GENERAL) Glass {
                    ActionIcon("Back to settings", Glyph.BACK, { onPage(SettingsPage.GENERAL) })
                }
                Text(page.title, Modifier.weight(1f).semantics { heading() }, fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold, fontSize = if (page == SettingsPage.GENERAL) 32.sp else 25.sp,
                    lineHeight = if (page == SettingsPage.GENERAL) 38.sp else 30.sp)
                actions()
            }
            key(page) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
            }
        }
    }
}

@Composable
fun SettingsGroup(label: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label != null) Text(label, Modifier.padding(start = 8.dp, top = 6.dp).semantics { heading() },
            fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
        Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = .07f))) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
fun AppAppearance(selected: String, onChange: (String) -> Unit) {
    SettingsGroup("Appearance") {
        Text("App appearance", style = MaterialTheme.typography.bodyMedium)
        Segments(listOf("System", "Light", "Dark"), selected, { it }, onChange, Modifier.fillMaxWidth())
    }
}

@Composable
fun SettingsLink(page: SettingsPage, onPage: (SettingsPage) -> Unit, summary: String? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onPage(page) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Mark(if (page == SettingsPage.AI) Glyph.ASK else Glyph.SYNC, MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(page.title, fontWeight = FontWeight.Medium)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Mark(Glyph.OPEN, MaterialTheme.colorScheme.primary, 16.dp)
    }
}

@Composable
fun LibraryInfo(version: String, openProject: () -> Unit) {
    SettingsGroup("Your library") {
        Text("Read offline without an account.")
        Text("Imported copies stay on this device. Your original files remain untouched.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SettingsGroup("About") {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(openProject, Modifier.weight(1f)) { Text("CloudReader on GitHub") }
            Text("Version $version", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun SyncSummaryCard(status: String, canSync: Boolean, busy: Boolean, onSync: () -> Unit, lastSync: String? = null) {
    SettingsGroup {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(status, fontWeight = FontWeight.SemiBold)
                if (lastSync != null) Text("Last synced $lastSync", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onSync, enabled = canSync && !busy) { Text(if (busy) "Syncing…" else "Sync now") }
        }
        Text("Connect storage, then select the same destinations on each device. You can also read offline.",
            style = MaterialTheme.typography.bodyMedium)
        Text("Sync shares books, positions, favorites, deletions and saved AI conversations, including saved book context. Reading time stays on this device.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
