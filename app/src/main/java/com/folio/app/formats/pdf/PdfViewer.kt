package com.folio.app.formats.pdf

import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import java.io.FileNotFoundException
import android.content.Context
import android.graphics.Bitmap
import android.print.PrintDocumentAdapter
import android.util.LruCache
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.folio.app.R
import com.folio.app.core.designsystem.LocalFolioDark
import com.folio.app.core.designsystem.Paper
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.colors
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.model.FileFamily
import com.folio.app.core.model.OpenedFile
import com.folio.app.core.viewer.FormatViewer
import com.folio.app.core.viewer.ViewerError
import com.folio.app.core.viewer.ViewerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** PDF through PDFium (plan M9): continuous pages, pinch zoom with sharp re-render, search with highlights, passwords. */
object PdfViewer : FormatViewer {
    override val families = setOf(FileFamily.PDF)
    override val supportsSearch = true
    override val supportsPaper = true
    override val supportsBookmarks = true
    const val TRIM = "Trim margins"

    override fun toggles(file: OpenedFile) = listOf(TRIM)

    override fun printJob(context: Context, file: OpenedFile): PrintDocumentAdapter = PdfPrintAdapter(context, file.uri, file.name)

    @Composable
    override fun Content(file: OpenedFile, state: ViewerState, onTap: () -> Unit, modifier: Modifier) {
        val context = LocalContext.current
        val key = file.uri.toString()
        var attempt by remember(key) { mutableIntStateOf(0) }
        var load by remember(key) { mutableStateOf<PdfLoad>(PdfLoad.Loading) }

        LaunchedEffect(key, attempt) {
            load = PdfLoad.Loading
            load = try {
                PdfLoad.Ready(PdfDocumentHandle.open(context, file.uri, PdfPasswords[key]))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfDocumentHandle.NeedsPassword) {
                if (e.wrongPassword) PdfPasswords.forget(key)
                PdfLoad.Locked(wrong = e.wrongPassword)
            } catch (_: OutOfMemoryError) {
                PdfLoad.Failed("This file is too large to preview on this phone.")
            } catch (_: FileNotFoundException) {
                PdfLoad.Failed("This file is no longer available.")
            } catch (_: SecurityException) {
                PdfLoad.Failed("Folio may no longer open this file. Open it again from the app it came from.")
            } catch (_: Throwable) {
                PdfLoad.Failed("This file looks damaged, so Folio can't show it.")
            }
        }

        when (val l = load) {
            PdfLoad.Loading -> LoadingSkeleton(modifier)
            is PdfLoad.Failed -> ViewerError(l.message, modifier)
            is PdfLoad.Locked -> PasswordPrompt(l.wrong, modifier) { password ->
                PdfPasswords[key] = password
                attempt++
            }
            is PdfLoad.Ready -> {
                DisposableEffect(l.handle) { onDispose { l.handle.close() } }
                LaunchedEffect(l.handle) {
                    state.infoExtras = l.handle.info()
                    // A damaged outline is no reason not to show the pages.
                    state.contents = try { l.handle.contents() } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                }
                PdfPages(l.handle, state, onTap, modifier)
            }
        }
    }
}

private sealed interface PdfLoad {
    data object Loading : PdfLoad
    class Ready(val handle: PdfDocumentHandle) : PdfLoad
    class Locked(val wrong: Boolean) : PdfLoad
    class Failed(val message: String) : PdfLoad
}

private const val MAX_ZOOM = 4f
private const val MEASURE_AHEAD = 12 // pages each way
private const val MAX_RENDER_WIDTH = 4096
internal const val MAX_RENDER_PIXELS = 8_000_000 // ~32 MB per page bitmap; zoomed pages above this get slightly soft

