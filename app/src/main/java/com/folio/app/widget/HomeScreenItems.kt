package com.folio.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.view.View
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
    private val content: Flow<ContinueReading> =
        combine(library.observeLastRead(), settings.settings.map { it.hideNameInWidget }, ContinueReading::of).distinctUntilChanged()

    /** Keeps everything up to date while Folio runs: reading on, renaming, removing and clearing all end up here. */
    fun follow() {
        showTools() // a force stop cancels the buttons' intents, and nothing else would renew them
        scope.launch { content.collect { show(it) } }
        scope.launch { content.map { it.pages > 0 }.distinctUntilChanged().collect { setShortcuts(canContinue = it) } }
    }

    /** For a widget that was just added, or after a restart of the phone. */
    suspend fun refresh() {
        showTools()
        show(content.first())
    }

    private fun showTools() = update(ToolsWidget::class.java, toolsViews(context))

    private fun show(reading: ContinueReading) = update(ContinueWidget::class.java, continueViews(context, reading))

    private fun update(widget: Class<out AppWidgetProvider>, views: RemoteViews) {
        // Null on devices without widgets. A home screen that is restarting can refuse; the next change tries again.
        runCatching { context.getSystemService(AppWidgetManager::class.java)?.updateAppWidget(ComponentName(context, widget), views) }
    }

    private fun setShortcuts(canContinue: Boolean) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcuts = HomeAction.entries.filter { it != HomeAction.Continue || canContinue }.mapIndexed { rank, action ->
            ShortcutInfo.Builder(context, action.name)
                .setShortLabel(context.getString(action.label))
                .setIcon(Icon.createWithResource(context, action.icon))
                .setIntent(action.shortcutIntent(context))
                .setActivity(ComponentName(context, MainActivity::class.java)) // debug builds have a second icon
                .setRank(rank)
                .build()
        }
        runCatching { manager.dynamicShortcuts = shortcuts.take(manager.maxShortcutCountPerActivity) } // locked user, or too many calls
    }

    /** Whether the home screen app lets Folio offer a widget ([offer]). */
    val canOffer: Boolean get() = runCatching { context.getSystemService(AppWidgetManager::class.java)?.isRequestPinAppWidgetSupported }.getOrNull() == true

    /** Opens the system's own "Add to home screen?" question. */
    fun offer(widget: Class<out AppWidgetProvider>) {
        runCatching { context.getSystemService(AppWidgetManager::class.java)?.requestPinAppWidget(ComponentName(context, widget), null, null) }
    }
}

internal fun toolsViews(context: Context) = RemoteViews(context.packageName, R.layout.widget_tools).apply {
    HomeAction.entries.forEach { action -> action.button?.let { setOnClickPendingIntent(it, action.tap(context)) } }
}

internal fun continueViews(context: Context, reading: ContinueReading) = RemoteViews(context.packageName, R.layout.widget_continue).apply {
    setTextViewText(R.id.widget_title, reading.title)
    setTextViewText(R.id.widget_place, reading.place)
    setImageViewResource(R.id.widget_icon, if (reading.slides) R.drawable.ic_slideshow else R.drawable.ic_picture_as_pdf)
    setViewVisibility(R.id.widget_progress, if (reading.pages > 0) View.VISIBLE else View.GONE)
    setProgressBar(R.id.widget_progress, reading.pages, reading.page, false)
    setOnClickPendingIntent(android.R.id.background, HomeAction.Continue.tap(context))
}

/** Your last PDF or presentation, and how far you are. */
class ContinueWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshItems(context)
}

/** Four buttons that open a tool. */
class ToolsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshItems(context)
}

private fun BroadcastReceiver.refreshItems(context: Context) {
    val container = (context.applicationContext as FolioApp).container
    val pending = goAsync()
    container.scope.launch {
        try { container.homeScreen.refresh() } finally { pending.finish() }
    }
}
