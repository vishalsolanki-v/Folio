package com.folio.app.formats.pdf;

import io.legere.pdfiumandroid.PdfDocument;
import io.legere.pdfiumandroid.core.unlocked.PdfDocumentU;

/**
 * The one part of the PDF library Folio needs that Kotlin can't see: the document behind {@link PdfDocument}, for
 * reading its outline entry by entry. Java, because the getter is public only in the compiled class.
 */
final class PdfInternals {
    private PdfInternals() {}

    static PdfDocumentU unlocked(PdfDocument document) {
        return document.getDocument$pdfiumandroid();
    }
}