@OptIn(FlowPreview::class)
@Composable
private fun PdfPages(handle: PdfDocumentHandle, state: ViewerState, onTap: () -> Unit, modifier: Modifier) {
    val dark = LocalFolioDark.current
    val paper = state.paper
    val filter = remember(paper, dark) { paperFilter(paper, dark) }
    val placeholder = if (filter == null) Color.White else paper.colors(dark).background
    val backdrop = if (dark) Color(0xFF0F0F0E) else Color(0xFFF3F1EC)
    val accent = MaterialTheme.colorScheme.tertiary
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = state.page.coerceIn(handle.pages.indices))
    val cache = remember(handle) {
        object : LruCache<Long, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
            override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
        }
    }
    DisposableEffect(cache) { onDispose { cache.evictAll() } }

    var zoom by remember(handle) { mutableFloatStateOf(1f) }
    var panX by remember(handle) { mutableFloatStateOf(0f) }
    var panY by remember(handle) { mutableFloatStateOf(0f) }
    // The zoom pages are rendered for; follows [zoom] once a pinch has settled.
    var renderZoom by remember(handle) { mutableFloatStateOf(1f) }
    LaunchedEffect(handle) {
        snapshotFlow { zoom }.debounce(250).distinctUntilChanged().collect { renderZoom = it }
    }

    // Search: one pass over all pages, then highlight every hit and scroll to the current one.
    var matches by remember(handle) { mutableStateOf<List<PdfMatch>>(emptyList()) }
    LaunchedEffect(handle, state.query) {
        val query = state.query
        if (query.isBlank()) {
            matches = emptyList()
            state.matchCount = 0
            return@LaunchedEffect
        }
        delay(300)
        state.searching = true
        try { matches = handle.search(query) } finally { state.searching = false }
        state.matchCount = matches.size
        if (state.matchIndex >= matches.size) state.matchIndex = 0
    }
    val current = matches.getOrNull(state.matchIndex)

    // Page pill: the page under the top quarter of the screen (so a page you just jumped to counts).
    val centerPage by remember(listState) {
        derivedStateOf {
            // A page that starts at the top is the one jumped to, however short it is.
            if (listState.firstVisibleItemScrollOffset <= 8) return@derivedStateOf listState.firstVisibleItemIndex
            val info = listState.layoutInfo
            val middle = info.viewportStartOffset + (info.viewportEndOffset - info.viewportStartOffset) / 4
            info.visibleItemsInfo.firstOrNull { it.offset <= middle && it.offset + it.size >= middle }?.index
                ?: listState.firstVisibleItemIndex
        }
    }
    DisposableEffect(Unit) { onDispose { state.pageLabel = null; state.pageLabelResting = false } }
    // The page pill covers text, so it steps aside when scrolling stops. It stays for TalkBack and other services.
    val context = LocalContext.current
    LaunchedEffect(listState) {
        val services = context.getSystemService(AccessibilityManager::class.java)
        snapshotFlow { listState.isScrollInProgress }.collectLatest { scrolling ->
            if (!scrolling) delay(2_000)
            state.pageLabelResting = !scrolling && services?.isEnabled != true
        }
    }
    // On unless turned off: printed margins only make the text smaller on a phone.
    LaunchedEffect(Unit) { if (PdfViewer.TRIM !in state.toggles) state.toggles[PdfViewer.TRIM] = true }
    val trim = state.toggles[PdfViewer.TRIM] != false
    var documentCrop by remember(handle) { mutableStateOf<PageCrop?>(null) }
    // Each page's own content area: as tall as its content, and wider than the document's trim if it needs to be, so
    // nothing is ever cut off.
    val pageCrops = remember(handle) { mutableStateMapOf<Int, PageCrop>() }
    LaunchedEffect(handle, trim) {
        if (trim && documentCrop == null) documentCrop = runCatching { handle.documentCrop() }.onFailure { if (it is CancellationException) throw it }.getOrDefault(PageCrop.Full)
    }
    val shown = !trim || documentCrop != null // false while only the skeleton is on screen
    LaunchedEffect(centerPage, handle, shown) {
        if (!shown) return@LaunchedEffect
        state.page = centerPage
        state.pageCount = handle.pages.size
        state.pageLabel = "${centerPage + 1} / ${handle.pages.size}"
    }
    suspend fun measure(page: Int) { if (trim && page !in pageCrops) pageCrops[page] = handle.ownCrop(page) }
    // Measure the pages around the one on screen, nearest first, so they have their height before they scroll into view.
    LaunchedEffect(handle, trim, documentCrop != null) {
        if (!trim || documentCrop == null) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }.collectLatest { start ->
            (start - MEASURE_AHEAD..start + MEASURE_AHEAD).filter { it in handle.pages.indices }.sortedBy { abs(it - start) }.forEach { measure(it) }
        }
    }
    fun cropOf(page: Int): PageCrop = documentCrop?.takeIf { trim }?.let { all -> pageCrops[page]?.within(all) ?: all } ?: PageCrop.Full
    LaunchedEffect(state.jumpToPage) {
        state.jumpToPage?.coerceIn(0, handle.pages.lastIndex)?.let { page ->
            measure(page)
            listState.scrollToItem(page)
            panY = Float.MAX_VALUE // zoomed in, show the top of it; kept within the limits where it is used
        }
        state.jumpToPage = null
    }

    if (!shown) {
        LoadingSkeleton(modifier) // a few thumbnail renders; avoids showing pages that then jump to a new size
        return
    }

    BoxWithConstraints(modifier.clipToBounds().background(backdrop)) {
        val density = LocalDensity.current
        val pageGap = 8.dp
        val widthPx = constraints.maxWidth
        val viewportHeight = constraints.maxHeight
        val pageWidthPx = with(density) { (maxWidth - Spacing.sm * 2).roundToPx() }.coerceAtLeast(1)

        LaunchedEffect(current) {
            val match = current ?: return@LaunchedEffect
            measure(match.page) // its height decides where the hit is
            val crop = cropOf(match.page)
            val pageHeight = pageWidthPx / handle.pages[match.page].aspect(crop)
            val top = ((match.rects.minOfOrNull { it.top } ?: 0f) - crop.top) / crop.height
            listState.scrollToItem(match.page, (top * pageHeight - viewportHeight / 3f).toInt().coerceAtLeast(0))
            if (zoom > 1f) { // bring the hit to the middle, and to the same height it has without zoom
                val rect = match.rects.firstOrNull() ?: return@LaunchedEffect
                val x = (widthPx - pageWidthPx) / 2f + (rect.centerX() - crop.left) / crop.width * pageWidthPx
                panX = ((widthPx / 2f - x) * zoom).coerceIn(-maxPan(widthPx, zoom), maxPan(widthPx, zoom))
                panY = viewportHeight / 6f * (zoom - 1)
            }
        }
        // The list itself ends where its first and last page do. Zoomed in, only the middle of it is on screen, so
        // what it can't scroll any further moves the picture instead, until the very edge is in view.
        val edges = remember(listState, viewportHeight) {
            object : NestedScrollConnection {
                private fun move(by: Float): Float {
                    val limit = maxPan(viewportHeight, zoom)
                    val now = panY.coerceIn(-limit, limit)
                    val next = (now + by * zoom).coerceIn(-limit, limit)
                    panY = next
                    return (next - now) / zoom
                }
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (zoom <= 1f || panY * available.y >= 0) return Offset.Zero
                    val back = available.y.coerceIn(-abs(panY) / zoom, abs(panY) / zoom) // to the middle first
                    return Offset(0f, move(back))
                }
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                    if (zoom <= 1f || available.y == 0f) Offset.Zero else Offset(0f, move(available.y))
            }
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = Spacing.sm, end = Spacing.sm, top = Spacing.sm, bottom = 80.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(pageGap),
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(edges)
                .pinchToZoom(widthPx, viewportHeight, { zoom }, { z, x, y -> zoom = z; panX = x; panY = y }, { panX }, { panY })
                .pointerInput(onTap) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { tap ->
                            // Toggle 1x <-> 2.5x around the tapped point.
                            if (zoom > 1.01f) {
                                zoom = 1f; panX = 0f; panY = 0f
                            } else {
                                zoom = 2.5f
                                panX = ((widthPx / 2f - tap.x) * (zoom - 1)).coerceIn(-maxPan(widthPx, zoom), maxPan(widthPx, zoom))
                                panY = ((viewportHeight / 2f - tap.y) * (zoom - 1)).coerceIn(-maxPan(viewportHeight, zoom), maxPan(viewportHeight, zoom))
                            }
                        },
                    )
                }
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = panX
                    translationY = panY.coerceIn(-maxPan(viewportHeight, zoom), maxPan(viewportHeight, zoom))
                },
        ) {
            itemsIndexed(handle.pages, key = { index, _ -> index }) { index, size ->
                PdfPage(
                    handle = handle,
                    index = index,
                    size = size,
                    crop = cropOf(index),
                    baseWidthPx = pageWidthPx,
                    renderZoom = renderZoom,
                    cache = cache,
                    filter = filter,
                    placeholder = placeholder,
                    pageMatches = matches.filter { it.page == index },
                    current = current,
                    accent = accent,
                )
            }
        }
    }
}

