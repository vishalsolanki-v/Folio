package com.folio.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.folio.app.core.designsystem.FolioTheme
import com.folio.app.core.designsystem.components.ConfirmDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.folio.app.core.data.Settings
import com.folio.app.feature.viewer.ViewerViewModel
import com.folio.app.navigation.FolioNavHost
import com.folio.app.navigation.Home
import com.folio.app.navigation.Viewer
import com.folio.app.navigation.Welcome
import com.folio.app.widget.HomeAction
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    /** What a widget or an app icon shortcut asked for, until it has been opened. */
    private var asked by mutableStateOf<HomeAction?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) asked = HomeAction.from(intent)
        setContent {
            FolioRoot { settings ->
                val navController = rememberNavController()
                // Someone who tapped a widget wants that, not a guide; they get it on the next plain start.
                val welcome = rememberSaveable { !settings.welcomeSeen && asked == null }
                FolioNavHost(if (welcome) Welcome else Home, navController)
                LaunchedEffect(asked) {
                    asked?.let { open(it, navController) }
                    asked = null
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        asked = HomeAction.from(intent)
    }

    /** Opens on top of what is there, so nothing unsaved is lost. A tool or file already on screen stays as it is. */
    private suspend fun open(action: HomeAction, navController: NavController) {
        if (action.route != null) return navController.navigate(action.route) { launchSingleTop = true }
        val file = (application as FolioApp).container.library.observeLastRead().first() ?: return
        val shown = navController.currentBackStackEntry?.takeIf { it.destination.hasRoute<Viewer>() }
            ?.let { it.savedStateHandle[ViewerViewModel.RECENT_KEY] ?: it.toRoute<Viewer>().uri }
        if (shown != file.uri) navController.navigate(Viewer(file.uri))
    }
}

/**
 * Where app icon shortcuts arrive. Android clears the task a shortcut opens, and with [MainActivity] there that would
 * throw away an open tool or editor. This has a task of its own, hands over and is gone before it is drawn.
 */
class ShortcutActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HomeAction.from(intent)?.let { startActivity(it.intent(this)) }
        finish()
    }
}

/** Applies the saved theme; draws nothing until settings load so the theme never flashes. */
@Composable
fun FolioRoot(content: @Composable (Settings) -> Unit) {
    val settings by appContainer().settings.settings.collectAsStateWithLifecycle(initialValue = null)
    val loaded = settings ?: return
    FolioTheme(loaded.theme) {
        Surface(Modifier.fillMaxSize()) {
            content(loaded)
            CrashPrompt()
        }
    }
}

/** After a crash, offers once to email the report; either answer deletes it from the phone. */
@Composable
private fun CrashPrompt() {
    val context = LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { report = withContext(Dispatchers.IO) { Support.CrashLog.read(context) } }
    val text = report ?: return
    fun done() {
        report = null
        Support.CrashLog.clear(context)
    }
    ConfirmDialog(
        title = "Folio closed unexpectedly",
        text = "Send a crash report by email? It opens in your email app, so you can see everything in it first. Nothing is sent otherwise.",
        confirmLabel = "Send report",
        onConfirm = { Support.CrashLog.send(context, text); done() },
        dismissLabel = "Not now",
        onDismiss = { done() },
    )
}
