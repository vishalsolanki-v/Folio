package com.folio.app.core.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolOutputTest {
    @Test fun keepsTheOriginalNameAndChangesTheEnding() {
        assertEquals("IMG_2041-200x230.jpg", ToolOutput.name("IMG_2041.HEIC", "200x230", "jpg"))
        assertEquals("my.photo-140x60.jpg", ToolOutput.name("my.photo.png", "140x60", "jpg"))
        assertEquals("photo-140x60.jpg", ToolOutput.name("", "140x60", "jpg"))
    }

    @Test fun longNamesKeepTheSuffixAndExtension() {
        val name = ToolOutput.name("फोटो".repeat(80) + ".png", "200x230", "jpg")
        assertTrue(name, name.endsWith("-200x230.jpg"))
        assertTrue(name.toByteArray().size <= LocalCopies.MAX_NAME_BYTES)
    }
}
