package com.folio.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle
import android.widget.RemoteViews
import com.folio.app.FolioApp
import com.folio.app.MainActivity
import com.folio.app.R
import com.folio.app.core.data.Library
import com.folio.app.core.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Folio on the home screen: the widgets, and the shortcuts behind the app icon. Uses Android's own widget classes,
 * because Glance brings WorkManager, which adds permissions.
 */
class HomeScreenItems(
    private val context: Context,
    private val library: Library,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val drawing = Mutex()
    private val content: Flow<ContinueReading> =
        combine(library.observeLastRead(), settings.settings.map { it.hideNameInWidget }, ContinueReading::of).distinctUntilChanged()

    /** Keeps everything up to date while Folio runs: reading on, renaming, removing and clearing all end up here. */
    fun follow() {
        scope.launch { showTools() } // a force stop cancels the buttons' intents, and nothing else would renew them
        scope.launch { content.collect { show(it) } }
        scope.launch { content.map { it.pages > 0 }.distinctUntilChanged().collect { setShortcuts(canContinue = it) } }
    }

    /** For a widget that was just added or resized, or after a restart of the phone. */
    suspend fun refresh() {
        showTools()
        show(content.first())
    }

    /** What the Quick tools widget [id] shows. For [AppWidgetManager.INVALID_APPWIDGET_ID], what the next one will. */
    suspend fun toolsOn(id: Int): List<HomeAction> {
        val names = settings.widgetTools(id) ?: settings.widgetTools(AppWidgetManager.INVALID_APPWIDGET_ID)
        return HomeAction.tools.filter { it.name in names.orEmpty() }.ifEmpty { HomeAction.usual }
    }

    /** The Quick tools widgets on the home screen, and what each shows. Not every home screen app can open the choice itself. */
    suspend fun toolWidgets(): Map<Int, List<HomeAction>> = widgets(ToolsWidget::class.java).associateWith { toolsOn(it) }

    suspend fun setTools(id: Int, tools: List<HomeAction>) {
        settings.setWidgetTools(id, tools.map { it.name })
        showTools()
    }

    suspend fun forget(ids: IntArray) { settings.forgetWidgets(ids) }

    /** One at a time: a resize often comes together with a new choice, and the older one must not be drawn last. */
    private suspend fun showTools() = drawing.withLock {
        widgets(ToolsWidget::class.java).forEach { id ->
            // From here on it keeps its own, whatever is chosen for another one later.
            settings.keepWidgetTools(id, toolsOn(id).map { it.name })
            val tools = toolsOn(id)
            update(id) { toolsViews(context, tools, it) }
        }
    }

    private fun show(reading: ContinueReading) = widgets(ContinueWidget::class.java).forEach { id -> update(id) { continueViews(context, reading, it) } }

    /** Null on devices without widgets. */
    private val manager: AppWidgetManager? get() = context.getSystemService(AppWidgetManager::class.java)

    private fun widgets(widget: Class<out AppWidgetProvider>): IntArray =
        runCatching { manager?.getAppWidgetIds(ComponentName(context, widget)) }.getOrNull() ?: intArrayOf()

    private fun update(id: Int, build: (Room) -> RemoteViews) {
        // A home screen that is restarting can refuse; the next change tries again.
        runCatching { manager?.let { it.updateAppWidget(id, Room.views(context, it.getAppWidgetOptions(id), build)) } }
    }

    private fun setShortcuts(canContinue: Boolean) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcuts = HomeAction.entries.filter { it.shortcut != null && (it != HomeAction.Continue || canContinue) }.mapIndexed { rank, action ->
            ShortcutInfo.Builder(context, action.name)
                .setShortLabel(context.getString(action.label))
                .setIcon(Icon.createWithResource(context, action.shortcut!!))
                .setIntent(action.shortcutIntent(context))
                .setActivity(ComponentName(context, MainActivity::class.java)) // debug builds have a second icon
                .setRank(rank)
                .build()
        }
        runCatching { manager.dynamicShortcuts = shortcuts.take(manager.maxShortcutCountPerActivity) } // locked user, or too many calls
    }

    /** Whether the home screen app lets Folio offer a widget ([offer]). */
    val canOffer: Boolean get() = runCatching { manager?.isRequestPinAppWidgetSupported }.getOrNull() == true

    /** How many of [widget] are on the home screen. */
    fun count(widget: Class<out AppWidgetProvider>): Int = widgets(widget).size

    /** Opens the system's own "Add to home screen?" question. */
    fun offer(widget: Class<out AppWidgetProvider>) {
        runCatching { manager?.requestPinAppWidget(ComponentName(context, widget), null, null) }
    }
}

/** Your last PDF or presentation, and how far you are. */
class ContinueWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = run(context) { refresh() }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = run(context) { refresh() }
}

/** Buttons that open a tool; which ones is chosen for each widget ([ToolsWidgetActivity]). */
class ToolsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = run(context) { refresh() }
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = run(context) { refresh() }
    override fun onDeleted(context: Context, ids: IntArray) = run(context) { forget(ids) }
}

private fun BroadcastReceiver.run(context: Context, work: suspend HomeScreenItems.() -> Unit) {
    val container = (context.applicationContext as FolioApp).container
    val pending = goAsync()
    container.scope.launch {
        try { container.homeScreen.work() } finally { pending.finish() }
    }
}
