package org.stepik.android.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CourseProductKindTest {
    @Test
    fun mapsExactLowercaseProductKinds() {
        assertEquals(CourseProductKind.SHOWCASE, Course(id = 1, rawProductKind = "showcase").productKind)
        assertEquals(CourseProductKind.PLAIN, Course(id = 1, rawProductKind = "plain").productKind)
    }

    @Test
    fun fallsBackToUnknownForOtherValues() {
        for (value in listOf(null, "SHOWCASE", "Plain", "future_kind", "", " plain ")) {
            assertEquals("product_kind=$value", CourseProductKind.UNKNOWN, Course(id = 1, rawProductKind = value).productKind)
        }
    }
}
