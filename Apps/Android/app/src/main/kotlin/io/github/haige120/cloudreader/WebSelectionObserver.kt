package io.github.haige120.cloudreader

import android.graphics.Rect
import android.graphics.RectF
import android.view.ActionMode
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlin.coroutines.resume
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray

/** Convert a highlight in the view's viewport into visible screen pixels. */
internal fun View.readerSelectionAnchor(bounds: RectF): Rect? {
    val visible = Rect()
    if (!isShown || !getLocalVisibleRect(visible)) return null
    visible.offset(-scrollX, -scrollY)
    val anchor = Rect().also(bounds::roundOut)
    if (!anchor.intersect(visible)) return null
    val origin = IntArray(2).also(::getLocationOnScreen)
    anchor.offset(origin[0], origin[1])
    return anchor
}

/**
 * Android doesn't report handle drags to ActionMode.Callback. Sample only while the
 * native selection menu is active. No book-callable translation bridge is installed.
 */
internal class WebSelectionObserver(
    private val activity: ComponentActivity,
    private val surface: () -> View?,
    private val changed: (String, Rect?) -> Unit = { text, anchor ->
        WordTranslation.selectionChanged(activity, text, anchor)
    },
) {
    private var mode: ActionMode? = null
    private var job: Job? = null
    private var previous: Highlight? = null

    fun start(action: ActionMode) {
        stop()
        mode = action
        job = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    while (isActive && mode === action) {
                        val next = selectionView()?.highlight()
                        if (isActive && mode === action) publish(next)
                        delay(150)
                    }
                } finally {
                    if (mode === action) publish(null)
                }
            }
        }
    }

    fun stop(action: ActionMode? = null) {
        if (action != null && action !== mode) return
        mode = null
        job?.cancel()
        job = null
        publish(null)
    }

    fun selectedText(action: ActionMode, limit: Int, consume: (String) -> Unit) {
        val view = selectionView() ?: return
        view.evaluateJavascript("String(window.getSelection()).slice(0,$limit)") { value ->
            if (mode !== action || !view.isAttachedToWindow || activity.isFinishing || activity.isDestroyed)
                return@evaluateJavascript
            val text = runCatching { JSONArray("[$value]").opt(0) as? String }.getOrNull()
            if (!text.isNullOrBlank()) consume(text)
            action.finish()
        }
    }

    private fun publish(next: Highlight?) {
        if (previous == next) return
        previous = next
        changed(next?.text.orEmpty(), next?.anchor)
    }

    // Readium preloads adjacent chapters. Only read the focused or visible publication.
    private fun selectionView(): WebView? {
        val root = surface() ?: return null
        val visible = Rect()
        fun find(view: View): WebView? {
            if (!view.isShown || !view.getGlobalVisibleRect(visible)) return null
            if (view is WebView) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) {
                find(view.getChildAt(index))?.let { return it }
            }
            return null
        }
        return (root.findFocus() as? WebView)?.let(::find) ?: find(root)
    }

    private data class Highlight(val text: String, val anchor: Rect)

    private suspend fun WebView.highlight(): Highlight? {
        val value = suspendCancellableCoroutine<String?> { continuation ->
            evaluateJavascript(SELECTION_SCRIPT) { continuation.resume(it) }
        } ?: return null
        if (!isAttachedToWindow || value == "null") return null
        val data = runCatching { JSONArray(value) }.getOrNull() ?: return null
        val scale = width / data.optDouble(5).toFloat()
        if (!scale.isFinite() || scale <= 0f) return null
        fun px(i: Int) = data.optDouble(i).toFloat() * scale
        val anchor = readerSelectionAnchor(RectF(px(1), px(2), px(3), px(4))) ?: return null
        return Highlight(data.optString(0), anchor)
    }

    private companion object {
        const val SELECTION_SCRIPT = """
            (() => {
                const selection = window.getSelection();
                if (!selection || !selection.rangeCount || selection.isCollapsed) return null;
                const text = String(selection);
                if (!text.length || text.length > 120) return null;
                const rect = selection.getRangeAt(0).getBoundingClientRect();
                const viewport = window.visualViewport;
                const x = viewport ? viewport.offsetLeft : 0, y = viewport ? viewport.offsetTop : 0;
                return [text, rect.left-x, rect.top-y, rect.right-x, rect.bottom-y,
                        viewport ? viewport.width : innerWidth];
            })()
        """
    }
}
