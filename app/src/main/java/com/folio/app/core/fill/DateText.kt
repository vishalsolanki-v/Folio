package com.folio.app.core.fill

import java.time.LocalDate
import java.time.chrono.IsoChronology
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.FormatStyle
import java.util.Locale

/** A date the way forms ask for it: in the order of the phone's language, with two-digit day and month and four-digit year. */
object DateText {
    fun of(date: LocalDate, locale: Locale): String {
        val short = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null, IsoChronology.INSTANCE, locale)
        val pattern = short.replace(Regex("y+"), "yyyy").replace(Regex("M+"), "MM").replace(Regex("d+"), "dd")
        return date.format(DateTimeFormatter.ofPattern(pattern, Locale.ROOT))
    }
}
