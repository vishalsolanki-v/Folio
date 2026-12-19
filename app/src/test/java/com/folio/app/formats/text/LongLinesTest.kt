package com.folio.app.formats.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LongLinesTest {
    @Test fun ordinaryTextIsLeftAlone() {
        val text = "short\r\n" + "x".repeat(9_000) + "\nend"
        assertSame(text, LongLines.broken(text))
    }

    @Test fun oneHugeLineIsBrokenAtCommasAndLosesNothing() {
        val text = "first\n" + (1..40_000).joinToString(",") { "\"नमस्ते $it\"" } + "\nlast"
        val broken = LongLines.broken(text)
        assertEquals(text.replace("\n", ""), broken.replace("\n", ""))
        assertTrue(broken.lines().maxOf { it.length } <= 2_001)
        assertTrue(broken.lines().drop(1).dropLast(2).all { it.last() in " ," })
        assertTrue(broken.endsWith("\nlast"))
    }

    @Test fun emojiAreNotCutInHalf() {
        val text = "a" + "😀".repeat(10_000)
        LongLines.broken(text).lines().forEach { line -> assertFalse(line.isNotEmpty() && (line.first().isLowSurrogate() || line.last().isHighSurrogate())) }
    }

    @Test fun onlyExtremeLinesStopEditing() {
        assertFalse(LongLines.tooLongToEdit("x".repeat(60_000)))
        assertTrue(LongLines.tooLongToEdit("a\n" + "x".repeat(200_000)))
    }
}
