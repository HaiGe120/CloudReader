package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import kotlin.math.roundToInt

private typealias EditAppearance = (ReadingAppearance.() -> ReadingAppearance) -> Unit

/** An overlay over the existing viewport. Neither expanding the controls nor closing them changes pagination. */
@Composable
fun AppearancePanel(
    initial: ReadingAppearance,
    onChange: (before: ReadingAppearance, next: ReadingAppearance) -> Unit,
    showTypography: Boolean = true,
    pdf: Boolean = false,
    paper: Color = MaterialTheme.colorScheme.surface,
    onDismiss: () -> Unit,
) {
    // A slider and a preset can both fire before the native host has recomposed or saved its first change.
    var value by remember { mutableStateOf(initial.validated()) }
    val edit: EditAppearance = { transform ->
        val before = value
        val next = before.transform().validated()
        if (next != before) {
            value = next
            onChange(before, next)
        }
    }
    var expanded by remember { mutableStateOf(false) }
    val scheme = cloudReaderColorScheme(paper.luminance() < .179f)
    MaterialTheme(colorScheme = scheme) {
        Box(Modifier.fillMaxSize().semantics { paneTitle = "Reading appearance" }) {
            Box(Modifier.matchParentSize().clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClickLabel = "Dismiss appearance", onClick = onDismiss,
            ))
            BoxWithConstraints(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Brush.verticalGradient(0f to paper.copy(alpha = 0f), .24f to paper.copy(alpha = .82f),
                        1f to paper.copy(alpha = .97f))),
                contentAlignment = Alignment.BottomCenter,
            ) {
                val large = LocalDensity.current.fontScale > 1.25f || maxWidth < 354.dp
                val gap = if (maxWidth < 340.dp) 5.dp else 10.dp
                val scroll = rememberScrollState()
                LaunchedEffect(expanded) { scroll.scrollTo(0) }
                Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().verticalScroll(scroll)
                    .padding(start = gap, end = gap, top = 36.dp, bottom = gap),
                    verticalArrangement = Arrangement.spacedBy(gap)) {
                    if (expanded) {
                        ExtraOptions(value, edit, showTypography, pdf, large)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Glass(Modifier.weight(1f)) {
                            Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (showTypography && large) FontMenu(value, edit)
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    if (showTypography && !large) FontMenu(value, edit)
                                    Spacer(Modifier.weight(1f))
                                    Row(Modifier.selectableGroup()) {
                                        Preset("Light", Color(0xFFFBFAF7), Color(0xFF212121), value, edit)
                                        Preset("Sepia", Color(0xFFF4ECDB), Color(0xFF403326), value, edit)
                                        Preset("Dark", Color(0xFF131416), Color(0xFFE0DED6), value, edit)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    ActionIcon(if (expanded) "Hide more options" else "More appearance options",
                                        if (expanded) Glyph.DOWN else Glyph.MORE, { expanded = !expanded })
                                }
                            }
                        }
                        if (!showTypography) DoneButton(onDismiss)
                    }
                    if (showTypography) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap)) {
                            Glass(Modifier.weight(1f)) { SizeControls(value, edit, large) }
                            DoneButton(onDismiss)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DoneButton(onDismiss: () -> Unit) {
    FilledIconButton(onClick = onDismiss, modifier = Modifier.size(54.dp).semantics { contentDescription = "Done" }) {
        Mark(Glyph.CHECK, size = 25.dp)
    }
}

private fun font(name: String) = when (name) {
    "Sans" -> FontFamily.SansSerif
    "Mono" -> FontFamily.Monospace
    else -> FontFamily.Serif
}

@Composable
private fun FontMenu(value: ReadingAppearance, edit: EditAppearance) {
    OptionMenu("Font", value.family, listOf("Serif", "Sans", "Mono"), sampleFont = true) {
        edit { copy(family = it) }
    }
}

@Composable
private fun OptionMenu(label: String, choice: String, options: List<String>, sampleFont: Boolean = false,
    onChoose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 8.dp),
            modifier = Modifier.semantics { contentDescription = label; stateDescription = choice }) {
            if (sampleFont) Mark(Glyph.UP_DOWN, size = 16.dp)
            Text(choice, fontFamily = if (sampleFont) font(choice) else FontFamily.Default,
                fontSize = if (sampleFont) 17.sp else 15.sp)
            if (!sampleFont) Mark(Glyph.DOWN, size = 15.dp)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = {
                    Text(option, fontFamily = if (sampleFont) font(option) else FontFamily.Default)
                }, trailingIcon = { if (choice == option) Mark(Glyph.CHECK, size = 18.dp) },
                    modifier = Modifier.semantics { selected = choice == option },
                    onClick = { open = false; if (option != choice) onChoose(option) })
            }
        }
    }
}

