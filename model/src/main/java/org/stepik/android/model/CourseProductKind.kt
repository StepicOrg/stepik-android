package org.stepik.android.model

enum class CourseProductKind(val apiValue: String?) {
    SHOWCASE("showcase"),
    PLAIN("plain"),
    UNKNOWN(null);

    companion object {
        internal fun fromApiValue(value: String?): CourseProductKind =
            entries.firstOrNull { it.apiValue == value } ?: UNKNOWN
    }
}
