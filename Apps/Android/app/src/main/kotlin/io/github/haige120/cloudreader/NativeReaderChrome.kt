package io.github.haige120.cloudreader

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.ComposeView
import io.github.haige120.cloudreader.ui.CloudReaderTheme
import io.github.haige120.cloudreader.ui.FindInBookDialog
import io.github.haige120.cloudreader.ui.FindInBookState
import io.github.haige120.cloudreader.ui.MatchBar
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.doOnAttach
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.ui.readingPercentage
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Controls float over the native viewport. Toggling them must not repaginate a book. */
internal class NativeReaderChrome(
    private val activity: Activity,
    containerId: Int,
    private val showRestoreControl: Boolean = true,
) {
    private var foregroundColor = INK
    private var paperColor = PAPER
    private var openingJob: Job? = null
    private var controlsAccessibilityAction: Int? = null
    val root = FrameLayout(activity).apply { setBackgroundColor(PAPER) }
    val content = FrameLayout(activity).apply { id = containerId }
    private val back = action("", "Back to library", LEFT).apply { setOnClickListener { activity.finish() } }
    private val collapse = action("", "Hide reading controls", DOWN).apply { setOnClickListener { setControlsVisible(false) } }
    private val headerShade = View(activity)
    private val toolbar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), 0, dp(4), 0)
        setBackgroundColor(PAPER)
    }
    private val title = TextView(activity).apply {
        textSize = 17f
        typeface = Typeface.create("serif", Typeface.BOLD)
        setTextColor(INK)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(4), 0, dp(8), 0)
    }
    private val progress = TextView(activity).apply {
        textSize = 12f
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(MUTED)
        setSingleLine()
        setPadding(0, 0, dp(4), 0)
    }
    private val findAction = action("", "Find in Book", FIND).apply { visibility = View.GONE }
    private var matchView: ComposeView? = null
    private var finder: FindInBookState? = null
    private val selectionAction = action("", "Ask AI about this book", SPARKLES).apply { visibility = View.GONE }
    private val favoriteAction = action("", "Add to favorites", BOOKMARK).apply {
        textSize = 22f
        visibility = View.GONE
    }
    private var favoriteObserver: Job? = null
    private val navigation = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val chapterRow = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    private val contents = action("Contents", "Table of contents").apply {
        textSize = 14f
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
    }
    private val previousChapter = action("", "Previous chapter", LEFT).apply { visibility = View.GONE }
    private val nextChapter = action("", "Next chapter", RIGHT).apply { visibility = View.GONE }
    private val previous = action("", "Previous page", LEFT)
    private val next = action("", "Next page", RIGHT)
    private var seeking = false
    private var seekAction: ((Double) -> Unit)? = null
    private val seek = SeekBar(activity).apply {
        max = 10_000
        contentDescription = "Reading progress"
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser && !seeking) seekAction?.invoke(value.toDouble() / bar.max)
                if (fromUser && seeking) this@NativeReaderChrome.progress.text = readingPercentage(value.toDouble() / bar.max)
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                this@NativeReaderChrome.progress.text = locationLabel
                seekAction?.invoke(bar.progress.toDouble() / bar.max)
            }
        })
    }
    private val translateAction = action("文", "Translate selected word").apply { visibility = View.GONE }
    private val appearanceAction = action("Aa", "Reading appearance").apply {
        textSize = 18f
        visibility = View.GONE
    }
    private var locationLabel = ""
    private var fraction = 0.0
    private var accent = 0xFF2E6352.toInt()
    private val compactLabel = TextView(activity).apply {
        text = readingPercentage(0.0)
        textSize = 11f
        setSingleLine()
        fontFeatureSettings = "tnum"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val track = object : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val radius = height / 2f
            paint.color = ColorUtils.setAlphaComponent(foregroundColor, 42)
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
            paint.color = accent
            canvas.drawRoundRect(0f, 0f, width * fraction.toFloat(), height.toFloat(), radius, radius, paint)
        }
    }
    private var readingObserver: ReadingTimeObserver? = null
    private val timeLabel = TextView(activity).apply {
        textSize = 11f
        typeface = Typeface.MONOSPACE
        setSingleLine()
        visibility = View.GONE
        contentDescription = "Reading time"
    }

    fun readingReady(book: String) {
        if (readingObserver != null) return
        val owner = activity as? LifecycleOwner ?: return
        val app = activity.application as? CloudReaderApp ?: return
        readingObserver = ReadingTimeObserver(owner, root, app.readingTime.timer.Session(book)) { elapsed ->
            val label = io.github.haige120.cloudreader.core.application.ReadingTimer.formatted(elapsed)
            timeLabel.text = "◷  $label"
            timeLabel.stateDescription = label
            timeLabel.visibility = View.VISIBLE
        }
    }

    fun stopReading() {
        readingObserver?.close()
        readingObserver = null
        timeLabel.visibility = View.GONE
    }

    private val restore = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        contentDescription = "Show reading controls"
        setOnClickListener { setControlsVisible(true) }
        addView(timeLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10) })
        addView(track, LinearLayout.LayoutParams(0, dp(3), 1f))
        addView(compactLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) })
    }


    /** Cap the floating elements at their reading width on tablets and in split screen. */
    private fun place(view: View, maxWidth: Int, inset: Int, gravity: Int, height: Int = WRAP_CONTENT) {
        val frame = object : FrameLayout(activity) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val width = minOf(dp(maxWidth), MeasureSpec.getSize(widthMeasureSpec))
                super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }
        frame.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, height))
        frame.clipChildren = false
        root.addView(frame, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, gravity or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dp(inset)
            rightMargin = dp(inset)
            if (view !== restore) {
                if (gravity == Gravity.TOP) topMargin = dp(4) else bottomMargin = dp(4)
            }
        })
    }

    var controlsVisible: Boolean = true
        private set

    init {
        // Android 17 requires the decor to exist before resolving its insets controller.
        val decorView = activity.window.decorView
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val controller = WindowCompat.getInsetsController(activity.window, decorView)
        controller.isAppearanceLightStatusBars = true
        controller.isAppearanceLightNavigationBars = true
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        fun applySafeArea(view: View, insets: WindowInsetsCompat) {
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            applySafeArea(view, insets)
            insets
        }
        // A reader installed into an existing window may miss the initial insets dispatch.
        // Seed it before first layout so system bars cannot intercept toolbar taps.
        root.doOnAttach { view ->
            ViewCompat.getRootWindowInsets(view)?.let { applySafeArea(view, it) }
            ViewCompat.requestApplyInsets(view)
        }
        fun button() = LinearLayout.LayoutParams(dp(44), dp(44))
        root.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT).apply {
            if (showRestoreControl) bottomMargin = dp(24)
        })
        if (showRestoreControl) place(restore, 360, 22, Gravity.BOTTOM, dp(24))

        root.addView(headerShade, FrameLayout.LayoutParams(MATCH_PARENT, dp(52), Gravity.TOP))
        toolbar.addView(back, button())
        toolbar.addView(title, LinearLayout.LayoutParams(0, dp(44), 1f))
        title.gravity = Gravity.CENTER_VERTICAL
        toolbar.addView(findAction, button())
        toolbar.addView(selectionAction, button())
        toolbar.addView(favoriteAction, button())
        toolbar.addView(appearanceAction, button())
        toolbar.addView(collapse, button())
        toolbar.isClickable = true
        place(toolbar, 680, 12, Gravity.TOP)

        navigation.orientation = LinearLayout.VERTICAL
        navigation.isClickable = true
        navigation.setPadding(dp(8), dp(4), dp(8), dp(4))
        chapterRow.addView(previousChapter, button())
        chapterRow.addView(contents, LinearLayout.LayoutParams(0, dp(44), 1f))
        chapterRow.addView(nextChapter, button())
        navigation.addView(chapterRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val locationRow = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        locationRow.addView(previous, button())
        progress.maxWidth = dp(92)
        progress.ellipsize = TextUtils.TruncateAt.END
        progress.fontFeatureSettings = "tnum"
        locationRow.addView(progress)
        locationRow.addView(seek, LinearLayout.LayoutParams(0, dp(44), 1f))
        locationRow.addView(next, button())
        locationRow.addView(translateAction, button())
        navigation.addView(locationRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        place(navigation, 580, 12, Gravity.BOTTOM)
        val dark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val palette = EpubReaderAppearance().palette(dark)
        setReadingColors(palette.background, palette.foreground, palette.muted)
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        setControlsVisible(true)
    }

    fun setTitle(value: String) {
        title.text = value
        title.contentDescription = value
    }

    fun setProgress(value: String, description: String = value) {
        locationLabel = value
        if (seekAction == null) value.removeSuffix("%").toDoubleOrNull()?.let { showFraction(it / 100) }
        restore.contentDescription = "$description. Show reading controls"
        if (!seeking) progress.text = value
        progress.contentDescription = description
        seek.stateDescription = description
        updateNavigationVisibility()
    }

    fun bindFavorite(app: CloudReaderApp, book: BookRecord) {
        val owner = activity as? LifecycleOwner ?: return
        favoriteObserver?.cancel()
        favoriteAction.visibility = View.VISIBLE
        favoriteAction.setOnClickListener { app.applicationScope.launch { app.library.bookmark(book) } }
        favoriteObserver = owner.lifecycleScope.launch {
            app.readerFavorite(book).collect { selected ->
                favoriteAction.isSelected = selected
                favoriteAction.contentDescription = if (selected) "Remove from favorites" else "Add to favorites"
                favoriteAction.tooltipText = favoriteAction.contentDescription
            }
        }
    }

    fun setContentsAction(onClick: () -> Unit) {
        chapterRow.visibility = View.VISIBLE
        contents.setOnClickListener { onClick() }
        updateNavigationVisibility()
    }

    fun setChapter(title: String, index: Int, count: Int, onChapter: (Int) -> Unit) {
        if (index !in 0 until count) return
        contents.text = if (count > 1) "$title  ·  ${index + 1} of $count" else title
        contents.stateDescription = contents.text
        previousChapter.visibility = if (count > 1) View.VISIBLE else View.GONE
        nextChapter.visibility = previousChapter.visibility
        previousChapter.isEnabled = index > 0
        nextChapter.isEnabled = index + 1 < count
        previousChapter.alpha = if (previousChapter.isEnabled) 1f else 0.35f
        nextChapter.alpha = if (nextChapter.isEnabled) 1f else 0.35f
        previousChapter.setOnClickListener { onChapter(index - 1) }
        nextChapter.setOnClickListener { onChapter(index + 1) }
    }

    private fun showFraction(value: Double) {
        fraction = value.takeIf(Double::isFinite)?.coerceIn(0.0, 1.0) ?: 0.0
        compactLabel.text = readingPercentage(fraction)
        track.invalidate()
    }

    fun setNavigation(progress: Double, canPrevious: Boolean, canNext: Boolean, onTurn: (Int) -> Unit, onSeek: (Double) -> Unit) {
        seekAction = onSeek
        showFraction(progress)
        if (!seeking) seek.progress = (fraction * seek.max).roundToInt()
        previous.isEnabled = canPrevious
        next.isEnabled = canNext
        previous.alpha = if (canPrevious) 1f else 0.35f
        next.alpha = if (canNext) 1f else 0.35f
        previous.setOnClickListener { onTurn(-1) }
        next.setOnClickListener { onTurn(1) }
        updateNavigationVisibility()
    }

    private fun updateNavigationVisibility() {
        val enabled = seekAction != null
        previous.visibility = if (enabled) View.VISIBLE else View.GONE
        next.visibility = previous.visibility
        seek.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
        navigation.visibility = if (controlsVisible && (enabled || progress.text.isNotEmpty() ||
                chapterRow.visibility == View.VISIBLE || translateAction.visibility == View.VISIBLE)) View.VISIBLE else View.GONE
    }

    fun setFind(state: FindInBookState) {
        finder = state
        findAction.visibility = View.VISIBLE
        findAction.setOnClickListener { state.open() }
        val overlay = matchView ?: ComposeView(activity).also {
            matchView = it
            place(it, 680, 12, Gravity.TOP)
        }
        overlay.setContent {
            CloudReaderTheme {
                val active = state.active
                SideEffect { updateHeader(active) }
                BackHandler(enabled = active && !state.showing) { state.back() }
                FindInBookDialog(state)
                MatchBar(state)
            }
        }
    }

    fun handleFind(event: KeyEvent): Boolean {
        if (appearanceVisible) return false
        val state = finder ?: return false
        if (!event.isFindCommand()) return false
        state.open()
        return true
    }

    fun setSelectionAction(available: Boolean, onClick: () -> Unit) {
        selectionAction.visibility = if (available) View.VISIBLE else View.GONE
        selectionAction.setOnClickListener { onClick() }
    }

    fun setTranslateAction(available: Boolean, action: () -> Unit) {
        translateAction.visibility = if (available) View.VISIBLE else View.GONE
        translateAction.setOnClickListener { action() }
        updateNavigationVisibility()
    }

    fun setAppearanceAction(onClick: () -> Unit) {
        appearanceAction.visibility = View.VISIBLE
        appearanceAction.setOnClickListener { onClick() }
    }

    @Suppress("DEPRECATION") // Pre-Android 15 windows need the activity theme's opaque bars cleared.
    fun setReadingColors(background: Int, foreground: Int, muted: Int) {
        val light = ColorUtils.calculateLuminance(background) > 0.179
        val ink = if (ColorUtils.calculateContrast(foreground, background) >= 3.0) foreground
            else if (light) Color.BLACK else Color.WHITE
        foregroundColor = ink
        paperColor = background
        accent = if (light) 0xFF2E6352.toInt() else 0xFF9ED6BF.toInt()
        root.setBackgroundColor(background)
        content.setBackgroundColor(background)
        headerShade.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(background, ColorUtils.setAlphaComponent(background, 235), ColorUtils.setAlphaComponent(background, 0)))
        listOf(toolbar, navigation).forEach { panel ->
            panel.background = GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(background, 247))
                setStroke(1, ColorUtils.setAlphaComponent(ink, 30))
                cornerRadius = dp(26).toFloat()
            }
            panel.elevation = dp(4).toFloat()
        }
        listOf(title, back, collapse, findAction, selectionAction, favoriteAction, appearanceAction, contents,
            previous, next, previousChapter, nextChapter, translateAction, compactLabel, timeLabel).forEach { it.setTextColor(ink) }
        seek.progressTintList = ColorStateList.valueOf(accent)
        seek.thumbTintList = ColorStateList.valueOf(accent)
        seek.progressBackgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 48))
        progress.setTextColor(if (ink == foreground) muted else ink)
        track.invalidate()
        for (index in 0 until content.childCount) {
            (content.getChildAt(index) as? TextView)?.setTextColor(ink)
        }
        activity.window.statusBarColor = Color.TRANSPARENT
        activity.window.navigationBarColor = Color.TRANSPARENT
        activity.window.isNavigationBarContrastEnforced = false
        val controller = WindowCompat.getInsetsController(activity.window, root)
        controller.isAppearanceLightStatusBars = light
        controller.isAppearanceLightNavigationBars = light
    }

    private fun updateHeader(showingMatch: Boolean) {
        toolbar.visibility = if (controlsVisible && !showingMatch) View.VISIBLE else View.GONE
        headerShade.visibility = toolbar.visibility
    }

    private var appearanceVisible = false

    fun setAppearanceVisible(open: Boolean, restoreControls: Boolean = false) {
        appearanceVisible = open
        content.importantForAccessibility = if (open) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        setControlsVisible(restoreControls)
    }

    fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        updateHeader(finder?.active == true)
        updateNavigationVisibility()
        restore.visibility = if (showRestoreControl && !visible && !appearanceVisible) View.VISIBLE else View.GONE
        val controller = WindowCompat.getInsetsController(activity.window, root)
        controller.show(WindowInsetsCompat.Type.systemBars())
        controlsAccessibilityAction?.let { ViewCompat.removeAccessibilityAction(root, it) }
        if (appearanceVisible) {
            controlsAccessibilityAction = null
            return
        }
        controlsAccessibilityAction = ViewCompat.addAccessibilityAction(
            root,
            if (visible) "Hide reading controls" else "Show reading controls",
        ) { _, _ ->
            setControlsVisible(!controlsVisible)
            true
        }
    }

    fun toggleControls() = setControlsVisible(!controlsVisible)

    /** First-page feedback is outside the fragment container and never takes touch events. */
    fun beginOpening() {
        val owner = activity as? LifecycleOwner ?: return
        finishOpening()
        openingJob = owner.lifecycleScope.launch {
            delay(200) // Fast local opens should show only the book.
            val indicator = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(ColorUtils.blendARGB(paperColor, foregroundColor, 0.05f))
                }
                addView(ProgressBar(activity, null, android.R.attr.progressBarStyleSmall).apply {
                    indeterminateTintList = ColorStateList.valueOf(accent)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(TextView(activity).apply {
                    text = "Opening chapter…"
                    textSize = 16f
                    setTextColor(ColorUtils.setAlphaComponent(foregroundColor, 170))
                    setPadding(0, dp(6), 0, 0)
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                alpha = 0f
            }
            root.addView(indicator, 1, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            try {
                indicator.animate().alpha(1f).setDuration(120).start()
                // A missing page callback must not leave a spinner over readable text.
                delay(12_000)
            } finally {
                indicator.animate().cancel()
                root.removeView(indicator)
            }
        }
    }

    fun finishOpening() {
        openingJob?.cancel()
        openingJob = null
    }

    fun showError(message: String) {
        stopReading()
        finishOpening()
        content.addView(TextView(activity).apply {
            text = message
            textSize = 16f
            setTextColor(foregroundColor)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setControlsVisible(true)
    }

    /** Overlay controls and system insets must never count as publication taps. */
    fun containsContentPoint(rawX: Float, rawY: Float): Boolean =
        !appearanceVisible && content.containsScreenPoint(rawX, rawY) &&
            matchView?.containsScreenPoint(rawX, rawY) != true &&
            !toolbar.containsScreenPoint(rawX, rawY) && !navigation.containsScreenPoint(rawX, rawY)

    private fun action(label: String, description: String, path: String? = null) = object : AppCompatTextView(activity) {
        private val icon = path?.let { PathParser.createPathFromPathData(it) }
        private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 1.9f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        override fun onDraw(canvas: Canvas) {
            if (icon == null) return super.onDraw(canvas)
            canvas.save()
            val scale = dp(22) / 24f
            canvas.translate(width / 2f - scale * 12, height / 2f - scale * 12)
            canvas.scale(scale, scale)
            pen.color = currentTextColor
            pen.style = if (isSelected) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            canvas.drawPath(icon, pen)
            canvas.restore()
        }
    }.apply {
        text = label
        textSize = 16f
        gravity = Gravity.CENTER
        minimumWidth = dp(48)
        minimumHeight = dp(48)
        setTextColor(INK)
        contentDescription = description
        tooltipText = description
        isFocusable = true
        isClickable = true
        val attributes = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
        background = attributes.getDrawable(0)
        attributes.recycle()
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).roundToInt()

    private fun View.containsScreenPoint(x: Float, y: Float): Boolean {
        val bounds = Rect()
        return isShown && getGlobalVisibleRect(bounds) && bounds.contains(x.toInt(), y.toInt())
    }

    companion object {
        private const val PAPER = Color.WHITE
        private const val INK = Color.BLACK
        private const val MUTED = 0xB3000000.toInt()
        private const val LEFT = "M15.5 4L7.5 12L15.5 20"
        private const val RIGHT = "M8.5 4L16.5 12L8.5 20"
        private const val DOWN = "M5 9L12 16L19 9"
        private const val FIND = "M17 10A7 7 0 1 1 3 10A7 7 0 1 1 17 10M15 15L21 21"
        private const val BOOKMARK = "M12 21L3.5 12C-1 6 6 0 12 6C18 0 25 6 20.5 12Z"
        private const val SPARKLES = "M10 5C9 11 8 12 2 13C8 14 9 15 10 21C11 15 12 14 18 13C12 12 11 11 10 5Z M19 2V8 M16 5H22"
    }
}

internal fun KeyEvent.isFindCommand() = action == KeyEvent.ACTION_DOWN &&
    keyCode == KeyEvent.KEYCODE_F && (isCtrlPressed || isMetaPressed)

/** Observe native PDF gestures without taking their touch listener or consuming any event. */
internal class ReaderContentTapObserver(
    activity: Activity,
    private val canStartTap: (MotionEvent) -> Boolean,
    private val canFinishTap: () -> Boolean,
    onTap: () -> Unit,
    onHorizontalSwipe: ((Int) -> Unit)? = null,
) {
    private var eligible = false
    private val detector = GestureDetector(activity, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(event: MotionEvent): Boolean {
            if (eligible && canFinishTap()) onTap()
            return false
        }

        override fun onFling(start: MotionEvent?, end: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (start != null && eligible && canFinishTap() && onHorizontalSwipe != null) {
                val distance = end.x - start.x
                if (kotlin.math.abs(distance) > maxOf(64 * activity.resources.displayMetrics.density,
                        kotlin.math.abs(end.y - start.y) * 1.5f)) onHorizontalSwipe(if (distance < 0) 1 else -1)
            }
            return false
        }
    })

    fun observe(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> eligible = canStartTap(event)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> eligible = false
        }
        // The result is deliberately ignored: PdfView still receives the complete original stream.
        detector.onTouchEvent(event)
    }
}

/** Readium reserves edge taps for page navigation. */
internal fun isReaderChromeCenterTap(x: Float, width: Int, minimumEdgeSize: Float = 80f): Boolean {
    if (width <= 0 || !x.isFinite()) return false
    val edge = maxOf(minimumEdgeSize, width * 0.3f)
    return x > edge && x < width - edge
}
