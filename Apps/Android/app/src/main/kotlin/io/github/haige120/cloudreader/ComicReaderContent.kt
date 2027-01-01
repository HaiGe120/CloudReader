package io.github.haige120.cloudreader

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.haige120.cloudreader.core.application.ReaderLayout
import io.github.haige120.cloudreader.core.application.ReadingAppearance
import io.github.haige120.cloudreader.core.application.comicSpread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

/** The active item is always the first page of its spread. Scroll tracks the page nearest the viewport center. */
@Composable
internal fun ComicReaderContent(
    images: List<File>, appearance: ReadingAppearance, widthDp: Int,
    initialPage: Int, requestedPage: Int?, onRequestHandled: () -> Unit,
    onPage: (Int) -> Unit, onTap: () -> Unit, modifier: Modifier = Modifier, onReady: () -> Unit = {},
) {
    val report by rememberUpdatedState(onPage)
    val columns = appearance.columns(widthDp)
    key(appearance.layout, columns) {
        if (appearance.layout == ReaderLayout.SCROLL) {
            val list = rememberLazyListState(initialFirstVisibleItemIndex = initialPage)
            LaunchedEffect(list) {
                snapshotFlow {
                    val layout = list.layoutInfo
                    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                    layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
                }.filterNotNull().collect { report(it) }
            }
            LaunchedEffect(requestedPage) {
                requestedPage?.let { list.scrollToItem(it); onRequestHandled() }
            }
            LazyColumn(modifier, state = list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(images.size) { index -> ComicImage(images[index], index, onTap, Modifier.fillParentMaxSize(), onReady) }
            }
        } else {
            val pager = rememberPagerState(initialPage = initialPage / columns) { (images.size + columns - 1) / columns }
            LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect { report(it * columns) } }
            LaunchedEffect(requestedPage) {
                requestedPage?.let { pager.scrollToPage(it / columns); onRequestHandled() }
            }
            HorizontalPager(pager, modifier) { spread ->
                val pages = comicSpread(spread * columns, images.size, appearance, widthDp)
                Row(Modifier.fillMaxSize()) {
                    pages.forEach { index ->
                        ComicImage(images[index], index, onTap, Modifier.weight(1f).fillMaxHeight(), onReady)
                    }
                    if (columns == 2 && pages.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

internal fun comicSampleSize(width: Int, height: Int): Int {
    require(width > 0 && height > 0 && width.toLong() * height <= 256_000_000L) { "Invalid or oversized comic image" }
    // BitmapFactory rounds inSampleSize down to a power of two.
    var sample = 1
    while (maxOf(width, height) > 2048L * sample) sample *= 2
    return sample
}

@Composable
private fun ComicImage(file: File, index: Int, onTap: () -> Unit, modifier: Modifier, onReady: () -> Unit) {
    var retry by remember(file) { mutableIntStateOf(0) }
    val image by produceState<Result<android.graphics.Bitmap>?>(null, file, retry) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                val options = BitmapFactory.Options().apply { inSampleSize = comicSampleSize(bounds.outWidth, bounds.outHeight) }
                BitmapFactory.decodeFile(file.path, options) ?: error("Could not open this image")
            }
        }
    }
    LaunchedEffect(image) { if (image?.isSuccess == true) onReady() }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    var pan by remember(file) { mutableStateOf(Offset.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val tap by rememberUpdatedState(onTap)
    val transform = rememberTransformableState { centroid, zoom, delta, _ ->
        val before = scale
        scale = (scale * zoom).coerceIn(1f, 5f)
        val x = viewport.width * (scale - 1f) / 2
        val y = viewport.height * (scale - 1f) / 2
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        val anchor = if (centroid.isSpecified) centroid - center - pan else Offset.Zero
        val target = pan + delta + anchor * (1f - scale / before)
        pan = Offset(target.x.coerceIn(-x, x), target.y.coerceIn(-y, y))
    }
    Box(modifier.clipToBounds().onSizeChanged { viewport = it }
        .pointerInput(file) { detectTapGestures(onTap = { tap() }, onDoubleTap = {
            scale = if (scale > 1f) 1f else 2f
            pan = Offset.Zero
        }) }
        .transformable(transform, canPan = { scale > 1f }), contentAlignment = Alignment.Center,
    ) {
        val bitmap = image?.getOrNull()
        when {
            bitmap != null -> Image(bitmap.asImageBitmap(), contentDescription = "Comic page ${index + 1}",
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = pan.x; translationY = pan.y
                })
            image == null -> CircularProgressIndicator()
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Could not open page ${index + 1}.")
                TextButton(onClick = { retry++ }) { Text("Try again") }
            }
        }
    }
}