@Composable
private fun PdfPage(
    handle: PdfDocumentHandle,
    index: Int,
    size: PageSize,
    crop: PageCrop,
    baseWidthPx: Int,
    renderZoom: Float,
    cache: LruCache<Long, Bitmap>,
    filter: ColorFilter?,
    placeholder: Color,
    pageMatches: List<PdfMatch>,
    current: PdfMatch?,
    accent: Color,
) {
    // The bitmap is always the whole page; a trimmed page needs a wider one to stay as sharp.
    val targetWidth = renderWidth((baseWidthPx / crop.width).toInt(), renderZoom, size)
    val cacheKey = index.toLong() shl 32 or targetWidth.toLong()
    // Keep showing the last bitmap (e.g. the 1x one) until a sharper one for the new zoom is ready.
    var bitmap by remember(handle, index) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(handle, index, targetWidth) {
        val cached = cache.get(cacheKey)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        val rendered = runCatching { handle.render(index, targetWidth) }.getOrNull() ?: return@LaunchedEffect
        cache.put(cacheKey, rendered)
        bitmap = rendered
    }
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(size.aspect(crop))
            .clipToBounds()
            .background(placeholder)
            .semantics { contentDescription = "Page ${index + 1}" },
    ) {
        bitmap?.let {
            val image = remember(it) { it.asImageBitmap() }
            Canvas(Modifier.fillMaxSize()) {
                val scale = Size(this.size.width / crop.width, this.size.height / crop.height)
                drawImage(
                    image,
                    dstOffset = IntOffset((-crop.left * scale.width).roundToInt(), (-crop.top * scale.height).roundToInt()),
                    dstSize = IntSize(scale.width.roundToInt(), scale.height.roundToInt()),
                    colorFilter = filter,
                )
            }
        }
        if (pageMatches.isNotEmpty()) {
            Canvas(Modifier.fillMaxSize()) {
                pageMatches.forEach { match ->
                    val color = accent.copy(alpha = if (match === current) 0.45f else 0.2f)
                    match.rects.forEach { r ->
                        val w = this.size.width / crop.width
                        val h = this.size.height / crop.height
                        drawRect(color, Offset((r.left - crop.left) * w, (r.top - crop.top) * h), Size(r.width() * w, r.height() * h))
                    }
                }
            }
        }
    }
}

