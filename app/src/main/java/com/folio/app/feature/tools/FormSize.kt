package com.folio.app.feature.tools

import com.folio.app.core.image.KbRange

/** What a form asks for: exact pixels and a file size range. */
data class FormSize(val width: Int, val height: Int, val minKb: Int, val maxKb: Int) {
    val aspect: Float get() = width.toFloat() / height
    val range: KbRange get() = KbRange(minKb, maxKb)
}

/** The four numbers as typed. */
data class FormFields(val width: String, val height: String, val minKb: String, val maxKb: String) {
    private val values get() = FormSize(width.toIntOrNull() ?: 0, height.toIntOrNull() ?: 0, minKb.toIntOrNull() ?: 0, maxKb.toIntOrNull() ?: 0)

    /** One sentence on what to fix, or null when the numbers make sense. */
    fun problem(): String? {
        val v = values
        return when {
            v.width !in SIDE || v.height !in SIDE -> "Enter a width and height between ${SIDE.first} and ${SIDE.last} px."
            v.maxKb !in 1..MAX_KB -> "Enter the largest size the form allows, up to $MAX_KB KB."
            v.minKb >= v.maxKb -> "The smallest size must be less than the largest."
            v.range.minBytes > v.range.maxBytes -> "The smallest and largest sizes are too close together."
            else -> null
        }
    }

    fun size(): FormSize? = values.takeIf { problem() == null }

    companion object {
        private val SIDE = 20..4000
        private const val MAX_KB = 5000

        fun of(size: FormSize) = FormFields("${size.width}", "${size.height}", "${size.minKb}", "${size.maxKb}")
    }
}

/**
 * Sizes many Indian application forms use, named by their numbers and not by exam: the limits change between notices,
 * and a wrong exam name here could get someone's form rejected. cm sizes are at 300 dpi.
 */
enum class CommonSize(val label: String, val size: FormSize) {
    Photo("Photo 200 × 230", FormSize(200, 230, 20, 50)),
    PassportPhoto("Photo 3.5 × 4.5 cm", FormSize(413, 531, 20, 200)),
    Signature("Signature 140 × 60", FormSize(140, 60, 10, 20)),
    WideSignature("Signature 3.5 × 1.5 cm", FormSize(413, 177, 10, 100));

    companion object {
        fun matching(fields: FormFields): CommonSize? = fields.size()?.let { size -> entries.firstOrNull { it.size == size } }
    }
}