@Composable
private fun Preset(label: String, paper: Color, ink: Color, value: ReadingAppearance, edit: EditAppearance) {
    val active = value.theme == label
    Box(Modifier.size(48.dp).clip(CircleShape)
        .selectable(active, role = Role.RadioButton, onClick = { edit { copy(theme = label) } })
        .semantics { contentDescription = label }.padding(2.dp)
        .then(if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
        .padding(4.dp).background(paper, CircleShape).border(1.dp, LocalContentColor.current.copy(.15f), CircleShape),
        contentAlignment = Alignment.Center) {
        Text("Aa", color = ink, fontSize = (16f / LocalDensity.current.fontScale.coerceAtLeast(1f)).sp,
            fontWeight = FontWeight.Medium, fontFamily = FontFamily.Serif, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun SizeControls(value: ReadingAppearance, edit: EditAppearance, large: Boolean) {
    val size = value.fontSize
    Row(Modifier.fillMaxWidth().padding(start = 3.dp, end = if (large) 3.dp else 14.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton({ edit { copy(fontSize = fontSize - 1) } }, enabled = size > 14, modifier = Modifier.semantics { contentDescription = "Decrease text size" }) {
            Text("A", fontSize = 16.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
        }
        ReadingSlider(size.toFloat(), { points -> edit { copy(fontSize = points.roundToInt()) } }, range = 14f..38f, steps = 23,
            modifier = Modifier.weight(1f).semantics { contentDescription = "Text size"; stateDescription = "$size points" })
        IconButton({ edit { copy(fontSize = fontSize + 1) } }, enabled = size < 38, modifier = Modifier.semantics { contentDescription = "Increase text size" }) {
            Text("A", fontSize = 25.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Medium)
        }
        if (!large) Text("$size pt", fontSize = 13.sp, maxLines = 1, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun ExtraOptions(
    value: ReadingAppearance, edit: EditAppearance, typography: Boolean, pdf: Boolean, large: Boolean,
) {
    val layouts = ReaderLayout.entries.associateWith {
        when (it) {
            ReaderLayout.SCROLL -> if (pdf) "Continuous" else "Scrolling"
            ReaderLayout.PAGE -> "One page"
            ReaderLayout.SPREAD -> "Two pages"
        }
    }
    Glass(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (large) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Page layout")
                    OptionMenu("Page layout", layouts.getValue(value.layout), layouts.values.toList()) { label ->
                        edit { copy(layout = layouts.entries.first { it.value == label }.key) }
                    }
                }
            } else {
                Segments(ReaderLayout.entries, value.layout, { layouts.getValue(it) },
                    { edit { copy(layout = it) } }, Modifier.fillMaxWidth(), small = true)
            }
            if (value.layout == ReaderLayout.SPREAD) Text(
                "Two pages appear side by side when the screen is wide enough.", style = MaterialTheme.typography.bodySmall)
            val reset: @Composable () -> Unit = {
                TextButton(onClick = {
                    edit {
                        val next = copy(layout = ReaderLayout.SCROLL, theme = "System")
                        if (typography) next.copy(family = "Serif", fontSize = 20) else next
                    }
                }) { Text("Reset appearance") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Theme", style = MaterialTheme.typography.bodyMedium)
                OptionMenu("Theme", value.theme, listOf("System", "Light", "Sepia", "Dark", "Custom")) {
                    edit { copy(theme = it) }
                }
                if (!large) {
                    Spacer(Modifier.weight(1f))
                    reset()
                }
            }
            if (large) reset()
            if (value.theme == "Custom") {
                ColorField("Paper", value.customBackground, listOf("#F8F4EB", "#FFFEF8", "#E6E8D8", "#F2DEC2", "#232322")) {
                    edit { copy(customBackground = it) }
                }
                ColorField("Text", value.customForeground, listOf("#292621", "#3C332A", "#1D3A2A", "#F2EFE8", "#FFFFFF")) {
                    edit { copy(customForeground = it) }
                }
            }
        }
    }
}

private val hexColor = Regex("#[0-9a-fA-F]{6}")

@Composable
private fun ColorField(label: String, value: String, swatches: List<String>, onChange: (String) -> Unit) {
    var input by remember(value) { mutableStateOf(value) }
    val valid = hexColor.matches(input)
    var editing by remember { mutableStateOf(false) }
    val current = Color(0xFF000000 or (value.removePrefix("#").toLongOrNull(16) ?: 0L))
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ editing = !editing }, modifier = Modifier.semantics {
            contentDescription = "$label color"; stateDescription = value
        }) {
            Text(label)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(width = 42.dp, height = 24.dp).clip(CircleShape).background(current)
                .border(1.dp, LocalContentColor.current.copy(.35f), CircleShape))
            Mark(if (editing) Glyph.DOWN else Glyph.UP_DOWN, size = 15.dp)
        }
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
    if (editing) {
        Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
            swatches.forEach { color ->
                Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = "$label $color" }
                    .selectable(value.equals(color, ignoreCase = true), role = Role.RadioButton) { input = color; onChange(color) }
                    .padding(7.dp).background(Color(0xFF000000 or color.drop(1).toLong(16)), CircleShape)
                    .border(1.dp, LocalContentColor.current.copy(.35f), CircleShape), contentAlignment = Alignment.Center) {
                    if (value.equals(color, ignoreCase = true)) Mark(Glyph.CHECK, if (current.luminance() < .179f) Color.White else Color.Black)
                }
            }
        }
        OutlinedTextField(input, {
            input = it.trim()
            if (hexColor.matches(input)) onChange(input)
        }, singleLine = true, isError = !valid, label = { Text("$label (#RRGGBB)") }, modifier = Modifier.fillMaxWidth())
    }
}