/**
 * Width to render a page at for [zoom], capped at every zoom so one page bitmap stays under [MAX_RENDER_PIXELS].
 * Tall pages (receipts, web pages saved as one page) get a narrower, slightly soft bitmap instead of crashing the
 * app with "Canvas: trying to draw too large bitmap".
 */
internal fun renderWidth(baseWidth: Int, zoom: Float, size: PageSize): Int {
    val byPixels = sqrt(MAX_RENDER_PIXELS * size.aspect).toInt().coerceAtLeast(1)
    if (zoom < 1.2f) return minOf(baseWidth, byPixels)
    val wanted = (baseWidth * zoom).toInt().coerceAtMost(MAX_RENDER_WIDTH)
    // Round down to 256 px steps so small zoom changes reuse the same cached render.
    return minOf((wanted / 256 * 256).coerceAtLeast(baseWidth), byPixels)
}

/** How far a picture as large as the screen can move at [zoom] before its edge comes in. */
private fun maxPan(side: Int, zoom: Float) = side * (zoom - 1) / 2f

/**
 * Two-finger pinch zooms the whole page column around the pinch point, and one finger pans sideways
 * while zoomed. Watches the Initial pass so it sees touches before the list; it only consumes multi-touch, so
 * one-finger vertical scrolling stays with the list.
 */
