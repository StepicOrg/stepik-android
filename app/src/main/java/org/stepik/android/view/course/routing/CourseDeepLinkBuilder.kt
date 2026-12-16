package org.stepik.android.view.course.routing

import android.net.Uri
import org.stepic.droid.configuration.EndpointResolver
import org.stepik.android.view.base.routing.ExternalDeepLinkProcessor
import ru.nobird.android.view.base.ui.extension.appendQueryParameters
import javax.inject.Inject

class CourseDeepLinkBuilder
@Inject
constructor(
    private val endpointResolver: EndpointResolver,
    private val externalDeepLinkProcessor: ExternalDeepLinkProcessor
) {
    fun createCourseLink(courseId: Long, tab: CourseScreenTab, queryParams: Map<String, List<String>>? = null): String =
        createCourseLink(courseId, tab.path, queryParams).toString()

    fun createCoursePromoLink(courseId: Long): Uri =
        createCourseLink(courseId, "promo")

    private fun createCourseLink(courseId: Long, path: String, queryParams: Map<String, List<String>>? = null): Uri =
        Uri.parse("${endpointResolver.getBaseUrl()}/$COURSE_PATH_SEGMENT/$courseId/$path")
            .buildUpon()
            .appendQueryParameters(queryParams ?: emptyMap())
            .let(externalDeepLinkProcessor::processExternalDeepLink)
            .build()
}