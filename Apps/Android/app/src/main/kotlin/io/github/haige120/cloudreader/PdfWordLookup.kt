package io.github.haige120.cloudreader

import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.ext.SdkExtensions
import android.util.Size
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.pdf.ExperimentalPdfApi
import androidx.pdf.PdfDocument
import androidx.pdf.PdfPoint
import androidx.pdf.view.PdfView
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import io.github.haige120.cloudreader.core.reader.ReaderTranslation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

// AndroidX PDF's sandboxed document enables TEXT_SELECTION starting at S extension 13.
internal fun needsPdfWordLookup() = SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) < 13

/** Observe the original gesture without replacing AndroidX's own touch listener. */
@OptIn(ExperimentalPdfApi::class)
internal class PdfWordLookup(private val activity: ComponentActivity, private val viewer: PdfView) {
    private val slop = ViewConfiguration.get(activity).scaledTouchSlop
    private val window = activity.window.decorView
    private val highlight = ColorDrawable(0x553B82F6)
    private var lookup: Job? = null
    private var downX = 0f
    private var downY = 0f
    private var point: PdfPoint? = null
    private var held = false

    fun observe(event: MotionEvent, onContent: Boolean) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                clear()
                if (!onContent || event.pointerCount != 1 || viewer.currentSelection != null) return
                val document = viewer.pdfDocument ?: return
                downX = event.rawX
                downY = event.rawY
                val pressed = pagePoint() ?: return
                point = pressed
                lookup = activity.lifecycleScope.launch {
                    delay(ViewConfiguration.getLongPressTimeout().toLong())
                    held = true
                    if (pressed != pagePoint() || viewer.currentSelection != null) return@launch
                    val hit = pdfWordAt(document, pressed) ?: return@launch
                    if (document !== viewer.pdfDocument || pressed != pagePoint() || viewer.currentSelection != null) return@launch
                    val start = viewer.pdfToViewPoint(PdfPoint(pressed.pageNum, hit.bounds.left, hit.bounds.top)) ?: return@launch
                    val end = viewer.pdfToViewPoint(PdfPoint(pressed.pageNum, hit.bounds.right, hit.bounds.bottom)) ?: return@launch
                    val bounds = RectF(start.x, start.y, end.x, end.y)
                    val anchor = viewer.readerSelectionAnchor(bounds) ?: return@launch
                    // The PDF view scrolls its own overlay, including negative scroll offsets for
                    // centered pages. Draw in the window using the same screen rect as the card.
                    val origin = IntArray(2).also(window::getLocationOnScreen)
                    highlight.bounds = Rect(anchor).apply { offset(-origin[0], -origin[1]) }
                    window.overlay.add(highlight)
                    WordTranslation.selectionChanged(activity, hit.word, anchor)
                }
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (dx * dx + dy * dy > slop * slop || (event.actionMasked == MotionEvent.ACTION_UP && !held)) clear()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> clear()
        }
    }

    private fun pagePoint(): PdfPoint? {
        if (!viewer.isShown || !viewer.isAttachedToWindow) return null
        val origin = IntArray(2).also(viewer::getLocationOnScreen)
        val x = downX - origin[0]
        val y = downY - origin[1]
        if (x < 0 || y < 0 || x >= viewer.width || y >= viewer.height) return null
        val pressed = viewer.viewToPdfPoint(x, y) ?: return null
        // In margins AndroidX can snap a touch to the closest page edge.
        val mapped = viewer.pdfToViewPoint(pressed) ?: return null
        return pressed.takeIf { abs(mapped.x - x) <= 1f && abs(mapped.y - y) <= 1f }
    }

    fun viewportChanged() {
        if (point != null && point != pagePoint()) clear()
    }

    fun clear() {
        if (point == null) return
        lookup?.cancel()
        lookup = null
        held = false
        point = null
        window.overlay.remove(highlight)
        WordTranslation.selectionChanged(activity, "")
    }
}

internal data class PdfWord(val word: String, val bounds: RectF)

/** Rasterize only a small tile around the press. Both input and output are PDF coordinates. */
@OptIn(ExperimentalPdfApi::class)
internal suspend fun pdfWordAt(document: PdfDocument, point: PdfPoint): PdfWord? = withContext(Dispatchers.IO) {
    try {
        val page = document.getPageInfo(point.pageNum)
        val scale = minOf(3f, 6144f / maxOf(page.width, page.height))
        val size = Size((page.width * scale).roundToInt(), (page.height * scale).roundToInt())
        val x = (point.x * scale).roundToInt()
        val y = (point.y * scale).roundToInt()
        val crop = Rect(x - 576, y - 144, x + 576, y + 144)
        if (!crop.intersect(0, 0, size.width, size.height) || minOf(crop.width(), crop.height()) < 32) return@withContext null
        val bitmap = document.getPageBitmapSource(point.pageNum).use { it.getBitmap(size, crop) }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val result = recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnCompleteListener { recognizer.close() }.await()
        for (block in result.textBlocks) for (line in block.lines) for (element in line.elements) {
            val box = element.boundingBox ?: continue
            if (!box.contains(x - crop.left, y - crop.top)) continue
            val word = ReaderTranslation.englishWord(element.text) ?: continue
            return@withContext PdfWord(word, RectF(
                (box.left + crop.left) / scale, (box.top + crop.top) / scale,
                (box.right + crop.left) / scale, (box.bottom + crop.top) / scale,
            ))
        }
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // A disappearing page or unavailable recognizer should leave reading undisturbed.
        null
    }
}
