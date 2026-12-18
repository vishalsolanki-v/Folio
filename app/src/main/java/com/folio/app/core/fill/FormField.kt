package com.folio.app.core.fill

enum class FieldKind { Text, Check, Radio, Choice, Signature }

/**
 * One box of a PDF's own form, as the user sees it. A field with several boxes (radio buttons, or one name used on
 * several pages) gives one of these per box, all with the same [name].
 *
 * @param onValue what [name] is set to when this box is ticked, for [FieldKind.Check] and [FieldKind.Radio]
 * @param fontSize from the form, or 0 when the form says "fit the box"
 */
data class FormField(
    val name: String,
    val label: String,
    val kind: FieldKind,
    val page: Int,
    val box: Box,
    val value: String,
    /** What a list shows, and [optionValues] what choosing each one stores. */
    val options: List<String> = emptyList(),
    val optionValues: List<String> = options,
    val onValue: String = "",
    val multiline: Boolean = false,
    val maxLength: Int = 0,
    val readOnly: Boolean = false,
    val fontSize: Float = 0f,
) {
    /** What a list shows for the stored [value]. */
    fun shown(value: String): String = optionValues.indexOf(value).takeIf { it >= 0 }?.let { options.getOrNull(it) } ?: value

    fun isOn(value: String): Boolean = value == onValue && onValue.isNotEmpty()

    companion object {
        const val OFF = "Off"

        /** The size text is written at in [box], as PDF viewers do for "fit the box". */
        fun textSize(fontSize: Float, box: Box, multiline: Boolean): Float = when {
            fontSize > 0f -> fontSize
            multiline -> 10f
            else -> (box.height * 0.65f).coerceIn(4f, 12f)
        }

        /** The size in a "/Helv 0 Tf 0 g" appearance string; 0 when it says to fit or isn't there. */
        fun sizeIn(appearance: String?): Float =
            appearance?.let { Regex("""(\d+(?:\.\d+)?)\s+Tf""").find(it)?.groupValues?.get(1)?.toFloatOrNull() } ?: 0f
    }
}

/** What Folio found in a PDF before the user starts. */
data class FillInfo(
    val pages: List<PageGeometry>,
    val fields: List<FormField>,
    /** It carries a digital signature, which any change makes invalid. */
    val signed: Boolean,
    /** Its form is made for Adobe's XFA, which other apps can only fill where it also has normal boxes. */
    val xfa: Boolean,
)
