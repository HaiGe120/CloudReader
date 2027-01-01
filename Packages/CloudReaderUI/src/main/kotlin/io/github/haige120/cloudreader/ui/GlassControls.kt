package io.github.haige120.cloudreader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Shared vector outlines keep the controls legible on systems without symbol fonts. */
internal enum class Glyph(val path: String) {
    SEARCH("M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"),
    CLOSE("M6 6L18 18M18 6L6 18"),
    ADD("M12 3V21M3 12H21"),
    SORT("M2 6H22M5.5 12H18.5M9 18H15"),
    CHECK("M4 12L9 17L20 6"),
    BACK("M15.5 4L7.5 12L15.5 20"),
    DOWN("M5 9L12 16L19 9"),
    UP_DOWN("M7 9L12 4L17 9M7 15L12 20L17 15"),
    OPEN("M5 19L19 5M7 5H19V17"),
    BOOK("M12 6Q8 3 2 5V20Q8 18 12 21Q16 18 22 20V5Q16 3 12 6V21"),
    COVER("M19 3H7Q4 3 4 6V18Q4 21 7 21H19V3ZM4 18Q4 16 7 16H19M8 3V16"),
    MORE("M5 12h.1M12 12h.1M19 12h.1"),
    ASK("M10 5C9 11 8 12 2 13C8 14 9 15 10 21C11 15 12 14 18 13C12 12 11 11 10 5Z M19 2V8 M16 5H22 M5 2V5 M3.5 3.5H6.5"),
    SETTINGS("M10 2H14L14.75 4.6L16.6 5.4L19 4.1L21.9 7L20.6 9.4L21.4 11L23 11.5V14L20.6 14.75L19.8 16.6L21 19L18.1 21.5L15.8 20.3L14.4 20.9L13.8 23H10.2L9.6 20.9L8.2 20.3L5.9 21.5L3 19L4.2 16.6L3.4 14.75L1 14V11.5L2.6 11L3.4 9.4L2.1 7L5 4.1L7.4 5.4L9.25 4.6Z M16 12.5A4 4 0 1 1 8 12.5A4 4 0 1 1 16 12.5Z"),
    SYNC("M20.5 10A9 9 0 0 0 5 6L3 9M3 4V9H8M3.5 14A9 9 0 0 0 19 18L21 15M21 20V15H16"),
    HEART("M12 21L3.5 12C-1 6 6 0 12 6C18 0 25 6 20.5 12Z"),
    CLOCK("M22 12A10 10 0 1 1 2 12A10 10 0 1 1 22 12ZM12 6V12L16 14"),
}

@Composable
internal fun Mark(icon: Glyph, tint: Color = LocalContentColor.current, size: Dp = 21.dp, filled: Boolean = false) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(Modifier.size(size)) {
        val scale = this.size.width / 24f
        withTransform({ scale(scale, scale, Offset.Zero) }) {
            if (filled) drawPath(path, tint)
            drawPath(path, tint, style = Stroke(if (icon == Glyph.MORE) 3.5f else 1.9f,
                cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun ActionIcon(label: String, icon: Glyph, onClick: () -> Unit, modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current, size: Dp = 21.dp) {
    IconButton(onClick, modifier.semantics { contentDescription = label }) { Mark(icon, tint, size) }
}

@Composable
internal fun Glass(
    modifier: Modifier = Modifier,
    radius: Dp = 30.dp,
    tint: Color? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .179f
    val shape = RoundedCornerShape(radius)
    val base = tint ?: if (dark) Color(0xFF343432) else colors.surface
    val upper = if (tint != null) tint else if (dark) Color(0xFF494741) else Color.White
    val ink = if (base.luminance() < .179f) Color(0xFFF5F5F2) else Color(0xFF242423)
    Box(modifier.shadow(5.dp, shape, ambientColor = Color.Black.copy(.15f), spotColor = Color.Black.copy(.17f))
        .clip(shape)
        .background(Brush.verticalGradient(listOf(upper.copy(alpha = .98f), base.copy(alpha = .98f))))
        .border(1.dp, ink.copy(alpha = if (dark) .16f else .09f), shape), contentAlignment = Alignment.Center) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides ink) { content() }
    }
}

@Composable
internal fun <T> Segments(choices: List<T>, selected: T, title: (T) -> String, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier, small: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    Row(modifier.selectableGroup().background(colors.onSurface.copy(alpha = .085f), shape).padding(3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        choices.forEach { item ->
            val active = item == selected
            Box(Modifier.weight(1f).clip(shape)
                .background(if (active) colors.primary else Color.Transparent)
                .selectable(active, role = Role.Tab, onClick = { onSelect(item) })
                .heightIn(min = if (small) 36.dp else 40.dp).padding(horizontal = 2.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center) {
                Text(title(item), color = if (active) colors.onPrimary else colors.onSurface,
                    fontSize = if (small) 12.sp else 14.sp, lineHeight = if (small) 16.sp else 18.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
