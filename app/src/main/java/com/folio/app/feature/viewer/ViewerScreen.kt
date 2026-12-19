package com.folio.app.feature.viewer

import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import android.app.Activity
import android.print.PrintManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.ErrorState
import com.folio.app.core.designsystem.components.FindBar
import com.folio.app.core.designsystem.components.FloatingPill
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.IconAction
import com.folio.app.core.designsystem.components.LoadingSkeleton
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.files.Sharing
import com.folio.app.core.model.FileFamily
import com.folio.app.core.model.OpenedFile
import com.folio.app.core.viewer.FormatViewer
import com.folio.app.core.viewer.LocalViewerActions
import com.folio.app.core.viewer.ViewerActions
import com.folio.app.core.viewer.ViewerState
import com.folio.app.navigation.Viewer

private enum class ViewerSheet { More, Info, Bookmarks }

/** One screen for every format (plan §2.3): top bar or find bar, the format's content, page and edit pills, sheets. */
@Composable
fun ViewerScreen(onBack: () -> Unit, onEdit: (String) -> Unit, onOpen: (Viewer) -> Unit, onExamPhoto: (String) -> Unit, onImageTools: (String) -> Unit, onMakePdf: (String) -> Unit, onPdfToImages: (String) -> Unit, onPdfPages: (String) -> Unit, onFillSign: (String) -> Unit = {}) {
    val container = appContainer()
    val vm: ViewerViewModel = viewModel { ViewerViewModel(container, createSavedStateHandle()) }
    val ui by vm.state.collectAsStateWithLifecycle()

    when (val s = ui) {
        ViewerUiState.Loading -> Column(Modifier.fillMaxSize()) {
            FolioTopBar("", onBack = onBack)
            LoadingSkeleton()
        }
        is ViewerUiState.Unavailable -> Column(Modifier.fillMaxSize()) {
            FolioTopBar("", onBack = onBack)
            ErrorState(s.message) {
                if (vm.route.record) PillButton("Remove from recents", { vm.removeFromRecents(onBack) }, style = PillStyle.Tonal)
                PillButton("Go back", onBack, style = PillStyle.Outline)
            }
        }
        is ViewerUiState.Ready -> ReadyViewer(vm, s.file, s.viewer, onBack, onEdit, onOpen, onExamPhoto, onImageTools, onMakePdf, onPdfToImages, onPdfPages, onFillSign)
    }
}

/** Some phones draw Android's three buttons with nothing behind them, and white ones vanish on a white page. */
@Composable
private fun BoxScope.NavigationButtonsBackdrop() {
    val bars = WindowInsets.navigationBars.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val colour = MaterialTheme.colorScheme.background.copy(alpha = 0.92f)
    // Below, or at one side when the phone is turned. Thin bars belong to gestures and have no buttons.
    for ((size, side) in listOf(bars.calculateBottomPadding() to Alignment.BottomCenter, bars.calculateStartPadding(direction) to Alignment.CenterStart, bars.calculateEndPadding(direction) to Alignment.CenterEnd)) {
        if (size < 40.dp) continue
        Box((if (side == Alignment.BottomCenter) Modifier.fillMaxWidth().height(size) else Modifier.fillMaxHeight().width(size)).align(side).background(colour))
    }
}

