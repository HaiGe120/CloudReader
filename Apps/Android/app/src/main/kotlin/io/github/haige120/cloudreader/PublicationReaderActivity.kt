package io.github.haige120.cloudreader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import io.github.haige120.cloudreader.core.reader.*
import io.github.haige120.cloudreader.core.application.*
import io.github.haige120.cloudreader.domain.BookRecord
import io.github.haige120.cloudreader.data.toDomain
import io.github.haige120.cloudreader.ui.*
import kotlinx.coroutines.*
import java.io.File

/** FB2/CBZ host using the same preparation, reader script and controls as Windows/Linux. */
class PublicationReaderActivity:FragmentActivity(){
    private val app get()=application as CloudReaderApp
    private var web:WebView?=null
    private val selection = WebSelectionObserver(this, { web })
    private var prepared:PreparedPublication?=null
    private var book:BookRecord?=null
    private var session:ReaderSession?=null
    private var chapter by mutableIntStateOf(0)
    private var fraction by mutableDoubleStateOf(0.0)
    private var turns by mutableStateOf(PageTurns())
    private var pendingFragment: String? = null
    private var loading = false
    private var edition = ""
    private var place: ReadingPlace? = null
    private var matchLength = 0
    private var navigationPending = false
    private var exactSeek: Double? = null
    private var savedProgress by mutableDoubleStateOf(0.0)
    private var finder: FindInBookState? = null
    private var invalidated = false
    private var onStatus:(String)->Unit={}
    private var onControls:()->Unit={}
    private var appAppearance = "system"
    private var currentAppearance=ReadingAppearance()
    private var restoredComicPage:Int?=null
    private var currentComicPage: Int? = null
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        enableEdgeToEdge()
        restoredComicPage=state?.getInt("reader.comic",-1)?.takeIf{it>=0}
        val restoredReflow=state?.getString("reader.reflow")
        val id=intent.getStringExtra("book_id")?:run{finish();return}
        followRemoteMoves(id) { invalidated = true }
        lifecycleScope.launch{
            runCatching{
                val record=app.database.libraryDao().book(id)?.toDomain()?:error("Book not found")
                book=record
                appAppearance = app.preferences.get("app.appearance") ?: "system"
                currentAppearance=ReadingAppearance(
                    fontSize=app.preferences.get("reader.fontSize")?.toDoubleOrNull()?.toInt()?:20,
                    family=app.preferences.get("reader.font")?.replaceFirstChar{it.uppercase()}?:"Serif",
                    theme=app.preferences.get("reader.theme")?.replaceFirstChar{it.uppercase()}?:"System",
                    layout = app.preferences.get("reader.publication.layout")?.let { saved ->
                        ReaderLayout.entries.firstOrNull { it.name == saved }
                    } ?: ReaderLayout.SCROLL,
                    customBackground=app.preferences.get("reader.customBackground")?:"#fffdf7",
                    customForeground=app.preferences.get("reader.customForeground")?:"#292621",
                ).validated()
                session=app.sessions.create(record)
                val publication = withContext(Dispatchers.IO) {
                    val file = app.library.fileFor(record) ?: error("The local file is missing")
                    edition = BookEdition.read(file).token
                    PublicationLoader.prepare(file, File(cacheDir, "publications"), record.format)
                }
                prepared=publication
                app.library.opened(record)
                val portablePosition=resumeReflowPosition(record.progress,publication.chapters.size)
                savedProgress = record.progress
                val position = reflowPosition(record.localLocation, publication.chapters.size)
                place = ReadingPlace.decode(restoredReflow, edition, savedProgress)
                    ?: ReadingPlace.decode(record.localLocation, edition, savedProgress)
                    ?: position?.sourceAnchor?.let { ReadingPlace(position.chapter, it) }
                chapter = place?.section?.takeIf { it in publication.chapters.indices } ?: position?.chapter ?: portablePosition.first
                fraction = position?.fraction ?: portablePosition.second
                if (publication.chapters.isNotEmpty()) {
                    finder = FindInBookState(BookSearchIndex.prepared(publication), { ReadingPoint(savedProgress, place) },
                        visit = { hit -> navigate(hit.place.section, 0.0, target = hit.place, length = hit.length) },
                        restore = { point ->
                            val (section, part) = resumeReflowPosition(point.progress, publication.chapters.size)
                            navigate(point.place?.section ?: section, part, target = point.place, exact = point.progress)
                        },
                        clear = {
                            matchLength = 0
                            if (!loading) web?.evaluateJavascript("reader.clearMatch()", null)
                        })
                }
                if (publication.images.isNotEmpty()) {
                    val savedPage = record.localLocation?.takeIf { it.startsWith("comic:") }?.substringAfter(':')?.toIntOrNull()
                    currentComicPage = (restoredComicPage ?: savedPage)?.takeIf { it in publication.images.indices }
                        ?: resumeComicPage(record.progress, publication.images.size)
                }
                setContent{CloudReaderTheme{Reader(record,publication)}}
            }.onFailure{failure->
                if(failure is CancellationException)throw failure
                setContent {
                    CloudReaderTheme {
                        Surface(Modifier.fillMaxSize()) {
                            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp)) {
                                Text(failure.message ?: "Could not open this book")
                                TextButton(onClick = { recreate() }) { Text("Try again") }
                                TextButton(onClick = { finish() }) { Text("Back to library") }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Reader(record:BookRecord,publication:PreparedPublication){
        var controls by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        var appearanceOpen by remember{mutableStateOf(false)}
        var appearance by remember{mutableStateOf(currentAppearance)}
        var status by remember{mutableStateOf("Opening…")}
        var imageIndex by remember { mutableIntStateOf(currentComicPage ?: 0) }
        var requestedPage by remember { mutableStateOf<Int?>(null) }
        var contentsOpen by remember { mutableStateOf(false) }
        val favorite by remember(record.id) { app.readerFavorite(record) }.collectAsState(record.isBookmarked)
        val screenWidth = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val pageStep = appearance.columns(screenWidth)
        val comic = publication.images.isNotEmpty()
        val progress = if (comic) imageIndex.toDouble() / maxOf(1, publication.images.lastIndex)
            else savedProgress
        SideEffect { onStatus = { status = it }; onControls = { controls = !controls } }
        fun turn(direction: Int) {
            if (comic) requestedPage = (imageIndex + direction * pageStep).coerceIn(publication.images.indices)
            else web?.evaluateJavascript("reader.turn($direction)", null)
        }
        val palette = readerPalette(appearance)
        val paper = Color(palette.background)
        val ink = Color(palette.foreground)
        val dark = paper.luminance() < .179f
        MaterialTheme(colorScheme = cloudReaderColorScheme(dark).copy(surface = paper, onSurface = ink)) {
            ReaderSystemBars(paper)
            Surface(Modifier.fillMaxSize(), color = paper, contentColor = ink) {
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).clipToBounds()) {
                    Box(Modifier.fillMaxSize().padding(bottom = 24.dp).clipToBounds()) {
                        if (comic) {
                            ComicReaderContent(
                                publication.images, appearance, screenWidth, imageIndex, requestedPage,
                                onRequestHandled = { requestedPage = null },
                                onPage = { page ->
                                    if (page != imageIndex) {
                                        currentComicPage = page
                                        imageIndex = page
                                        session?.checkpoint(page.toDouble() / maxOf(1, publication.images.lastIndex), "comic:$page")
                                    }
                                },
                                onTap = { controls = !controls }, modifier = Modifier.fillMaxSize(),
                            )
                            LaunchedEffect(imageIndex, pageStep) {
                                val pages = comicSpread(imageIndex, publication.images.size, appearance, screenWidth)
                                val label = if (pages.size == 2) "Pages ${pages.first() + 1}–${pages.last() + 1}" else "Page ${pages.first() + 1}"
                                status = "$label of ${publication.images.size}"
                            }
                        }else AndroidView(factory={context->WebView(context).apply{
                            web=this
                            loading = true
                            setBackgroundColor(palette.background)
                            settings.javaScriptEnabled=true;settings.blockNetworkLoads=true
                            settings.allowContentAccess=false;settings.allowFileAccess=true
                            settings.setSupportMultipleWindows(false)
                            addJavascriptInterface(Bridge(),"nativeReader")
                            webViewClient=object:WebViewClient(){
                                private var page = 0L

                                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                    page++
                                }

                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (request.isForMainFrame) openChapterLink(request.url)
                                    return true
                                }
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val file = request.url.path?.let(::File)
                                    val safe = request.url.scheme == "file" && file != null && runCatching {
                                        file.canonicalPath.startsWith(publication.root.canonicalPath + File.separator)
                                    }.getOrDefault(false)
                                    if (!safe) return WebResourceResponse("text/plain", "utf-8", ByteArray(0).inputStream())
                                    if (!request.isForMainFrame || publication.chapters.none { it.file == file }) return null
                                    // Hide text in the document itself before Chromium paints its first tile.
                                    // Hiding the WebView alone leaves stale text behind the selection toolbar.
                                    return runCatching {
                                        val page = requireNotNull(file).readText().replaceFirst(
                                            "<head>", """<head><style id="pending-reader">body{visibility:hidden}</style>"""
                                        )
                                        WebResourceResponse("text/html", "utf-8", page.byteInputStream())
                                    }.getOrNull()
                                }
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (Uri.parse(url).path != publication.chapters[chapter].file.absolutePath) return
                                    val id = page
                                    view.evaluateJavascript(ReflowScript.script) {
                                        if (web !== view || id != page || Uri.parse(url).path != publication.chapters[chapter].file.absolutePath)
                                            return@evaluateJavascript
                                        configure()
                                        val restore = restoreCommand(pendingFragment)
                                        pendingFragment = null
                                        loading = false
                                        view.evaluateJavascript(
                                            "try { $restore } finally { document.getElementById('pending-reader')?.remove() }",
                                            null
                                        )
                                    }
                                }
                            }
                            loadUrl(publication.chapters[chapter].file.toURI().toString())
                        }},modifier=Modifier.fillMaxSize())
                    }
                    val find = finder
                    if (find != null) {
                        BackHandler(enabled = find.active && !find.showing) { find.back() }
                        FindInBookDialog(find)
                    }
                    if (find?.active == true) MatchBar(find)
                    else if (controls) {
                        ReaderHeader(record.title, favorite, { finish() }, { askAboutBook(record) },
                            { app.applicationScope.launch { app.library.bookmark(record) } },
                            { appearanceOpen = true }, { controls = false }, onFind = find?.let { it::open })
                    }
                    Box(Modifier.align(Alignment.BottomCenter)) {
                        if (!controls) {
                            CompactReadingProgress(progress) { controls = true }
                        } else {
                            ReaderNavigation(
                                progress, status, { turn(-1) }, { turn(1) },
                                onSeek = { value ->
                                    if (comic) requestedPage = resumeComicPage(value, publication.images.size)
                                    else {
                                        val (target, position) = resumeReflowPosition(value, publication.chapters.size)
                                        find?.dismiss()
                                        navigate(target, position, exact = value)
                                    }
                                },
                                canPrevious = if (comic) imageIndex > 0 else turns.previous,
                                canNext = if (comic) imageIndex + pageStep < publication.images.size else turns.next,
                                extra = if (!comic && publication.chapters.size > 1) {
                                    {
                                        TextButton(onClick = { contentsOpen = true }) {
                                            Text("Contents · ${publication.chapters[chapter].title}", color = ink,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                } else null,
                            )
                        }
                    }
                }
            }
            if (contentsOpen) AlertDialog(
                onDismissRequest = { contentsOpen = false },
                title = { Text("Contents") },
                text = {
                    LazyColumn {
                        itemsIndexed(publication.chapters) { index, entry ->
                            TextButton(onClick = { contentsOpen = false; finder?.dismiss(); navigate(index, 0.0) }, modifier = Modifier.fillMaxWidth()) {
                                Text((if (index == chapter) "✓ " else "") + entry.title)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { contentsOpen = false }) { Text("Done") } },
            )
            if (appearanceOpen) AppearanceDialog(appearance, { next ->
                appearance = next
                currentAppearance = next
                configure()
                lifecycleScope.launch {
                    if (!comic) {
                        app.preferences.set("reader.fontSize", next.fontSize.toString())
                        app.preferences.set("reader.font", next.family.lowercase())
                        app.preferences.set("reader.customForeground", next.customForeground)
                    }
                    app.preferences.set("reader.theme", next.theme.lowercase())
                    app.preferences.set("reader.publication.layout", next.layout.name)
                    app.preferences.set("reader.customBackground", next.customBackground)
                }
            }, showTypography = !comic) { appearanceOpen = false }
        }
    }

    private fun askAboutBook(record: BookRecord) {
        val result = Intent().putExtra(PdfReaderActivity.EXTRA_BOOK_ID, record.id)
        val view = web
        if (view == null) {
            setResult(RESULT_OK, result)
            finish()
            return
        }
        val section = chapter
        val index = finder?.index
        view.evaluateJavascript("[String(getSelection()).slice(0,18000), cloudPassage.context()]") { value ->
            if (web !== view || isFinishing || invalidated || chapter != section) return@evaluateJavascript
            val data = runCatching { org.json.JSONArray(value) }.getOrNull()
            val page = data?.optJSONObject(1)
            val text = page?.optString("nearby").orEmpty()
            lifecycleScope.launch {
                val nearby = withContext(Dispatchers.IO) {
                    index?.context(section, text, page?.optBoolean("atStart") == true, page?.optBoolean("atEnd") == true) ?: text
                }
                if (web !== view || isFinishing || invalidated || chapter != section) return@launch
                setResult(RESULT_OK, result.putExtra(PdfReaderActivity.EXTRA_SELECTED_TEXT, data?.optString(0))
                    .putExtra("nearby_text", nearby))
                finish()
            }
        }
    }

    override fun onActionModeStarted(mode: android.view.ActionMode) {
        super.onActionModeStarted(mode)
        if (web == null) return
        selection.start(mode)
        mode.menu.add(0, 19303, 100, "Ask AI").setOnMenuItemClickListener {
            book?.let(::askAboutBook)
            true
        }
        WordTranslation.addAction(this, mode.menu)
        mode.menu.findItem(WordTranslation.MENU_ID)?.setOnMenuItemClickListener {
            selection.selectedText(mode, 121) { WordTranslation.show(this, it) }
            true
        }
        mode.invalidate()
        web?.postInvalidateOnAnimation()
    }

    override fun onActionModeFinished(mode: android.view.ActionMode) {
        selection.stop(mode)
        super.onActionModeFinished(mode)
    }

    private fun readerPalette(value: ReadingAppearance): EpubReaderPalette {
        val systemDark = when (appAppearance) {
            "dark" -> true
            "light" -> false
            else -> resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        return EpubReaderAppearance(theme = value.theme.lowercase(), customBackground = value.customBackground,
            customForeground = value.customForeground).palette(systemDark)
    }

    private fun configure() {
        val style = currentAppearance.validated()
        val palette = readerPalette(style)
        fun css(color: Int) = "#%06x".format(color and 0xffffff)
        val family = when (style.family) { "Mono" -> "monospace"; "Sans" -> "sans-serif"; else -> "serif" }
        web?.setBackgroundColor(palette.background)
        web?.evaluateJavascript("reader.configure(${style.fontSize},'$family','${css(palette.background)}','${css(palette.foreground)}','${style.layout.name}')", null)
    }
    override fun onKeyShortcut(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (event.isFindCommand()) finder?.let { it.open(); return true }
        return super.onKeyShortcut(keyCode, event)
    }

    private fun restoreCommand(fragment: String?) = when {
        fragment != null -> "reader.restoreFragment(${org.json.JSONObject.quote(fragment)})"
        place != null -> "reader.restoreSource(${place!!.offset},${place!!.y},$matchLength)"
        else -> "reader.restore($fraction)"
    }

    private fun navigate(index: Int, position: Double, fragment: String? = null,
                         target: ReadingPlace? = null, length: Int = 0, exact: Double? = null) {
        val chapters = prepared?.chapters ?: return
        val view = web ?: return
        if (index !in chapters.indices || invalidated) return
        val sameChapter = index == chapter && !loading
        chapter = index
        place = target
        matchLength = length
        navigationPending = true
        exactSeek = exact
        fraction = position.coerceIn(0.0, 1.0)
        if (sameChapter) {
            view.evaluateJavascript(restoreCommand(fragment), null)
        } else {
            loading = true
            pendingFragment = fragment
            view.loadUrl(chapters[index].file.toURI().toString())
        }
    }

    private fun openChapterLink(uri: Uri) {
        if (uri.scheme != "file" || !uri.authority.isNullOrBlank()) return
        val index = prepared?.chapters?.indexOfFirst { it.file.absolutePath == uri.path } ?: return
        if (index >= 0) navigate(index, 0.0, uri.fragment)
    }

    inner class Bridge {
        @JavascriptInterface fun location(value: Double, page: Int, pages: Int, anchor: Int, y: Double, moved: Boolean) {
            runOnUiThread {
                if (invalidated || loading || web == null || !value.isFinite() || !y.isFinite()) return@runOnUiThread
                val current = ReadingPlace(chapter, anchor.coerceAtLeast(0), y.coerceIn(0.0, 1.0))
                val changedPlace = place != current
                place = current
                fraction = value.coerceIn(0.0, 1.0)
                val total = prepared?.chapters?.size ?: return@runOnUiThread
                turns = PageTurns.reflow(chapter, total, pages, fraction)
                if (moved || navigationPending) {
                    savedProgress = exactSeek ?: spineProgress(chapter, fraction, total)
                    navigationPending = false
                    exactSeek = null
                    session?.checkpoint(savedProgress, current.encode(edition, savedProgress))
                } else if (changedPlace) {
                    // Same portable position. Room keeps the original modifiedAt.
                    session?.checkpoint(savedProgress, current.encode(edition, savedProgress))
                }
                val label = if (currentAppearance.columns(resources.configuration.screenWidthDp) == 2 && page < pages)
                    "Pages $page–${page + 1}" else "Page $page"
                onStatus("$label of $pages")
            }
        }
        @JavascriptInterface fun boundary(direction: Int) {
            runOnUiThread { navigate(chapter + direction, if (direction > 0) 0.0 else 1.0) }
        }
        @JavascriptInterface fun chapterLink(url: String) { runOnUiThread { openChapterLink(Uri.parse(url)) } }
        @JavascriptInterface fun tap() { runOnUiThread(onControls) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (!invalidated) {
            (currentComicPage ?: restoredComicPage)?.let { outState.putInt("reader.comic", it) }
            place?.let { outState.putString("reader.reflow", it.encode(edition, savedProgress)) }
        }
        super.onSaveInstanceState(outState)
    }
    override fun onStop(){session?.let{app.applicationScope.launch{it.flush()}};super.onStop()}
    override fun onDestroy(){selection.stop();web?.removeJavascriptInterface("nativeReader");web?.stopLoading();web?.destroy();web=null;prepared?.root?.let{root->app.applicationScope.launch{root.deleteRecursively()}};super.onDestroy()}
}
