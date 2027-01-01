package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
                            moveTo(12f, 21f)
                            lineTo(3.5f, 12f)
                            cubicTo(-1f, 6f, 6f, 0f, 12f, 6f)
                            cubicTo(18f, 0f, 25f, 6f, 20.5f, 12f)
                            close()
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
fun CompactReadingProgress(progress: Double, readingTime: ReadingTimer.Session? = null, onShow: () -> Unit) {
    val value = fraction(progress)
    val ink = MaterialTheme.colorScheme.onSurface
    val tint = accent
    Box(Modifier.fillMaxWidth().height(24.dp).clickable(role = Role.Button, onClick = onShow)
        .semantics { contentDescription = "Show reading controls"; stateDescription = readingPercentage(value) },
        contentAlignment = Alignment.Center) {
        Row(Modifier.padding(horizontal = 22.dp).widthIn(max = 360.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (readingTime != null) ReadingTimeLabel(readingTime, ink)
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

@Composable
private fun ReadingTimeLabel(session: ReadingTimer.Session, ink: Color) {
    val label by produceState(ReadingTimer.formatted(session.elapsed()), session) {
        while (true) {
            val elapsed = session.elapsed()
            value = ReadingTimer.formatted(elapsed)
            kotlinx.coroutines.delay(1000 - elapsed % 1000)
        }
    }
    Row(Modifier.clearAndSetSemantics {
        contentDescription = "Reading time"
        stateDescription = label
    }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.size(12.dp)) {
            val stroke = 1.2.dp.toPx()
            drawCircle(ink, size.width / 2 - stroke / 2, style = Stroke(stroke))
            drawLine(ink, center, center.copy(y = size.height * .23f), stroke, StrokeCap.Round)
            drawLine(ink, center, Offset(size.width * .69f, size.height * .62f), stroke, StrokeCap.Round)
        }
        Text(label, color = ink, fontSize = 11.sp, lineHeight = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}

@Composable
fun ReaderNavigation(
    progress: Double, status: String, onPrevious: () -> Unit, onNext: () -> Unit, onSeek: (Double) -> Unit,
    canPrevious: Boolean = true, canNext: Boolean = true, extra: (@Composable RowScope.() -> Unit)? = null,
) {
    var scrubbing by remember { mutableStateOf<Float?>(null) }
    val value = scrubbing ?: fraction(progress).toFloat()
    ReadingPanel(580, 26) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
            if (extra != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center, content = extra)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                ReaderButton(Symbol.BACK, "Previous page", onPrevious, canPrevious)
                Text(if (scrubbing == null && status.isNotBlank()) status else readingPercentage(scrubbing?.toDouble() ?: progress),
                    Modifier.widthIn(max = 115.dp).padding(end = 8.dp), style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ReadingSlider(value, { scrubbing = it }, Modifier.weight(1f).semantics { contentDescription = "Reading progress" },
                    onFinish = { scrubbing?.let { onSeek(it.toDouble()) }; scrubbing = null })
                ReaderButton(Symbol.NEXT, "Next page", onNext, canNext)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReadingSlider(
    value: Float, onChange: (Float) -> Unit, modifier: Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0, onFinish: (() -> Unit)? = null,
) {
    val tint = accent
    val fraction = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps,
        onValueChangeFinished = onFinish, modifier = modifier,
        thumb = {
            Surface(modifier = Modifier.size(width = if (steps > 0) 24.dp else 30.dp, height = 22.dp),
                shape = RoundedCornerShape(50), color = Color.White,
                border = BorderStroke(1.dp, Color.Black.copy(alpha = .08f)), shadowElevation = 3.dp) {}
        },
        track = {
            val inactive = MaterialTheme.colorScheme.onSurface.copy(alpha = .14f)
            Canvas(Modifier.fillMaxWidth().height(if (steps > 0) 16.dp else 5.dp)) {
                val y = size.height / 2
                val thickness = 5.dp.toPx()
                drawLine(inactive, Offset(0f, y), Offset(size.width, y), thickness, StrokeCap.Round)
                if (fraction > 0) drawLine(tint, Offset(0f, y), Offset(size.width * fraction, y), thickness, StrokeCap.Round)
                if (steps > 0) {
                    val spacing = size.width / (steps + 1)
                    val stride = if (spacing < 8.dp.toPx()) 2 else 1
                    for (tick in stride..steps step stride) drawCircle(inactive, 1.dp.toPx(), Offset(tick * spacing, y + 7.dp.toPx()))
                }
            }
        })
}

@Composable
fun RowScope.ChapterControls(chapter: Int, count: Int, title: String, open: (Int) -> Unit, showChapters: () -> Unit) {
    IconButton(onClick = { open(chapter - 1) }, enabled = chapter > 0,
        modifier = Modifier.semantics { contentDescription = "Previous chapter" }) { Text("«") }
    TextButton(onClick = showChapters, modifier = Modifier.weight(1f).semantics { contentDescription = "Contents" }) {
        Text("${chapter + 1}/$count · $title", maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurface)
    }
    IconButton(onClick = { open(chapter + 1) }, enabled = chapter + 1 < count,
        modifier = Modifier.semantics { contentDescription = "Next chapter" }) { Text("»") }
}