private fun Modifier.pinchToZoom(widthPx: Int, heightPx: Int, zoom: () -> Float, onChange: (zoom: Float, panX: Float, panY: Float) -> Unit, panX: () -> Float, panY: () -> Float) =
    pointerInput(widthPx, heightPx) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val pressed = event.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    val oldZoom = zoom()
                    val newZoom = (oldZoom * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                    val centroid = event.calculateCentroid(useCurrent = true)
                    // Keep the content under the pinch centre where it is: x' = c - (c - x) * new/old.
                    fun anchored(pan: Float, at: Float, side: Int): Float {
                        val fromCenter = at - side / 2f
                        return ((pan.coerceIn(-maxPan(side, oldZoom), maxPan(side, oldZoom)) - fromCenter) * (newZoom / oldZoom) + fromCenter).coerceIn(-maxPan(side, newZoom), maxPan(side, newZoom))
                    }
                    onChange(newZoom, anchored(panX(), centroid.x, widthPx), anchored(panY(), centroid.y, heightPx))
                    event.changes.forEach { it.consume() }
                } else if (pressed.size == 1 && zoom() > 1f) {
                    val dx = pressed[0].positionChange().x
                    onChange(zoom(), (panX() + dx).coerceIn(-maxPan(widthPx, zoom()), maxPan(widthPx, zoom())), panY())
                }
            } while (event.changes.any { it.pressed })
        }
    }

/**
 * Paper themes for rendered pages: remaps white paper / black ink to the paper's own background and ink colours,
 * channel by channel (out = ink + (bg - ink) * in). Light paper needs no filter.
 */
private fun paperFilter(paper: Paper, dark: Boolean): ColorFilter? {
    if (paper == Paper.Light || paper == Paper.Auto) return null
    val resolved = paper
    val (bg, ink) = resolved.colors(dark)
    val m = floatArrayOf(
        bg.red - ink.red, 0f, 0f, 0f, ink.red * 255,
        0f, bg.green - ink.green, 0f, 0f, ink.green * 255,
        0f, 0f, bg.blue - ink.blue, 0f, ink.blue * 255,
        0f, 0f, 0f, 1f, 0f,
    )
    return ColorFilter.colorMatrix(ColorMatrix(m))
}

@Composable
internal fun PasswordPrompt(wrong: Boolean, modifier: Modifier, onOpen: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    // imePadding keeps the field and Open button above the keyboard.
    Box(modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(Spacing.lg))
            Text("This PDF is password protected", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Spacing.lg))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                isError = wrong,
                supportingText = if (wrong) ({ Text("Wrong password") }) else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (password.isNotEmpty()) onOpen(password) }),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.md))
            PillButton("Open", onClick = { onOpen(password) }, enabled = password.isNotEmpty())
        }
    }
}
