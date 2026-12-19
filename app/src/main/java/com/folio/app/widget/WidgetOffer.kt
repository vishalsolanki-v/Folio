package com.folio.app.widget

import android.appwidget.AppWidgetProvider
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import kotlinx.coroutines.delay

/**
 * Asks the home screen to add a widget, and tells the user how to do it by hand when none was added. Some phones
 * (seen on MIUI) refuse without a word once their own question was answered with no, or not answered in time.
 * [onSettled] runs when the matter is over, either way.
 */
@Composable
internal fun rememberWidgetOffer(items: HomeScreenItems, onSettled: () -> Unit = {}): (Class<out AppWidgetProvider>) -> Unit {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val settled by rememberUpdatedState(onSettled)
    var offered by remember { mutableStateOf<Pair<Class<out AppWidgetProvider>, Int>?>(null) }
    LaunchedEffect(offered) {
        val (widget, before) = offered ?: return@LaunchedEffect
        delay(1_500) // the home screen's own question opens on top of Folio
        lifecycle.withResumed { } // and this waits until it is gone
        delay(700)
        if (items.count(widget) <= before) {
            Toast.makeText(context, "Not added. You can also hold an empty spot on your home screen, tap Widgets and choose Folio.", Toast.LENGTH_LONG).show()
        }
        offered = null
        settled()
    }
    return { widget ->
        if (offered == null) {
            offered = widget to items.count(widget)
            items.offer(widget)
        }
    }
}
