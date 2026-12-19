package com.folio.app.feature.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.folio.app.R
import com.folio.app.core.designsystem.Spacing
import com.folio.app.core.designsystem.components.FolioTopBar
import com.folio.app.core.designsystem.components.SheetRow

/** Small offline jobs for files. Each tool makes a new file and leaves the original alone. */
@Composable
fun ToolsScreen(onBack: () -> Unit, onScan: () -> Unit, onExamPhoto: () -> Unit, onImageTools: () -> Unit, onMakePdf: () -> Unit, onPdfToImages: () -> Unit, onPdfPages: () -> Unit, onFillSign: () -> Unit = {}) {
    Scaffold(topBar = { FolioTopBar("Tools", onBack = onBack) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = Spacing.contentMaxWidth).verticalScroll(rememberScrollState())) {
                SheetRow(R.drawable.ic_scan, "Scan a document", onScan, supporting = "Paper to a clean PDF, with your camera")
                SheetRow(R.drawable.ic_id_card, "Photo and signature for forms", onExamPhoto, supporting = "Exact pixels and KB for exam and job applications")
                SheetRow(R.drawable.ic_image, "Resize and convert pictures", onImageTools, supporting = "Smaller, cropped or rotated, as JPG, PNG or WebP")
                SheetRow(R.drawable.ic_signature, "Fill in and sign a PDF", onFillSign, supporting = "Type into forms, add the date, ticks and your signature")
                SheetRow(R.drawable.ic_picture_as_pdf, "Pictures to PDF", onMakePdf, supporting = "Photos or scans in one PDF, in the order you want")
                SheetRow(R.drawable.ic_image, "PDF to pictures", onPdfToImages, supporting = "Save pages as JPG or PNG")
                SheetRow(R.drawable.ic_content_copy, "PDF pages", onPdfPages, supporting = "Extract, delete or split pages")
                Text(
                    "Everything happens on this phone. Your original files are never changed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.lg),
                )
            }
        }
    }
}
