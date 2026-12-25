package org.stepic.droid.util

import org.stepik.android.model.Course
import org.stepik.android.model.CourseProductKind

val Course.canContinue: Boolean
    get() = totalUnits != 0L
            && scheduleType != Course.SCHEDULE_TYPE_UPCOMMING
            && scheduleType != Course.SCHEDULE_TYPE_ENDED
            && (isEnabled || actions?.editCourse == null)

fun Course.displayShowcasePrice(): Boolean = productKind == CourseProductKind.SHOWCASE && !isPaid