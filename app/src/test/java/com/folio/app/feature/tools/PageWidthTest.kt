package com.folio.app.feature.tools

import com.folio.app.formats.pdf.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageWidthTest {
    @Test fun a4GetsItsFullSharpness() {
        assertEquals(1240, PdfToImagesViewModel.widthFor(PageSize(595, 842), 150))
        assertEquals(2479, PdfToImagesViewModel.widthFor(PageSize(595, 842), 300))
    }

    /** Posters, plans and long receipts must not run out of memory. */
    @Test fun veryLargePagesAreLimited() {
        for (size in listOf(PageSize(2384, 3370), PageSize(14_400, 14_400), PageSize(595, 14_400), PageSize(14_400, 20))) {
            val width = PdfToImagesViewModel.widthFor(size, 300)
            assertTrue("$size $width", width >= 1 && width * (width / size.aspect) < 9_100_000)
        }
    }
}
