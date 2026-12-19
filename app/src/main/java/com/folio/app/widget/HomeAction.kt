package com.folio.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.folio.app.MainActivity
import com.folio.app.R
import com.folio.app.ShortcutActivity
import com.folio.app.navigation.ExamPhoto
import com.folio.app.navigation.ImageTools
import com.folio.app.navigation.MakePdf
import com.folio.app.navigation.PdfPages
import com.folio.app.navigation.PdfToImages

/**
 * What a widget button or an app icon shortcut asks [MainActivity] to do. Only the name travels in the intent:
 * MainActivity is open to other apps, and none of them should be able to pick the file. The names are also what
 * widgets are stored with, so they can't be changed.
 *
 * @param shortcut its icon behind the app icon, where there is room for five; null leaves it out
 * @param route the tool to open; null for [Continue], whose file is looked up when it is tapped
 */
enum class HomeAction(@StringRes val label: Int, @DrawableRes val icon: Int, @DrawableRes val shortcut: Int?, val route: Any?) {
    Continue(R.string.widget_continue, R.drawable.ic_bookmark, R.drawable.shortcut_continue, null),
    Scan(R.string.tool_scan, R.drawable.ic_scan, R.drawable.shortcut_scan, com.folio.app.navigation.Scan),
    FormPhoto(R.string.tool_form_photo, R.drawable.ic_id_card, R.drawable.shortcut_form_photo, ExamPhoto()),
    Resize(R.string.tool_resize, R.drawable.ic_crop, R.drawable.shortcut_resize, ImageTools()),
    PicturesToPdf(R.string.tool_make_pdf, R.drawable.ic_picture_as_pdf, R.drawable.shortcut_make_pdf, MakePdf()),
    Pages(R.string.tool_pdf_pages, R.drawable.ic_content_copy, null, PdfPages()),
    PdfToPictures(R.string.tool_pdf_to_pictures, R.drawable.ic_image, null, PdfToImages()),
    FillSign(R.string.tool_fill_sign, R.drawable.ic_signature, null, com.folio.app.navigation.FillSign());

    fun intent(context: Context): Intent = Intent(context, MainActivity::class.java)
        .setAction(Intent.ACTION_VIEW) // shortcuts must have one
        .putExtra(EXTRA, name)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shortcutIntent(context: Context): Intent = intent(context).setClass(context, ShortcutActivity::class.java)

    fun tap(context: Context): PendingIntent =
        PendingIntent.getActivity(context, ordinal, intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    companion object {
        private const val EXTRA = "homeAction"

        /** What a Quick tools widget can show, in this order. */
        val tools: List<HomeAction> = entries.filter { it.route != null }

        /** On a widget nobody chose tools for. */
        val usual: List<HomeAction> = listOf(Scan, FormPhoto, Resize, PicturesToPdf)

        /** Null for a normal start, and for one Android repeats from the recent apps list. */
        fun from(intent: Intent?): HomeAction? {
            if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
            val name = runCatching { intent.getStringExtra(EXTRA) }.getOrNull() // another app's extras may not unpack
            return entries.firstOrNull { it.name == name }
        }
    }
}
