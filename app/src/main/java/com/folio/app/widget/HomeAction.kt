package com.folio.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import com.folio.app.MainActivity
import com.folio.app.R
import com.folio.app.ShortcutActivity
import com.folio.app.navigation.ExamPhoto
import com.folio.app.navigation.ImageTools
import com.folio.app.navigation.MakePdf
import com.folio.app.navigation.PdfPages

/**
 * What a widget button or an app icon shortcut asks [MainActivity] to do. Only the name travels in the intent:
 * MainActivity is open to other apps, and none of them should be able to pick the file.
 *
 * @param route the tool to open; null for [Continue], whose file is looked up when it is tapped
 */
enum class HomeAction(@StringRes val label: Int, @DrawableRes val icon: Int, val route: Any?, @IdRes val button: Int?) {
    Continue(R.string.widget_continue, R.drawable.shortcut_continue, null, null),
    FormPhoto(R.string.tool_form_photo, R.drawable.shortcut_form_photo, ExamPhoto(), R.id.widget_form_photo),
    Resize(R.string.tool_resize, R.drawable.shortcut_resize, ImageTools(), R.id.widget_resize),
    PicturesToPdf(R.string.tool_make_pdf, R.drawable.shortcut_make_pdf, MakePdf(), R.id.widget_make_pdf),
    Pages(R.string.tool_pdf_pages, R.drawable.shortcut_pdf_pages, PdfPages(), R.id.widget_pdf_pages);

    fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW) // shortcuts must have one
        .putExtra(EXTRA, name)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shortcutIntent(context: Context): Intent = intent(context).setClass(context, ShortcutActivity::class.java)

    fun tap(context: Context): PendingIntent =
        PendingIntent.getActivity(context, ordinal, intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        private const val EXTRA = "homeAction"

        /** Null for a normal start, and for one Android repeats from the recent apps list. */
        fun from(intent: Intent?): HomeAction? {
            if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
            val name = runCatching { intent.getStringExtra(EXTRA) }.getOrNull() // another app's extras may not unpack
            return entries.firstOrNull { it.name == name }
        }
    }
}
