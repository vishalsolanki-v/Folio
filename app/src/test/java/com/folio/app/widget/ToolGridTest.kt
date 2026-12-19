package com.folio.app.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class ToolGridTest {
    private fun grid(count: Int, width: Int, height: Int) = ToolGrid.of(count, Room(width, height)).let { listOf(it.columns, it.rows, it.shown) }

    @Test fun asSmallAsAnAppIconShowsOne() {
        assertEquals(listOf(1, 1, 1), grid(1, 60, 70))
        assertEquals(listOf(1, 1, 1), grid(5, 60, 70))
        assertEquals(listOf(1, 1, 1), grid(5, 10, 10)) // whatever the home screen says, never none
    }

    @Test fun wideIsOneRow() {
        assertEquals(listOf(4, 1, 4), grid(4, 340, 80))
        assertEquals(listOf(2, 1, 2), grid(2, 340, 80))
    }

    @Test fun tallIsOneColumn() = assertEquals(listOf(1, 3, 3), grid(5, 70, 160))

    @Test fun squareIsEvenlyFilled() {
        assertEquals(listOf(2, 2, 4), grid(4, 160, 160))
        assertEquals(listOf(3, 2, 5), grid(5, 160, 160))
    }
}
