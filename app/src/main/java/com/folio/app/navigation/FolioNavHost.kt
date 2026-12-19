package com.folio.app.navigation

import androidx.compose.runtime.remember
import android.os.SystemClock
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.folio.app.feature.editor.EditorScreen
import com.folio.app.feature.folder.FolderScreen
import com.folio.app.feature.home.HomeScreen
import com.folio.app.feature.settings.LicensesScreen
import com.folio.app.feature.settings.SettingsScreen
import com.folio.app.feature.tools.ExamPhotoScreen
import com.folio.app.feature.tools.ImageToolsScreen
import com.folio.app.feature.tools.ImagesToPdfScreen
import com.folio.app.feature.tools.PdfPagesScreen
import com.folio.app.feature.tools.FillSignScreen
import com.folio.app.feature.tools.PdfToImagesScreen
import com.folio.app.feature.tools.ScanScreen
import com.folio.app.feature.tools.ToolsScreen
import com.folio.app.feature.viewer.SharedFilesScreen
import com.folio.app.feature.viewer.ViewerScreen
import com.folio.app.feature.viewer.ViewerViewModel
import com.folio.app.feature.welcome.WelcomeScreen

@Composable
fun FolioNavHost(
    startDestination: Any = Home,
    navController: NavHostController = rememberNavController(),
    /** Called when the user backs out of the start destination (ExternalOpenActivity finishes). */
    onExit: () -> Unit = {},
) {
    // Keep forward navigation subtle; use a fast accelerate-out when leaving a document so Back feels instant and snappy.
    val shift = with(LocalDensity.current) { 20.dp.roundToPx() }
    val enterSpec = tween<Float>(140, easing = FastOutSlowInEasing)
    val enterSlide = tween<IntOffset>(140, easing = FastOutSlowInEasing)
    val exitFade = tween<Float>(80, easing = LinearEasing)
    val popSlide = tween<IntOffset>(100, easing = FastOutLinearInEasing)
    // A fast double tap would open the same thing twice.
    val last = remember { arrayOf<Any?>(null, 0L) }
    fun NavHostController.go(route: Any) {
        val now = SystemClock.elapsedRealtime()
        if (route == last[0] && now - (last[1] as Long) < 600) return
        last[0] = route
        last[1] = now
        navigate(route)
    }
    fun back() { if (!navController.popBackStack()) onExit() }

    NavHost(
        navController = navController,
        startDestination = startDestination,
        enterTransition = { fadeIn(enterSpec) + slideInHorizontally(enterSlide) { shift } },
        exitTransition = { fadeOut(exitFade) },
        popEnterTransition = { fadeIn(exitFade) },
        popExitTransition = { slideOutHorizontally(popSlide) { shift } + fadeOut(exitFade) },
    ) {
        composable<Welcome> {
            WelcomeScreen(
                // Opened from Settings it goes back there; on the first start there is nothing behind it.
                onDone = {
                    // A double tap runs this twice; the second must find nothing left to close.
                    if (navController.previousBackStackEntry != null) navController.popBackStack(Welcome, inclusive = true)
                    else navController.navigate(Home) { popUpTo<Welcome> { inclusive = true }; launchSingleTop = true }
                },
                onTry = { action -> action.route?.let { navController.go(it) } },
            )
        }
        composable<Home> {
            HomeScreen(
                onOpenFile = { uri -> navController.go(Viewer(uri)) },
                onEditFile = { uri -> navController.go(Editor(uri)) },
                onOpenFolder = { navController.go(it) },
                onOpenSettings = { navController.go(Settings) },
                onOpenTools = { navController.go(Tools) },
            )
        }
        composable<Folder> {
            FolderScreen(
                onBack = ::back,
                onGoToRoot = { root ->
                    navController.navigate(root) {
                        popUpTo<Home> { inclusive = false }
                        launchSingleTop = true
                    }
                },
                onOpenFolder = { navController.go(it) },
                onOpenFile = { uri -> navController.go(Viewer(uri)) },
                onFolderRemoved = { navController.popBackStack(Home, inclusive = false) },
            )
        }
        composable<Viewer> {
            ViewerScreen(onBack = ::back, onEdit = { navController.go(Editor(it)) }, onOpen = { navController.go(it) }, onExamPhoto = { navController.go(ExamPhoto(it)) }, onImageTools = { navController.go(ImageTools(it)) }, onMakePdf = { navController.go(MakePdf(it)) }, onPdfToImages = { navController.go(PdfToImages(it)) }, onPdfPages = { navController.go(PdfPages(it)) }, onFillSign = { navController.go(FillSign(it)) })
        }
        composable<Tools> { ToolsScreen(onBack = ::back, onScan = { navController.go(Scan) }, onExamPhoto = { navController.go(ExamPhoto()) }, onImageTools = { navController.go(ImageTools()) }, onMakePdf = { navController.go(MakePdf()) }, onPdfToImages = { navController.go(PdfToImages()) }, onPdfPages = { navController.go(PdfPages()) }, onFillSign = { navController.go(FillSign()) }) }
        composable<Scan> { ScanScreen(onBack = ::back, onOpenFile = { navController.go(Viewer(it)) }) }
        composable<ExamPhoto> { ExamPhotoScreen(onBack = ::back, onOpenFile = { navController.go(Viewer(it)) }) }
        composable<ImageTools> { ImageToolsScreen(onBack = ::back) }
        composable<MakePdf> { ImagesToPdfScreen(onBack = ::back, onOpenFile = { navController.go(Viewer(it)) }) }
        composable<PdfToImages> { PdfToImagesScreen(onBack = ::back) }
        composable<FillSign> { FillSignScreen(onBack = ::back, onOpenFile = { navController.go(Viewer(it)) }) }
        composable<PdfPages> { PdfPagesScreen(onBack = ::back, onOpenFile = { navController.go(Viewer(it)) }) }
        composable<Editor> {
            EditorScreen(
                onClose = ::back,
                onSaved = { navController.previousBackStackEntry?.savedStateHandle?.set(ViewerViewModel.RELOAD_KEY, System.currentTimeMillis()) },
            )
        }
        composable<SharedFiles> { entry -> SharedFilesScreen(entry.toRoute(), onBack = ::back, onOpen = { navController.go(it) }) }
        composable<Settings> { SettingsScreen(onBack = ::back, onOpenLicenses = { navController.go(Licenses) }, onOpenWelcome = { navController.go(Welcome) }) }
        composable<Licenses> { LicensesScreen(onBack = ::back) }
    }
}
