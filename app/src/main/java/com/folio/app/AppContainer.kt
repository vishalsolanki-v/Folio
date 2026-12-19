package com.folio.app

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.datastore.preferences.preferencesDataStore
import coil3.ImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.svg.SvgDecoder
import com.folio.app.core.data.FolioDatabase
import com.folio.app.core.data.Library
import com.folio.app.core.data.Reading
import com.folio.app.core.data.SettingsRepository
import com.folio.app.core.files.FileResolver
import com.folio.app.core.files.LocalCopies
import com.folio.app.core.files.UriAccess
import com.folio.app.core.viewer.ViewerRegistry
import com.folio.app.formats.archive.ArchiveViewer
import com.folio.app.formats.docx.DocxViewer
import com.folio.app.formats.image.ImageViewer
import com.folio.app.formats.media.MediaViewer
import com.folio.app.formats.pdf.PdfViewer
import com.folio.app.formats.sheet.SheetViewer
import com.folio.app.formats.slides.SlidesViewer
import com.folio.app.formats.text.HtmlViewer
import com.folio.app.formats.text.MarkdownViewer
import com.folio.app.formats.text.TextViewer
import com.folio.app.formats.unknown.UnknownViewer
import com.folio.app.widget.HomeScreenItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import java.io.File

private val Context.settingsStore by preferencesDataStore(name = "settings")

/** App-wide singletons (plan §4.1). */
class AppContainer(val context: Context) {
    /** For short work that has to finish after the screen that asked for it has closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val fileResolver = FileResolver(context)
    // Same folder as filesDir/recent_copies, built from the path string so app start does no disk access (StrictMode).
    val localCopies = LocalCopies(File(context.applicationInfo.dataDir, "files/recent_copies"))
    val settings = SettingsRepository(context.settingsStore)

    /** Format viewers register here as their milestones land; everything else gets the Unknown viewer. */
    val viewerRegistry = ViewerRegistry(viewers = listOf(PdfViewer, DocxViewer, SheetViewer, SlidesViewer, TextViewer, MarkdownViewer, HtmlViewer, ImageViewer, MediaViewer, ArchiveViewer), fallback = UnknownViewer)

    /** One Coil loader for the app: GIF (animated) and SVG decoders, no network module. */
    val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) add(AnimatedImageDecoder.Factory()) else add(GifDecoder.Factory())
                add(SvgDecoder.Factory())
            }
            .build()
    }

    private val database by lazy { FolioDatabase.create(context) }
    val reading by lazy { Reading(database.readingDao()) }
    val library by lazy {
        Library(
            database.recentDao(), database.folderDao(), localCopies,
            releasePermission = { UriAccess.release(context, Uri.parse(it)) },
            copiesLimitBytes = { LocalCopies.totalBytes(settings.settings.first().copiesLimitMb) },
        )
    }

    /** Widgets and the shortcuts behind the app icon. */
    val signatures by lazy { com.folio.app.core.fill.SignatureStore(context) }
    val homeScreen by lazy { HomeScreenItems(context, library, settings, scope) }
}
