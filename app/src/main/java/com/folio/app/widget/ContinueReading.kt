package com.folio.app.widget

import com.folio.app.core.data.RecentFile
import com.folio.app.core.model.FileFamily

/** What the Continue reading widget shows. [page] counts from 1; [pages] is 0 when there is nothing to continue. */
data class ContinueReading(val title: String, val place: String, val page: Int = 0, val pages: Int = 0, val slides: Boolean = false) {
    companion object {
        fun of(file: RecentFile?, hideName: Boolean): ContinueReading {
            if (file == null || file.pages < 1) return ContinueReading("Continue reading", "Open a PDF and it shows here")
            val page = (file.page + 1).coerceIn(1, file.pages)
            val slides = file.family == FileFamily.SLIDES.name
            return ContinueReading(
                title = if (hideName) "Continue reading" else file.name,
                place = "${if (slides) "Slide" else "Page"} $page of ${file.pages}",
                page = page,
                pages = file.pages,
                slides = slides,
            )
        }
    }
}
