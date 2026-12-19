package com.folio.app.core.fill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class FillDraftTest {
    private val ink = InkSignature(listOf(listOf(0f, 0f, 1f, 0.3f)), aspect = 0.3f, stroke = 0.02f)

    @Test fun itemsGetTheirOwnIds() {
        val d = FillDraft().add { TextItem(it, 0, 1f, 2f, "a") }.add { TickItem(it, 1, 3f, 4f) }
        assertEquals(listOf(1L, 2L), d.items.map { it.id })
        assertEquals(3L, d.nextId)
        assertEquals(1, d.remove(1).items.size)
    }

    @Test fun survivesSavingAndRestoring() {
        val d = FillDraft(pen = Pen.Blue)
            .add { TextItem(it, 0, 10f, 20f, "पता: 12, गली नं. 3\nDelhi", 14f) }
            .add { SignItem(it, 2, 5f, 6f, 120f, ink) }
            .add { SignItem(it, 2, 5f, 6f, 90f, PhotoSignature("photo-1.png", 0.4f)) }
            .field("Address", "12 Main Road").field("Agree", "Yes")
        assertEquals(d, FillDraft.fromJson(d.toJson()))
        assertNull(FillDraft.fromJson("not a draft"))
    }

    @Test fun sizesStayWithinLimits() {
        assertEquals(TextItem.MAX_SIZE, TextItem(1, 0, 0f, 0f, "a", 70f).scaled(2f).let { (it as TextItem).size })
        assertEquals(TextItem.MIN_SIZE, TextItem(1, 0, 0f, 0f, "a", 6f).scaled(0.5f).let { (it as TextItem).size })
        assertEquals(SignItem.MIN_WIDTH, (SignItem(1, 0, 0f, 0f, 30f, ink).scaled(0.1f) as SignItem).width)
        assertEquals(36f, (SignItem(1, 0, 0f, 0f, 120f, ink)).height, 0.001f)
    }

    @Test fun undoGoesBackStepByStep() {
        val h = DraftHistory(limit = 2)
        val a = FillDraft(); val b = a.add { TickItem(it, 0, 0f, 0f) }; val c = b.add { TickItem(it, 0, 1f, 1f) }
        assertFalse(h.canUndo)
        h.push(a); h.push(b); h.push(c) // the oldest falls out
        assertEquals(c, h.undo()); assertEquals(b, h.undo()); assertNull(h.undo())
        assertTrue(FillDraft().isEmpty)
        assertFalse(FillDraft().field("x", "").isEmpty)
    }

    @Test fun datesFollowThePhonesLanguageWithFullYear() {
        val day = LocalDate.of(2026, 3, 7)
        assertEquals("07/03/2026", DateText.of(day, Locale.forLanguageTag("en-IN")))
        assertEquals("07/03/2026", DateText.of(day, Locale.forLanguageTag("hi-IN")))
        assertEquals("03/07/2026", DateText.of(day, Locale.US))
        assertEquals("07.03.2026", DateText.of(day, Locale.GERMANY))
    }

    @Test fun inkIsNormalisedToItsOwnBox() {
        val s = InkShape.signature(listOf(listOf(100f, 50f, 300f, 50f, 300f, 110f)), widthPx = 4f)!!
        // 200 by 60 pixels of points, plus 2 px of line on each side.
        assertEquals(64f / 204f, s.aspect, 0.0001f)
        assertEquals(4f / 204f, s.stroke, 0.0001f)
        assertEquals(2f / 204f, s.strokes[0][0], 0.0001f)
        assertEquals(1f - 2f / 204f, s.strokes[0][2], 0.0001f)
        assertNull(InkShape.signature(emptyList(), 4f))
        assertEquals(4, InkShape.signature(listOf(listOf(5f, 5f)), 4f)!!.strokes[0].size) // a dot is kept
    }

    @Test fun inkDropsPointsThatAddNothing() {
        val crowded = (0..100).flatMap { listOf(10f + it * 0.1f, 10f) } // 10 px drawn in 101 points
        val s = InkShape.signature(listOf(crowded), 2f)!!
        assertTrue(s.strokes[0].size / 2 <= 8)
        assertEquals(1f - 1f / 12f, s.strokes[0][s.strokes[0].size - 2], 0.0001f) // the last point stays
    }
}
