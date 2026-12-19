package com.folio.app.core.pdf

/** Sizes in PDF points (1/72 inch), portrait. */
enum class PaperSize(val label: String, val width: Float, val height: Float) {
    A4("A4", 595.28f, 841.89f),
    Letter("Letter", 612f, 792f),
    /** The page takes the picture's own shape: this wide on its short side, and never longer than PDF allows. */
    Fit("Fit to picture", 595.28f, 14_400f),
}

/** Where a picture sits on its page, in points. Always centred, so it doesn't matter which corner y counts from. */
data class Placement(val pageWidth: Float, val pageHeight: Float, val x: Float, val y: Float, val width: Float, val height: Float)

object PageLayout {
    /** As large as fits, never cropped or stretched. A wide picture gets a page on its side. */
    fun place(imageWidth: Int, imageHeight: Int, paper: PaperSize, margin: Float): Placement {
        if (paper == PaperSize.Fit) {
            val longest = paper.height - 2 * margin
            val scale = minOf(paper.width / minOf(imageWidth, imageHeight), longest / maxOf(imageWidth, imageHeight))
            val w = imageWidth * scale
            val h = imageHeight * scale
            return Placement(w + 2 * margin, h + 2 * margin, margin, margin, w, h)
        }
        val wide = imageWidth > imageHeight
        val pageWidth = if (wide) paper.height else paper.width
        val pageHeight = if (wide) paper.width else paper.height
        val scale = minOf((pageWidth - 2 * margin) / imageWidth, (pageHeight - 2 * margin) / imageHeight)
        val w = imageWidth * scale
        val h = imageHeight * scale
        return Placement(pageWidth, pageHeight, (pageWidth - w) / 2, (pageHeight - h) / 2, w, h)
    }
}