@Composable
private fun ReadyViewer(
    vm: ViewerViewModel,
    file: OpenedFile,
    viewer: FormatViewer,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onOpen: (Viewer) -> Unit,
    onExamPhoto: (String) -> Unit,
    onImageTools: (String) -> Unit,
    onMakePdf: (String) -> Unit,
    onPdfToImages: (String) -> Unit,
    onPdfPages: (String) -> Unit,
    onFillSign: (String) -> Unit,
) {
    val context = LocalContext.current
    val state = vm.viewerState
    val pinned by vm.pinned.collectAsStateWithLifecycle()
    val reload by vm.reloadToken.collectAsStateWithLifecycle()
    val canRename by vm.canRename.collectAsStateWithLifecycle()
    val renameError by vm.renameError.collectAsStateWithLifecycle()
    val renameCompleted by vm.renameCompleted.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val keyKnown by vm.canBookmark.collectAsStateWithLifecycle()
    val canBookmark = keyKnown && viewer.supportsBookmarks && state.pageLabel != null
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // Offered for a while after a document opened where it was left.
    var startOver by rememberSaveable { mutableStateOf(state.resumed) }
    LaunchedEffect(startOver, state.pageLabel != null) {
        val services = context.getSystemService(AccessibilityManager::class.java)
        if (!startOver || state.pageLabel == null || services?.isEnabled == true) return@LaunchedEffect
        delay(6_000)
        startOver = false
    }
    var finding by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf<ViewerSheet?>(null) }
    var pageDialog by rememberSaveable { mutableStateOf(false) }
    var renameDialog by rememberSaveable { mutableStateOf(false) }
    val printJob = remember(viewer, file) { viewer.printJob(context, file) }
    // Only offered when an installed browser accepts this type (checked once per file, off the main thread).
    val browser by produceState<android.content.Intent?>(null, file.uri) {
        value = withContext(Dispatchers.IO) { Sharing.browserFor(context, file.uri, file.mime) }
    }
    LaunchedEffect(renameCompleted) { if (renameCompleted > 0) renameDialog = false }

    fun closeFind() {
        finding = false
        state.query = ""
    }
    fun toggleBookmark() {
        val page = state.page
        scope.launch {
            val removed = vm.toggleBookmark(page)
            snackbar.currentSnackbarData?.dismiss()
            val answer = if (removed == null) snackbar.showSnackbar("Page ${page + 1} bookmarked", "Show all", duration = SnackbarDuration.Short)
            else snackbar.showSnackbar("Bookmark removed", "Undo", duration = SnackbarDuration.Short)
            if (answer != SnackbarResult.ActionPerformed) return@launch
            if (removed == null) sheet = ViewerSheet.Bookmarks else vm.restoreBookmark(removed)
        }
    }
    BackHandler(enabled = finding, onBack = ::closeFind)
    SystemBarsHidden(state.immersive)

    val actions = remember(file) {
        ViewerActions(
            openWithAnotherApp = { Sharing.openWith(context, file.uri, file.mime) },
            showInfo = { sheet = ViewerSheet.Info },
            openAsText = if (vm.canOpenAsText) ({ onOpen(vm.route.copy(uri = vm.currentUri.value, asText = true, record = false)) }) else null,
            openFile = { uri, source -> onOpen(Viewer(uri, source = source, record = false)) },
        )
    }

    CompositionLocalProvider(LocalViewerActions provides actions) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            AnimatedVisibility(!state.immersive, enter = fadeIn(tween(200)), exit = fadeOut(tween(200))) {
                if (finding) {
                    FindBar(
                        query = state.query,
                        onQueryChange = { state.query = it; state.matchIndex = 0 },
                        matchIndex = state.matchIndex,
                        matchCount = state.matchCount,
                        onPrevious = { if (state.matchCount > 0) state.matchIndex = (state.matchIndex - 1 + state.matchCount) % state.matchCount },
                        onNext = { if (state.matchCount > 0) state.matchIndex = (state.matchIndex + 1) % state.matchCount },
                        onClose = ::closeFind,
                        modifier = Modifier.statusBarsPadding(),
                        searching = state.searching,
                    )
                } else {
                    FolioTopBar(file.name, onBack = onBack, onTitleClick = { sheet = ViewerSheet.Info }) {
                        if (viewer.supportsSearch) IconAction(R.drawable.ic_search, "Find in file", { finding = true })
                        if (canBookmark) {
                            val marked = bookmarks.any { it.page == state.page }
                            IconAction(
                                if (marked) R.drawable.ic_bookmark_filled else R.drawable.ic_bookmark,
                                if (marked) "Remove bookmark from page ${state.page + 1}" else "Bookmark page ${state.page + 1}",
                                ::toggleBookmark,
                            )
                        }
                        IconAction(R.drawable.ic_more_vert, "More options", { sheet = ViewerSheet.More })
                    }
                }
            }
            Box(Modifier.weight(1f)) {
                key(reload) {
                    viewer.Content(file, state, onTap = { state.immersive = !state.immersive }, modifier = Modifier.fillMaxSize())
                }
                if (!state.immersive) NavigationButtonsBackdrop()
                ViewerPills(
                    state,
                    canEdit = viewer.canEdit(file) && state.editBlockedReason == null,
                    onPage = { pageDialog = true },
                    onEdit = { onEdit(vm.currentUri.value) },
                    onStartOver = ({ startOver = false; state.jumpToPage = 0 }).takeIf { startOver && state.page > 0 },
                )
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
            }
        }
    }

    when (sheet) {
        ViewerSheet.More -> MoreSheet(
            file = file,
            paper = state.paper.takeIf { viewer.supportsPaper },
            pinned = pinned.takeIf { vm.route.record },
            canPrint = printJob != null,
            canRename = canRename,
            toggles = viewer.toggles(file).map { it to (state.toggles[it] == true) },
            editBlockedReason = state.editBlockedReason,
            onShare = { Sharing.share(context, file.uri, file.mime, file.name) },
            onOpenInBrowser = browser?.let { intent ->
                {
                    if (!Sharing.openInBrowser(context, intent)) {
                        android.widget.Toast.makeText(context, "The browser couldn't open this file", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onOpenWith = actions.openWithAnotherApp,
            onGoToPage = ({ pageDialog = true }).takeIf { state.pageLabel != null },
            onBookmarks = ({ sheet = ViewerSheet.Bookmarks }).takeIf { canBookmark },
            hasContents = state.contents.isNotEmpty(),
            // file.uri, not currentUri: when the original is gone this is the private copy that can still be read.
            onExamPhoto = ({ onExamPhoto(file.uri.toString()) }).takeIf { file.family == FileFamily.IMAGE && file.mime != "image/svg+xml" },
            onImageTools = ({ onImageTools(file.uri.toString()) }).takeIf { file.family == FileFamily.IMAGE && file.mime != "image/svg+xml" },
            onMakePdf = ({ onMakePdf(file.uri.toString()) }).takeIf { file.family == FileFamily.IMAGE && file.mime != "image/svg+xml" },
            onPdfToImages = ({ onPdfToImages(file.uri.toString()) }).takeIf { file.family == FileFamily.PDF },
            onPdfPages = ({ onPdfPages(file.uri.toString()) }).takeIf { file.family == FileFamily.PDF },
            onFillSign = ({ onFillSign(file.uri.toString()) }).takeIf { file.family == FileFamily.PDF },
            onRename = { renameDialog = true },
            onPrint = { printJob?.let { context.getSystemService(PrintManager::class.java).print(file.name, it, null) } },
            onPaper = { state.paper = it },
            onToggle = { label -> state.toggles[label] = state.toggles[label] != true },
            onTogglePin = vm::togglePin,
            onInfo = { sheet = ViewerSheet.Info },
            onDismiss = { if (sheet == ViewerSheet.More) sheet = null },
        )
        ViewerSheet.Info -> FileInfoSheet(file, { vm.lastModified(file) }, state.infoExtras, onDismiss = { sheet = null })
        ViewerSheet.Bookmarks -> BookmarksSheet(
            bookmarks, state.contents, state.page,
            onJump = { state.jumpToPage = it },
            onName = vm::nameBookmark,
            onRemove = vm::removeBookmark,
            onRestore = vm::restoreBookmark,
            onDismiss = { if (sheet == ViewerSheet.Bookmarks) sheet = null },
        )
        null -> Unit
    }
    val label = state.pageLabel
    if (pageDialog && label != null) PageJumpDialog(label, onJump = { state.jumpToPage = it }, onDismiss = { pageDialog = false })
    if (renameDialog) RenameDialog(file.name, renameError, onConfirm = { vm.rename(it) }, onDismiss = { renameDialog = false })
}

@Composable
private fun BoxScope.ViewerPills(
    state: ViewerState,
    canEdit: Boolean,
    onPage: () -> Unit,
    onEdit: () -> Unit,
    onStartOver: (() -> Unit)?,
) {
    val label = state.pageLabel
    val pillModifier = Modifier.navigationBarsPadding().padding(Spacing.lg)
    AnimatedVisibility(!state.immersive && label != null && !state.pageLabelResting, Modifier.align(Alignment.BottomStart), enter = fadeIn(), exit = fadeOut()) {
        FloatingPill(label.orEmpty(), onPage, pillModifier)
    }
    AnimatedVisibility(!state.immersive && canEdit, Modifier.align(Alignment.BottomEnd), enter = fadeIn(), exit = fadeOut()) {
        FloatingPill("Edit", onEdit, pillModifier, icon = R.drawable.ic_edit)
    }
    AnimatedVisibility(!state.immersive && label != null && onStartOver != null, Modifier.align(Alignment.BottomEnd), enter = fadeIn(), exit = fadeOut()) {
        FloatingPill("Back to page 1", { onStartOver?.invoke() }, pillModifier)
    }
}

/** Immersive reading: hide status and navigation bars; a swipe from the edge shows them briefly. */
@Composable
private fun SystemBarsHidden(hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(hidden) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) controller?.hide(WindowInsetsCompat.Type.systemBars()) else controller?.show(WindowInsetsCompat.Type.systemBars())
        onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
