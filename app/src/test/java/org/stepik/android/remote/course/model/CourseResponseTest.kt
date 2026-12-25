package org.stepik.android.remote.course.model

import org.junit.Assert.assertEquals
import org.junit.Test
import org.stepik.android.model.CourseProductKind
import org.stepik.android.view.injection.serialization.SerializationModule

class CourseResponseTest {
    private val gson = SerializationModule.provideGsonInstance()

    @Test
    fun readsProductKindsFromCoursesInTheResponse() {
        val response = gson.fromJson(
            """
            {
                "meta": {"page": 1, "has_next": false, "has_previous": false},
                "courses": [
                    {"id": 310436, "product_kind": "showcase"},
                    {"id": 295181, "product_kind": "plain"},
                    {"id": 310434, "product_kind": null},
                    {"id": 310435},
                    {"id": 10, "product_kind": "SHOWCASE"},
                    {"id": 11, "product_kind": "Plain"},
                    {"id": 12, "product_kind": "future_kind"}
                ]
            }
            """.trimIndent(),
            CourseResponse::class.java
        )

        assertEquals(
            mapOf(
                310436L to CourseProductKind.SHOWCASE,
                295181L to CourseProductKind.PLAIN,
                310434L to CourseProductKind.UNKNOWN,
                310435L to CourseProductKind.UNKNOWN,
                10L to CourseProductKind.UNKNOWN,
                11L to CourseProductKind.UNKNOWN,
                12L to CourseProductKind.UNKNOWN
            ),
            response.courses.associate { it.id to it.productKind }
        )
    }
}
