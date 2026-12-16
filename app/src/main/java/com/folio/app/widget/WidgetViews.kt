package com.folio.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.folio.app.R

/** How much room a widget has, in dp. Divided by the text size setting, so larger text counts as less room. */
data class Room(val width: Int, val height: Int) {
    companion object {
        /** Widgets can be as small as an app icon, so what they show depends on this. One [build] for each way of holding the phone. */
        fun views(context: Context, options: Bundle, build: (Room) -> RemoteViews): RemoteViews {
            val text = context.resources.configuration.fontScale.coerceAtLeast(1f)
            fun room(width: String, height: String) = Room(
                ((options.getInt(width).takeIf { it > 0 } ?: 300) / text).toInt(), // some home screens don't say
                ((options.getInt(height).takeIf { it > 0 } ?: 70) / text).toInt(),
            )
            val upright = room(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            val onItsSide = room(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
            return if (upright == onItsSide) build(upright) else RemoteViews(build(onItsSide), build(upright))
        }
    }
}

/** Buttons in [rows] rows of [columns]. The first [shown] of them fit. */
data class ToolGrid(val columns: Int, val rows: Int, val shown: Int) {
    companion object {
        private const val WIDTH = 52
        private const val HEIGHT = 44

        /** As few rows as possible, evenly filled. There is always room for one button. */
        fun of(count: Int, room: Room): ToolGrid {
            val across = (room.width / WIDTH).coerceAtLeast(1)
            val down = (room.height / HEIGHT).coerceAtLeast(1)
            val shown = count.coerceIn(1, across * down)
            val rows = (shown + across - 1) / across
            return ToolGrid((shown + rows - 1) / rows, rows, shown)
        }
    }
}

internal fun toolsViews(context: Context, tools: List<HomeAction>, room: Room): RemoteViews {
    val grid = ToolGrid.of(tools.size, room)
    val high = room.height / grid.rows
    val views = RemoteViews(context.packageName, R.layout.widget_tools)
    views.removeAllViews(android.R.id.background) // the home screen may reuse what it has
    for (row in 0 until grid.rows) {
        val line = RemoteViews(context.packageName, R.layout.widget_tools_row)
        line.removeAllViews(R.id.widget_row)
        for (column in 0 until grid.columns) {
            val button = RemoteViews(context.packageName, R.layout.widget_tool)
            // An empty place keeps the last row in line with the others.
            tools.take(grid.shown).getOrNull(row * grid.columns + column)?.let { tool ->
                val label = context.getString(tool.label)
                button.setImageViewResource(R.id.widget_tool_icon, tool.icon)
                button.setTextViewText(R.id.widget_tool_label, label)
                button.setViewVisibility(R.id.widget_tool_label, if (high >= 52) View.VISIBLE else View.GONE)
                button.setInt(R.id.widget_tool_label, "setMaxLines", if (high >= 72) 2 else 1)
                button.setContentDescription(R.id.widget_tool, label)
                button.setOnClickPendingIntent(R.id.widget_tool, tool.tap(context))
            }
            line.addView(R.id.widget_row, button)
        }
        views.addView(android.R.id.background, line)
    }
    return views
}

internal fun continueViews(context: Context, reading: ContinueReading, room: Room): RemoteViews {
    val small = room.width < 130
    val narrow = room.width < 220 // two cells: the words need the icon's place
    val started = reading.pages > 0
    return RemoteViews(context.packageName, if (small) R.layout.widget_continue_small else R.layout.widget_continue).apply {
        if (small) setTextViewText(R.id.widget_place, if (started) "${reading.page} / ${reading.pages}" else "Continue")
        else {
            setTextViewText(R.id.widget_title, reading.title)
            setInt(R.id.widget_title, "setMaxLines", if (room.height >= 110) 3 else 1)
            setTextViewText(R.id.widget_place, if (narrow && !started) "Open a PDF first" else reading.place)
            setViewVisibility(R.id.widget_icon, if (narrow) View.GONE else View.VISIBLE)
            setViewVisibility(R.id.widget_gap, if (narrow) View.GONE else View.VISIBLE)
        }
        setImageViewResource(R.id.widget_icon, if (reading.slides) R.drawable.ic_slideshow else R.drawable.ic_picture_as_pdf)
        setViewVisibility(R.id.widget_progress, if (started && room.height >= 56) View.VISIBLE else View.GONE)
        setProgressBar(R.id.widget_progress, reading.pages, reading.page, false)
        setContentDescription(android.R.id.background, "${reading.title}, ${reading.place}")
        setOnClickPendingIntent(android.R.id.background, HomeAction.Continue.tap(context))
    }
}
