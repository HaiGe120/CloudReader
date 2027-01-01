package io.github.haige120.cloudreader

import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import io.github.haige120.cloudreader.ui.AppearancePanel

/** Keep each format's existing layout key and encoding. Only typography and colors are shared. */
internal fun EpubReaderAppearance.panelValue() = ReadingAppearance(
    fontSize = fontSize, family = font.replaceFirstChar(Char::uppercase), theme = theme.replaceFirstChar(Char::uppercase),
    customBackground = customBackground, customForeground = customForeground,
    layout = when (layout) {
        "single" -> ReaderLayout.PAGE
        "facing" -> ReaderLayout.SPREAD
        else -> ReaderLayout.SCROLL
    },
).validated()

internal fun ReadingAppearance.changesFrom(
    old: ReadingAppearance, layoutKey: String, publication: Boolean = false,
): Map<String, String> = buildMap {
    if (old.fontSize != fontSize) put("reader.fontSize", fontSize.toString())
    if (old.family != family) put("reader.font", family.lowercase())
    if (old.theme != theme) put("reader.theme", theme.lowercase())
    if (old.customBackground != customBackground) put("reader.customBackground", customBackground)
    if (old.customForeground != customForeground) put("reader.customForeground", customForeground)
    if (old.layout != layout) put(layoutKey, if (publication) layout.name else when (layout) {
        ReaderLayout.PAGE -> "single"
        ReaderLayout.SPREAD -> "facing"
        ReaderLayout.SCROLL -> "scroll"
    })
}

/** Mount above the navigator, in its existing window. The book retains focus and its exact bounds. */
internal class NativeAppearancePanel(
    private val chrome: NativeReaderChrome,
    initial: EpubReaderAppearance,
    systemDark: Boolean,
    pdf: Boolean = false,
    onChange: (EpubReaderAppearance, Map<String, String>) -> Unit,
) {
    private val overlay = ComposeView(chrome.root.context)
    private val visible = chrome.controlsVisible

    init {
        chrome.setAppearanceVisible(true)
        overlay.setContent {
            BackHandler { dismiss() }
            var current by remember { mutableStateOf(initial) }
            val value = current.panelValue()
            Box(Modifier.imePadding()) {
                AppearancePanel(value, { before, next ->
                    val changes = next.changesFrom(before, EpubReaderAppearance.LAYOUT_KEY)
                    if (changes.isNotEmpty()) {
                        current = changes.entries.fold(current) { item, (key, setting) -> item.updated(key, setting) }
                        onChange(current, changes)
                    }
                }, showTypography = !pdf, pdf = pdf, paper = Color(current.palette(systemDark).background), onDismiss = ::dismiss)
            }
        }
        chrome.root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    fun dismiss() {
        if (overlay.parent == null) return
        chrome.root.removeView(overlay)
        chrome.setAppearanceVisible(false, visible)
    }
}
