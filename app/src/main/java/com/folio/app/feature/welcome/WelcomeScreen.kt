package com.folio.app.feature.welcome

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.folio.app.R
import com.folio.app.appContainer
import com.folio.app.core.designsystem.BadgeTint
import com.folio.app.core.designsystem.CardShape
import com.folio.app.core.designsystem.FolioPreviews
import com.folio.app.core.designsystem.PreviewSurface
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.ExtBadge
import com.folio.app.core.designsystem.components.PillButton
import com.folio.app.core.designsystem.components.PillStyle
import com.folio.app.core.designsystem.components.SheetRow
import com.folio.app.widget.ContinueWidget
import com.folio.app.widget.HomeAction
import com.folio.app.widget.rememberWidgetOffer
import kotlinx.coroutines.launch

private const val PAGES = 3

/** What Folio can do, in three pages. Shown once when Folio is first opened, and again from Settings. */
@Composable
fun WelcomeScreen(onDone: () -> Unit, onTry: (HomeAction) -> Unit) {
    val container = appContainer()
    val offerWidget = rememberWidgetOffer(container.homeScreen)
    // Trying a tool counts as having seen the guide; Back still returns to it.
    fun seen() = container.scope.launch { container.settings.setWelcomeSeen(true) }
    Welcome(
        onDone = { seen(); onDone() },
        onTry = { seen(); onTry(it) },
        onAddWidget = if (remember { container.homeScreen.canOffer }) ({ offerWidget(ContinueWidget::class.java) }) else null,
    )
}

@Composable
private fun Welcome(onDone: () -> Unit, onTry: (HomeAction) -> Unit, onAddWidget: (() -> Unit)?) {
    val pager = rememberPagerState { PAGES }
    val scope = rememberCoroutineScope()
    val last = pager.currentPage == PAGES - 1
    fun go(page: Int) { scope.launch { pager.animateScrollToPage(page) } }
    BackHandler { if (pager.currentPage > 0) go(pager.currentPage - 1) else onDone() }

    Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(Spacing.touchTarget).padding(horizontal = Spacing.sm), contentAlignment = Alignment.CenterEnd) {
            if (!last) TextButton(onDone) { Text("Skip") }
        }
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            when (page) {
                0 -> Page("Open almost any file", "Tap a file in WhatsApp, Gmail or Files and choose Folio. Or tap Open file in Folio.") { Formats() }
                1 -> Page("Small jobs, done on this phone", "Tap one to try it. Your original files are never changed, and everything is also under Tools.") { Jobs(onTry) }
                else -> Page("Carry on where you stopped", if (onAddWidget != null) "PDFs open at the page you left, and you can bookmark pages. Add this to your home screen to carry on with one tap."
                    else "PDFs open at the page you left, and you can bookmark pages. Folio also has a widget that takes you back with one tap.") { Reading(onAddWidget) }
            }
        }
        Row(
            Modifier.widthIn(max = Spacing.contentMaxWidth).fillMaxWidth().padding(horizontal = Spacing.screen, vertical = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Dots(pager.currentPage)
            Spacer(Modifier.weight(1f))
            PillButton(if (last) "Get started" else "Next", { if (last) onDone() else go(pager.currentPage + 1) })
        }
    }
}

/** Scrolls when it doesn't fit, as in landscape or with large text. */
@Composable
private fun Page(title: String, body: String, picture: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(horizontal = Spacing.xl, vertical = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            picture()
            Spacer(Modifier.height(Spacing.xxl))
            Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(Spacing.md))
            Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Formats() {
    val formats = listOf(
        "PDF" to BadgeTint.Pdf, "DOCX" to BadgeTint.Word, "XLSX" to BadgeTint.Sheet, "PPTX" to BadgeTint.Slides, "JPG" to BadgeTint.Image,
        "MP4" to BadgeTint.Media, "ZIP" to BadgeTint.Archive, "CSV" to BadgeTint.Sheet, "MD" to BadgeTint.Text, "JSON" to BadgeTint.Code,
    )
    FlowRow(
        Modifier.widthIn(max = 300.dp).clearAndSetSemantics { contentDescription = "PDF, Word, Excel, PowerPoint, pictures, video, ZIP, text and code" },
        horizontalArrangement = Arrangement.spacedBy(Spacing.md, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(Spacing.md),
        maxItemsInEachRow = 5,
    ) {
        formats.forEach { (label, tint) -> ExtBadge(label, tint, label) }
    }
    Spacer(Modifier.height(Spacing.xxl))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        Text("No internet, no permissions, no ads", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColumnScope.Jobs(onTry: (HomeAction) -> Unit) = Card {
    SheetRow(R.drawable.ic_scan, "Scan a document", { onTry(HomeAction.Scan) }, supporting = "Paper to a clean PDF")
    SheetRow(R.drawable.ic_id_card, "Photo for a form", { onTry(HomeAction.FormPhoto) }, supporting = "Exact pixels and KB")
    SheetRow(R.drawable.ic_image, "Resize or crop pictures", { onTry(HomeAction.Resize) }, supporting = "Up to 50 at once")
    SheetRow(R.drawable.ic_picture_as_pdf, "Pictures to PDF", { onTry(HomeAction.PicturesToPdf) }, supporting = "Photos or scans in one file")
    SheetRow(R.drawable.ic_content_copy, "PDF pages", { onTry(HomeAction.Pages) }, supporting = "Extract, delete or split")
}

/** The widget as it will look, with a made-up book. */
@Composable
private fun ColumnScope.Reading(onAddWidget: (() -> Unit)?) {
    Card {
        Row(
            Modifier.fillMaxWidth().padding(Spacing.lg).clearAndSetSemantics { contentDescription = "Example: My book.pdf, page 42 of 310" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            Icon(painterResource(R.drawable.ic_picture_as_pdf), contentDescription = null, modifier = Modifier.size(28.dp))
            Column(Modifier.weight(1f)) {
                Text("My book.pdf", style = MaterialTheme.typography.titleMedium)
                Text("Page 42 of 310", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Spacing.sm))
                LinearProgressIndicator({ 42f / 310 }, Modifier.fillMaxWidth().height(4.dp).clip(CircleShape), drawStopIndicator = {})
            }
        }
    }
    if (onAddWidget != null) {
        Spacer(Modifier.height(Spacing.lg))
        PillButton("Add to home screen", onAddWidget, style = PillStyle.Tonal, icon = R.drawable.ic_add)
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(Spacing.hairline, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) { Column(content = content) }
}

@Composable
private fun Dots(current: Int) {
    Row(Modifier.clearAndSetSemantics { contentDescription = "Page ${current + 1} of $PAGES" }, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        repeat(PAGES) { i ->
            Box(Modifier.size(8.dp).background(if (i == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
}

@FolioPreviews
@Composable
private fun WelcomePreview() = PreviewSurface { Welcome({}, {}, {}) }
