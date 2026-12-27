package io.github.haige120.cloudreader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.view.Menu
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.core.reader.ReaderTranslation
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

internal object WordTranslation {
    const val MENU_ID = 19302
    const val ENABLED = "reader.translateWords"
    const val TARGET = "reader.translationTarget"
    const val AUTOMATIC = "automatic"

    // ActionMode snapshots the menu before returning to the event loop.
    fun addAction(context: Context, menu: Menu) {
        if (readerActivity(context) != null && menu.findItem(MENU_ID) == null) {
            menu.add(0, MENU_ID, 0, "Translate word").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
    }

    fun target(context: Context, stored: String?): String {
        if (stored != null && stored != AUTOMATIC && Locale.forLanguageTag(stored).language !in listOf("", "en")) return stored
        val languages = context.resources.configuration.locales
        val supported = ReaderTranslationEngine.supported()
        return (0 until languages.size()).firstNotNullOfOrNull {
            ReaderTranslationEngine.matchingTarget(languages[it].toLanguageTag(), supported)
        } ?: "zh-Hans"
    }

    fun label(tag: String): String = Locale.forLanguageTag(tag).displayName

    fun show(context: Context, selection: String) {
        val word = ReaderTranslation.englishWord(selection)
        if (word == null) {
            Toast.makeText(context, "Select one English word to translate.", Toast.LENGTH_SHORT).show()
        } else {
            session(context)?.select(word, null, manual = true)
        }
    }

    fun containsCard(context: Context, screenX: Float, screenY: Float): Boolean {
        val root = readerActivity(context)?.findViewById<FrameLayout>(android.R.id.content)
        return (root?.getTag(R.id.reader_translation) as? SelectionTranslation)?.contains(screenX, screenY) == true
    }

    fun clear(context: Context) {
        val root = readerActivity(context)?.findViewById<FrameLayout>(android.R.id.content)
        (root?.getTag(R.id.reader_translation) as? SelectionTranslation)?.clear()
    }

    fun selectionChanged(context: Context, selection: String, anchor: Rect? = null) {
        session(context)?.select(ReaderTranslation.englishWord(selection), anchor, manual = false)
    }

    private fun session(context: Context): SelectionTranslation? {
        val activity = readerActivity(context) ?: return null
        if (activity.isFinishing || activity.isDestroyed || activity.application !is CloudReaderApp) return null
        val root = activity.findViewById<FrameLayout>(android.R.id.content) ?: return null
        return root.getTag(R.id.reader_translation) as? SelectionTranslation
            ?: SelectionTranslation(activity, root).also { root.setTag(R.id.reader_translation, it) }
    }
}

// Native selection handles occupy the gap below the word, and the toolbar usually sits above it.
// If the keyboard temporarily shrinks the window, use the side with more space.
internal fun translationCardTop(top: Int, bottom: Int, aboveEnd: Int, belowStart: Int, height: Int): Int {
    val below = bottom - belowStart
    val above = aboveEnd - top
    val preferred = if (height <= below || below >= above) belowStart else aboveEnd - height
    return preferred.coerceIn(top, maxOf(top, bottom - height))
}

/** One non-focusable card per reader. The underlying selection, handles and toolbar stay live. */
private class SelectionTranslation(
    private val activity: ComponentActivity,
    private val root: FrameLayout,
) : DefaultLifecycleObserver {
    private val prefs = (activity.application as CloudReaderApp).preferences
    private var pending: Job? = null
    private var card: ComposeView? = null
    // The language picker has its own window. Its keyboard can disappear after the
    // result is measured, without another layout of the card in the reader window.
    private val followWindow = ViewTreeObserver.OnPreDrawListener {
        card?.let(::position)
        true
    }
    private var selected: String? = null
    private var bounds: Rect? = null
    private var manual = false
    private var choosingLanguage = false
    private fun dp(n: Int) = (root.resources.displayMetrics.density * n).roundToInt()

    init { activity.lifecycle.addObserver(this) }

    override fun onStop(owner: LifecycleOwner) = clear()

    fun contains(x: Float, y: Float): Boolean {
        val view = card ?: return false
        val origin = IntArray(2).also(view::getLocationOnScreen)
        return x >= origin[0] && x < origin[0] + view.width && y >= origin[1] && y < origin[1] + view.height
    }

    fun clear() {
        selected = null
        dismiss()
    }

    fun select(word: String?, rect: Rect?, manual: Boolean) {
        if (!manual && choosingLanguage) return
        if (!manual && this.manual && (word == null || (selected == word && (bounds == null || rect == bounds)))) return
        if (word == selected && !manual) {
            if (rect != bounds) {
                bounds = rect?.let(::Rect)
                card?.let(::position)
            }
            return // A dismissed word stays dismissed until the selection changes.
        }
        dismiss()
        selected = word
        this.manual = manual
        bounds = rect?.let(::Rect)
        if (word == null) return
        pending = activity.lifecycleScope.launch {
            if (!manual) {
                delay(ReaderTranslation.DELAY_MS)
                if (!prefs.getBool(WordTranslation.ENABLED)) return@launch
            }
            val stored = prefs.get(WordTranslation.TARGET)
            if (activity.isFinishing || activity.isDestroyed || !root.isAttachedToWindow) return@launch
            val view = ComposeView(activity)
            card = view
            view.setContent {
                CloudReaderTheme {
                    TranslationCard(activity, word, stored, ::dismiss, onResultPress = {
                        // Taking focus to select the translation ends the source TextView action
                        // mode. Keep this card open just like an explicit Translate action.
                        this@SelectionTranslation.manual = true
                    }, onPicker = { choosingLanguage = it }, onTarget = { id ->
                        activity.lifecycleScope.launch { prefs.set(WordTranslation.TARGET, id) }
                    })
                }
            }
            root.viewTreeObserver.addOnPreDrawListener(followWindow)
            root.addView(view, FrameLayout.LayoutParams(
                minOf(dp(328), (root.width - dp(24)).coerceAtLeast(1)), ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    private fun dismiss() {
        pending?.cancel()
        pending = null
        // Focus loss can clear a TextView selection in the middle of a ViewGroup dispatch.
        // Removing one of that group's children inline would invalidate the traversal.
        card?.let { old ->
            root.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(followWindow)
            old.visibility = android.view.View.INVISIBLE
            root.post { if (old.parent === root) root.removeView(old) }
        }
        card = null
        manual = false
        choosingLanguage = false
    }

    private fun position(view: ComposeView) {
        val visible = Rect()
        if (!root.getGlobalVisibleRect(visible)) return
        val origin = IntArray(2).also(root::getLocationOnScreen)
        root.getWindowVisibleDisplayFrame(visible)
        if (!visible.intersect(origin[0], origin[1], origin[0] + root.width, origin[1] + root.height)) return
        val selection = bounds
        val left = (selection?.centerX() ?: visible.centerX()) - view.width / 2
        val top = if (selection == null) visible.bottom - dp(80) - view.height else translationCardTop(
            visible.top + dp(8), visible.bottom - dp(8), selection.top - dp(82), selection.bottom + dp(40), view.height
        )
        view.x = (left.coerceIn(visible.left + dp(8), maxOf(visible.left + dp(8), visible.right - dp(8) - view.width)) - origin[0]).toFloat()
        view.y = (top.coerceIn(visible.top + dp(8), maxOf(visible.top + dp(8), visible.bottom - dp(8) - view.height)) - origin[1]).toFloat()
    }
}

@Composable
private fun TranslationCard(
    activity: ComponentActivity,
    word: String,
    initial: String?,
    dismiss: () -> Unit,
    onResultPress: () -> Unit,
    onPicker: (Boolean) -> Unit,
    onTarget: (String) -> Unit,
) {
    var choice by remember { mutableStateOf(initial ?: WordTranslation.AUTOMATIC) }
    val target = WordTranslation.target(activity, choice)
    var picker by remember { mutableStateOf(false) }
    var download by remember(target) { mutableStateOf(false) }
    var retry by remember(target) { mutableIntStateOf(0) }
    var result by remember(target) { mutableStateOf<String?>(null) }
    var failure by remember(target) { mutableStateOf<String?>(null) }
    var needsModel by remember(target) { mutableStateOf(false) }
    var attribution by remember(target) { mutableStateOf(false) }

    LaunchedEffect(target, download, retry) {
        result = null
        needsModel = false
        failure = null
        attribution = false
        try {
            result = ReaderTranslationEngine.translate(activity, word, target, download) { attribution = true }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: TranslationDownloadRequired) {
            needsModel = true
        } catch (error: Exception) {
            failure = error.localizedMessage ?: "Couldn’t translate this word."
        }
    }
    Surface(Modifier.padding(7.dp), shape = RoundedCornerShape(18.dp), tonalElevation = 4.dp, shadowElevation = 4.dp) {
        Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(word, Modifier.weight(1f), fontFamily = FontFamily.Serif, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = dismiss) { Icon(Icons.Default.Close, "Dismiss translation") }
            }
            TextButton(onClick = { onPicker(true); picker = true }, contentPadding = PaddingValues(0.dp)) {
                Text(WordTranslation.label(target))
                Icon(Icons.Default.ArrowDropDown, contentDescription = "Change translation language")
            }
            Column(Modifier.fillMaxWidth().padding(end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
                when {
                    result != null -> {
                        val translation = result.orEmpty()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SelectionContainer(Modifier.weight(1f).pointerInput(translation) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    onResultPress()
                                }
                            }) {
                                Text(translation, fontSize = 20.sp)
                            }
                            TextButton(
                                onClick = {
                                    activity.getSystemService(ClipboardManager::class.java)
                                        .setPrimaryClip(ClipData.newPlainText("Translation", translation))
                                    if (android.os.Build.VERSION.SDK_INT < 33) {
                                        Toast.makeText(activity, "Translation copied", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.semantics { contentDescription = "Copy translation" }
                            ) { Text("Copy") }
                        }
                        if (attribution) Image(painterResource(R.drawable.translated_by_google), "Translated by Google",
                            Modifier.padding(top = 10.dp).background(Color.White, RoundedCornerShape(4.dp)).padding(4.dp))
                    }
                    needsModel -> {
                        Text("Download this language once to translate offline. Your selection stays on this device.", style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { download = true }, modifier = Modifier.padding(top = 10.dp)) { Text("Download language") }
                    }
                    failure != null -> {
                        Text(failure.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { retry++ }) { Text("Try again") }
                    }
                    else -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(if (download) "Downloading language…" else "Translating…")
                    }
                }
            }
        }
    }
    if (picker) TranslationLanguagePicker(activity, choose = {
        choice = it
        onTarget(it)
        picker = false
        onPicker(false)
    }, dismiss = { picker = false; onPicker(false) })
}

internal fun readerActivity(context: Context): ComponentActivity? {
    var current = context
    while (current is ContextWrapper) {
        if (current is ComponentActivity) return current
        current = current.baseContext
    }
    return null
}
