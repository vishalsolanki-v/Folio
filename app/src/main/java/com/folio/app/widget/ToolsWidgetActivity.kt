package com.folio.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.folio.app.FolioApp
import com.folio.app.FolioRoot
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.PillButton
import kotlinx.coroutines.launch

/**
 * Chooses what a Quick tools widget shows. Android opens it for one widget, when it is added or changed. Opened from
 * Settings there is no widget yet: then it remembers the choice for the next one, and asks the home screen to add it.
 */
class ToolsWidgetActivity : ComponentActivity() {
    companion object {
        /** For the widget [id], or for a new one. */
        fun intent(context: Context, id: Int = AppWidgetManager.INVALID_APPWIDGET_ID): Intent =
            Intent(context, ToolsWidgetActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as FolioApp).container
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        val isNew = id == AppWidgetManager.INVALID_APPWIDGET_ID
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        setResult(Activity.RESULT_CANCELED, result) // going back while adding adds nothing
        setContent {
            FolioRoot {
                val offer = rememberWidgetOffer(container.homeScreen, onSettled = ::finish)
                var done by remember { mutableStateOf(false) } // a double tap would offer two widgets
                var chosen by rememberSaveable { mutableStateOf<List<String>?>(null) }
                LaunchedEffect(Unit) { if (chosen == null) chosen = container.homeScreen.toolsOn(id).map { it.name } }
                ToolsChooser(
                    chosen = chosen?.let { names -> HomeAction.tools.filter { it.name in names } } ?: return@FolioRoot,
                    doneLabel = if (isNew) "Add to home screen" else "Done",
                    onChange = { tools -> chosen = tools.map { it.name } },
                    onBack = ::finish,
                    onDone = { tools ->
                        if (done) return@ToolsChooser
                        done = true
                        container.scope.launch {
                            container.homeScreen.setTools(id, tools)
                            runOnUiThread { if (isNew) offer(ToolsWidget::class.java) else { setResult(Activity.RESULT_OK, result); finish() } }
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun ToolsChooser(chosen: List<HomeAction>, doneLabel: String, onChange: (List<HomeAction>) -> Unit, onBack: () -> Unit, onDone: (List<HomeAction>) -> Unit) {
    Scaffold(
        topBar = { FolioTopBar("Quick tools", onBack = onBack) },
        bottomBar = {
            Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Spacing.screen, vertical = Spacing.md), contentAlignment = Alignment.CenterEnd) {
                PillButton(doneLabel, { onDone(chosen) }, enabled = chosen.isNotEmpty())
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = Spacing.contentMaxWidth).verticalScroll(rememberScrollState())) {
                Text(
                    "Choose the tools you want on this widget, even just one. On the home screen, hold the widget to resize it, down to the size of an app icon. A small widget shows the first ones that fit.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.screen, vertical = Spacing.sm),
                )
                HomeAction.tools.forEach { tool ->
                    val on = tool in chosen
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(on, role = Role.Checkbox) { now -> onChange(HomeAction.tools.filter { if (it == tool) now else it in chosen }) }
                            .padding(horizontal = Spacing.screen),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(tool.icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(tool.label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(horizontal = Spacing.lg))
                        Checkbox(on, onCheckedChange = null) // the whole row toggles
                    }
                }
            }
        }
    }
}
