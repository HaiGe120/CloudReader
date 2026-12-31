package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.haige120.cloudreader.core.application.*
import kotlin.math.roundToInt

private val accent: Color
    @Composable get() = if (MaterialTheme.colorScheme.surface.luminance() < .179f) Color(0xFF9ED6BF) else Color(0xFF2E6352)

private fun fraction(value: Double) = value.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.0
/** Match the library and iOS. A partially read last page must not display 100%. */
fun readingPercentage(progress: Double) = "${(fraction(progress) * 100).toInt()}%"

private enum class Symbol { BACK, NEXT, HIDE, ASK, FIND, BOOKMARK, SAVED }

@Composable
private fun ReaderButton(symbol: Symbol, label: String, click: () -> Unit, enabled: Boolean = true) {
    val tint = MaterialTheme.colorScheme.onSurface
    IconButton(onClick = click, enabled = enabled, modifier = Modifier.size(44.dp).semantics { contentDescription = label }) {
        Canvas(Modifier.size(23.dp)) {
            val color = tint.copy(alpha = if (enabled) 1f else .32f)
            val stroke = Stroke(2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            withTransform({ scale(size.width / 24, size.height / 24, Offset.Zero) }) {
                when (symbol) {
                    Symbol.BACK, Symbol.NEXT, Symbol.HIDE -> {
                        val chevron = Path().apply { moveTo(15.5f, 4.5f); lineTo(8f, 12f); lineTo(15.5f, 19.5f) }
                        val angle = when (symbol) { Symbol.NEXT -> 180f; Symbol.HIDE -> -90f; else -> 0f }
                        withTransform({ rotate(angle, Offset(12f, 12f)) }) { drawPath(chevron, color, style = stroke) }
                    }
                    Symbol.FIND -> {
                        drawCircle(color, 7f, Offset(10f, 10f), style = stroke)
                        drawLine(color, Offset(15f, 15f), Offset(21f, 21f), 2f, StrokeCap.Round)
                    }
                    Symbol.ASK -> {
                        fun sparkle(cx: Float, cy: Float, r: Float) {
                            val path = Path().apply {
                                moveTo(cx, cy-r)
                                quadraticTo(cx+r*.13f, cy-r*.13f, cx+r, cy)
                                quadraticTo(cx+r*.13f, cy+r*.13f, cx, cy+r)
                                quadraticTo(cx-r*.13f, cy+r*.13f, cx-r, cy)
                                quadraticTo(cx-r*.13f, cy-r*.13f, cx, cy-r)
                                close()
                            }
                            drawPath(path, color)
                        }
                        sparkle(10f, 14f, 9.5f)
                        sparkle(19f, 5f, 5f)
                        sparkle(4f, 4f, 2.8f)
                    }
                    Symbol.BOOKMARK, Symbol.SAVED -> {
                        val path = Path().apply {
                            moveTo(5.5f, 21f); lineTo(5.5f, 5f); quadraticTo(5.5f, 3f, 7.5f, 3f)
                            lineTo(16.5f, 3f); quadraticTo(18.5f, 3f, 18.5f, 5f)
                            lineTo(18.5f, 21f); lineTo(12f, 16.5f); close()
                        }
                        if (symbol == Symbol.SAVED) drawPath(path, color)
                        drawPath(path, color, style = stroke)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadingPanel(max: Int, radius: Int, header: Boolean = false, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val backing = if (header) Modifier.background(Brush.verticalGradient(listOf(
        colors.surface, colors.surface.copy(alpha = .92f), colors.surface.copy(alpha = 0f)
    ))) else Modifier
    Box(Modifier.fillMaxWidth().then(backing).padding(horizontal = 12.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.widthIn(max = max.dp).fillMaxWidth(), shape = RoundedCornerShape(radius.dp),
            color = colors.surface, contentColor = colors.onSurface,
            border = BorderStroke(1.dp, colors.onSurface.copy(alpha = .12f)), shadowElevation = 3.dp,
            content = content
        )
    }
}

@Composable
fun ReaderHeader(
    title: String, isFavorite: Boolean, onClose: () -> Unit, onAsk: () -> Unit, onFavorite: (() -> Unit)?,
    onAppearance: () -> Unit, onHide: () -> Unit, onTranslate: (() -> Unit)? = null, onFind: (() -> Unit)? = null,
) {
    ReadingPanel(680, 30, header = true) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            ReaderButton(Symbol.BACK, "Close book", onClose)
            Text(title, Modifier.weight(1f).semantics { heading() }, fontFamily = FontFamily.Serif,
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            onFind?.let { ReaderButton(Symbol.FIND, "Find in Book", it) }
            ReaderButton(Symbol.ASK, "Ask AI about this book", onAsk)
            onTranslate?.let {
                IconButton(onClick = it, modifier = Modifier.size(44.dp).semantics { contentDescription = "Translate selected word" }) {
                    Text("A↔", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
            onFavorite?.let {
                ReaderButton(if (isFavorite) Symbol.SAVED else Symbol.BOOKMARK,
                    if (isFavorite) "Remove from favorites" else "Add to favorites", it)
            }
            IconButton(onClick = onAppearance, modifier = Modifier.size(44.dp).semantics { contentDescription = "Reading appearance" }) {
                Text("Aa", fontFamily = FontFamily.Serif, fontSize = 19.sp, fontWeight = FontWeight.Medium)
            }
            ReaderButton(Symbol.HIDE, "Hide reading controls", onHide)
        }
    }
}

/** The host always reserves 24 dp. Revealing the overlay must not repaginate the book. */
@Composable
fun CompactReadingProgress(progress: Double, onShow: () -> Unit) {
    val value = fraction(progress)
    val ink = MaterialTheme.colorScheme.onSurface
    val tint = accent
    Box(Modifier.fillMaxWidth().height(24.dp).clickable(role = Role.Button, onClick = onShow)
        .semantics { contentDescription = "Show reading controls"; stateDescription = readingPercentage(value) },
        contentAlignment = Alignment.Center) {
        Row(Modifier.padding(horizontal = 22.dp).widthIn(max = 360.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.weight(1f).height(4.dp)) {
                val y = size.height / 2
                drawLine(ink.copy(alpha = .16f), Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
                if (value > 0) drawLine(tint, Offset(0f, y), Offset(size.width * value.toFloat(), y), size.height, StrokeCap.Round)
            }
            Text(readingPercentage(value), color = ink, fontSize = 11.sp, lineHeight = 13.sp, maxLines = 1,
                fontFamily = FontFamily.Monospace)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderNavigation(
    progress: Double, status: String, onPrevious: () -> Unit, onNext: () -> Unit, onSeek: (Double) -> Unit,
    canPrevious: Boolean = true, canNext: Boolean = true, extra: (@Composable RowScope.() -> Unit)? = null,
) {
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    val value = scrubbing ?: fraction(progress).toFloat()
    val tint = accent
    ReadingPanel(580, 26) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
            if (extra != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center, content = extra)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ReaderButton(Symbol.BACK, "Previous page", onPrevious, canPrevious)
                Text(if (scrubbing == null && status.isNotBlank()) status else readingPercentage(scrubbing?.toDouble() ?: progress),
                    Modifier.widthIn(max = 115.dp).padding(end = 8.dp), style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Slider(value = value, onValueChange = { scrubbing = it },
                    onValueChangeFinished = { scrubbing?.let { onSeek(it.toDouble()) }; scrubbing = null },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Reading progress" },
                    thumb = {
                        Surface(modifier = Modifier.size(width = 30.dp, height = 22.dp), shape = RoundedCornerShape(50),
                            color = Color.White, border = BorderStroke(1.dp, Color.Black.copy(alpha = .08f)), shadowElevation = 3.dp) {}
                    },
                    track = {
                        val inactive = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f)
                        Canvas(Modifier.fillMaxWidth().height(5.dp)) {
                            val y = size.height / 2
                            drawLine(inactive, Offset(0f, y), Offset(size.width, y), size.height, StrokeCap.Round)
                            if (value > 0) drawLine(tint, Offset(0f, y), Offset(size.width * value, y), size.height, StrokeCap.Round)
                        }
                    })
                ReaderButton(Symbol.NEXT, "Next page", onNext, canNext)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ReadingOptions(label: String, choices: List<T>, selected: T, title: (T) -> String, onChoose: (T) -> Unit) {
    Text(label, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        choices.forEach { choice ->
            FilterChip(selected = choice == selected, onClick = { onChoose(choice) },
                label = { Text(title(choice)) }, shape = RoundedCornerShape(50))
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
            ReadingOptions("Page layout", ReaderLayout.entries, value.layout, { layout ->
                when (layout) {
                    ReaderLayout.SCROLL -> "Scrolling"
                    ReaderLayout.PAGE -> "One page"
                    ReaderLayout.SPREAD -> "Two pages"
                }
            }) { onChange(value.copy(layout = it)) }
            if (value.layout == ReaderLayout.SPREAD) {
                Text("Two pages appear on wide screens. Narrow screens show one page.", style = MaterialTheme.typography.bodySmall)
            }
            ReadingOptions("Page color", listOf("System", "Light", "Sepia", "Dark", "Custom"),
                value.theme, { it }) { onChange(value.copy(theme = it)) }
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
            if (showTypography) {
                ReadingOptions("Typography", listOf("Serif", "Sans", "Mono"), value.family, { it }) {
                    onChange(value.copy(family = it))
                }
                Text("Text size · ${value.fontSize} pt", style = MaterialTheme.typography.titleSmall)
                Slider(value.fontSize.toFloat(), { onChange(value.copy(fontSize = it.roundToInt()).validated()) },
                    valueRange = 14f..38f, modifier = Modifier.semantics { contentDescription = "Text size" })
            }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } })
}
