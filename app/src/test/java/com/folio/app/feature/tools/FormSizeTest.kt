package com.folio.app.feature.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormSizeTest {
    private val good = FormFields("200", "230", "20", "50")

    @Test fun readsAFullSetOfNumbers() = assertEquals(FormSize(200, 230, 20, 50), good.size())

    @Test fun emptyMinimumMeansNoMinimum() = assertEquals(FormSize(200, 230, 0, 50), good.copy(minKb = "").size())

    @Test fun saysWhatIsMissingOrWrong() {
        for (bad in listOf(
            good.copy(width = ""), good.copy(height = "0"), good.copy(width = "9000"), good.copy(maxKb = ""),
            good.copy(minKb = "60"), good.copy(maxKb = "99999"), good.copy(minKb = "50", maxKb = "50"),
            good.copy(minKb = "99", maxKb = "100"), // no size is inside this for both meanings of KB
        )) {
            assertNull("$bad", bad.size())
            assertNotNull("$bad", bad.problem())
        }
        assertNull(good.problem())
    }

    @Test fun commonSizesAreValidAndFoundAgain() {
        CommonSize.entries.forEach { common ->
            val fields = FormFields.of(common.size)
            assertNull(common.label, fields.problem())
            assertEquals(common, CommonSize.matching(fields))
            assertTrue(common.label, common.size.width.toString() in common.label || "cm" in common.label)
        }
        assertNull(CommonSize.matching(good.copy(width = "201")))
    }
}
