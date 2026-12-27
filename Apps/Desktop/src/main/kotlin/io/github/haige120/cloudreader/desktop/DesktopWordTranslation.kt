package io.github.haige120.cloudreader.desktop

import io.github.haige120.cloudreader.core.model.ChatMessage
import io.github.haige120.cloudreader.core.model.nowFoundationSeconds
import io.github.haige120.cloudreader.core.reader.ReaderTranslation
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import java.awt.*
import java.util.Locale
import java.util.UUID
import javax.swing.*

internal const val TRANSLATE_WORDS = "reader.translateWords"
internal const val TRANSLATION_LANGUAGE = "reader.translationLanguage"

// Keep the existing free-form target used by manual translation. An empty value follows the system.
internal fun translationTarget(saved: String, locale: Locale = Locale.getDefault()): String {
    if (saved.isNotBlank()) return saved.trim()
    return when (locale.language) {
        "en", "", "und" -> "Simplified Chinese"
        "zh" -> if (locale.script == "Hant" || locale.country in listOf("TW", "HK", "MO")) "Traditional Chinese" else "Simplified Chinese"
        else -> locale.getDisplayLanguage(Locale.ENGLISH)
    }
}

internal suspend fun translateDesktopWord(
    settings: DesktopSettings, secrets: DesktopSecrets, word: String, language: String,
): String = withContext(Dispatchers.IO) {
    val profile = settings.profile().copy(webSearch = false)
    if (settings.get("ai.localMode") != "only" && profile.model.isBlank()) {
        error("Choose a model under Remote AI or On-device AI in Settings.")
    }
    val message = ChatMessage(UUID.randomUUID().toString(), "user",
        "Translate the word “$word” into $language. Give only the translation.", nowFoundationSeconds())
    desktopAnswer(profile, settings, secrets, listOf(message))
}

/** Coordinates are relative to the visible native reader, including in a scrolled PDF. */
internal data class DesktopHighlight(val text: String, val bounds: Rectangle)

/**
 * Both WebKit and PDF are hosted by SwingPanel. Keeping the card in the same Swing hierarchy
 * avoids drawing a Compose popup underneath either native view or stealing the text selection.
 */
internal class DesktopTranslationLayer(
    private val settings: DesktopSettings,
    private val translate: suspend (String, String) -> String,
) : JLayeredPane(), AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private var request: Job? = null
    private var selected: DesktopHighlight? = null
    private val title = JLabel().apply {
        putClientProperty("html.disable", true)
        font = Font(Font.DIALOG, Font.BOLD, 15)
    }
    private val answer = JTextArea().apply {
        font = Font(Font.DIALOG, Font.PLAIN, 15)
        isEditable = false
        lineWrap = true
        wrapStyleWord = true
        accessibleContext.accessibleName = "Translation"
    }
    private val dismiss = JButton("×").apply {
        accessibleContext.accessibleName = "Dismiss translation"
        toolTipText = "Dismiss translation"
        font = Font(Font.DIALOG, Font.PLAIN, 20)
        margin = Insets(0, 5, 0, 5)
        isContentAreaFilled = false
        isBorderPainted = false
        isRequestFocusEnabled = false
        addActionListener { clear() }
    }
    private val card = JPanel(BorderLayout(4, 4)).apply {
        isVisible = false
        val header = JPanel(BorderLayout()).apply {
            isOpaque = false
            add(title, BorderLayout.CENTER)
            add(dismiss, BorderLayout.EAST)
        }
        add(header, BorderLayout.NORTH)
        add(JScrollPane(answer).apply { border = null }, BorderLayout.CENTER)
    }

    fun attach(reader: JComponent): JComponent {
        add(reader)
        setLayer(card, PALETTE_LAYER)
        add(card)
        return this
    }

    fun theme(dark: Boolean) {
        val surface = if (dark) Color(48, 54, 49) else Color(245, 249, 241)
        val ink = if (dark) Color(240, 243, 235) else Color(34, 49, 39)
        card.background = surface
        answer.background = surface
        listOf(title, answer, dismiss).forEach { it.foreground = ink }
        card.border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(if (dark) Color(118, 135, 119) else Color(144, 163, 144), 1, true),
            BorderFactory.createEmptyBorder(6, 12, 12, 10))
    }

    override fun doLayout() {
        getComponentsInLayer(DEFAULT_LAYER).firstOrNull()?.setBounds(0, 0, width, height)
        val anchor = selected?.bounds ?: return
        if (!card.isVisible) return
        if (width <= 0 || height <= 0) return
        val width = minOf(310, (width - 16).coerceAtLeast(1))
        answer.setSize((width - 26).coerceAtLeast(1), Short.MAX_VALUE.toInt())
        val height = minOf(58 + answer.preferredSize.height.coerceIn(24, 100), (height - 16).coerceAtLeast(1))
        val left = anchor.centerX.toInt() - width / 2
        val above = anchor.y - height - 8
        val top = if (above >= 8) above else anchor.y + anchor.height + 8
        card.setBounds(left.coerceIn(0, this.width - width), top.coerceIn(0, this.height - height), width, height)
    }

    /** Called on the Swing event thread. A late result can only update its own selection. */
    fun highlight(selection: DesktopHighlight?) {
        if (selection == selected) return
        clear()
        if (selection == null || !settings.get(TRANSLATE_WORDS).toBoolean()) return
        val word = ReaderTranslation.englishWord(selection.text) ?: return
        selected = selection
        request = scope.launch {
            delay(ReaderTranslation.DELAY_MS)
            val language = translationTarget(settings.get(TRANSLATION_LANGUAGE))
            title.text = "$word  ·  $language"
            title.toolTipText = title.text
            showAnswer("Translating…")
            val result = try {
                withTimeoutOrNull(30_000) { translate(word, language) } ?: "Translation timed out. Try again."
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failure.message ?: "Translation unavailable."
            }
            ensureActive()
            showAnswer(result)
        }
    }

    private fun showAnswer(message: String) {
        answer.text = message
        answer.caretPosition = 0
        card.isVisible = true
        revalidate()
        repaint()
    }

    fun clear() {
        request?.cancel()
        request = null
        selected = null
        card.isVisible = false
    }

    override fun close() {
        clear()
        scope.cancel()
    }
}
