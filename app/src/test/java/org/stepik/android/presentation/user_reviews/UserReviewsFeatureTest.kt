package org.stepik.android.presentation.user_reviews

import com.nhaarman.mockitokotlin2.any
import com.nhaarman.mockitokotlin2.eq
import com.nhaarman.mockitokotlin2.mock
import com.nhaarman.mockitokotlin2.whenever
import io.reactivex.Observable
import io.reactivex.Single
import io.reactivex.schedulers.Schedulers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.stepic.droid.preferences.SharedPreferenceHelper
import org.stepik.android.domain.base.DataSourceType.CACHE
import org.stepik.android.domain.base.DataSourceType.REMOTE
import org.stepik.android.domain.course.repository.CourseRepository
import org.stepik.android.domain.course_list.interactor.CourseListUserInteractor
import org.stepik.android.domain.course_list.model.UserCourseQuery
import org.stepik.android.domain.course_reviews.model.CourseReview
import org.stepik.android.domain.course_reviews.repository.CourseReviewsRepository
import org.stepik.android.domain.profile.repository.ProfileRepository
import org.stepik.android.domain.progress.repository.ProgressRepository
import org.stepik.android.domain.user_courses.model.UserCourse
import org.stepik.android.domain.user_courses.repository.UserCoursesRepository
import org.stepik.android.domain.user_reviews.interactor.UserCourseReviewsInteractor
import org.stepik.android.domain.user_reviews.model.UserCourseReviewItem.ReviewedItem
import org.stepik.android.model.Course
import org.stepik.android.model.user.Profile
import org.stepik.android.presentation.user_reviews.UserReviewsFeature.Message
import org.stepik.android.presentation.user_reviews.UserReviewsFeature.State
import org.stepik.android.presentation.user_reviews.dispatcher.UserReviewsActionDispatcher
import org.stepik.android.presentation.user_reviews.mapper.UserReviewsStateMapper
import org.stepik.android.presentation.user_reviews.reducer.UserReviewsReducer
import ru.nobird.app.core.model.PagedList
import ru.nobird.app.presentation.redux.dispatcher.wrapWithActionDispatcher
import ru.nobird.app.presentation.redux.feature.ReduxFeature

class UserReviewsFeatureTest {
    private val profile = Profile(id = 10L)
    private val availableCourse = Course(id = 101L)
    private val otherCourse = Course(id = 102L)
    private val availableReview = CourseReview(id = 201L, course = availableCourse.id, user = profile.id)
    private val otherReview = CourseReview(id = 202L, course = otherCourse.id, user = profile.id)

    @Test
    fun showsBothReviewsWhenUserCoursesOmitsOneReviewedCourse() {
        val state = loadReviews(
            enrolledCourseIds = listOf(availableCourse.id),
            coursesAvailableFromApi = listOf(availableCourse, otherCourse)
        )

        assertReviewedItems(state, listOf(ReviewedItem(availableCourse, availableReview), ReviewedItem(otherCourse, otherReview)))
    }

    @Test
    fun showsAvailableReviewWhenCoursesOmitsAnotherRequestedReviewedCourse() {
        val state = loadReviews(
            enrolledCourseIds = listOf(availableCourse.id, otherCourse.id),
            coursesAvailableFromApi = listOf(availableCourse)
        )

        assertReviewedItems(state, listOf(ReviewedItem(availableCourse, availableReview)))
    }

    private fun loadReviews(enrolledCourseIds: List<Long>, coursesAvailableFromApi: List<Course>): State {
        val sharedPreferences = mock<SharedPreferenceHelper>()
        val userCoursesRepository = mock<UserCoursesRepository>()
        val profileRepository = mock<ProfileRepository>()
        val courseReviewsRepository = mock<CourseReviewsRepository>()
        val courseRepository = mock<CourseRepository>()
        val progressRepository = mock<ProgressRepository>()

        val query = UserCourseQuery(page = 1)
        val enrollments = enrolledCourseIds.map { UserCourse(user = profile.id, course = it, lastViewed = null) }
        whenever(sharedPreferences.authResponseFromStore).thenReturn(mock())
        whenever(userCoursesRepository.getAllUserCourses(query, CACHE)).thenReturn(Single.just(emptyList()))
        whenever(profileRepository.getProfile(CACHE)).thenReturn(Single.error(NoSuchElementException("Profile is not cached")))
        whenever(userCoursesRepository.getAllUserCourses(query, REMOTE)).thenReturn(Single.just(enrollments))
        whenever(profileRepository.getProfile(REMOTE)).thenReturn(Single.just(profile))
        whenever(courseReviewsRepository.getCourseReviewsByUserId(profile.id, 1, REMOTE))
            .thenReturn(Single.just(PagedList(listOf(availableReview, otherReview))))
        whenever(courseRepository.getCourses(any<List<Long>>(), eq(REMOTE), any())).thenAnswer { invocation ->
            val requestedIds = invocation.getArgument<List<Long>>(0)
            Single.just(PagedList(coursesAvailableFromApi.filter { it.id in requestedIds }))
        }
        whenever(progressRepository.getProgresses(emptyList(), REMOTE)).thenReturn(Single.just(emptyList()))

        val interactor = UserCourseReviewsInteractor(
            userPreferences = mock(),
            userRepository = mock(),
            courseRepository = courseRepository,
            courseReviewsRepository = courseReviewsRepository,
            courseListUserInteractor = CourseListUserInteractor(sharedPreferences, userCoursesRepository, mock()),
            profileRepository = profileRepository,
            progressRepository = progressRepository
        )
        val dispatcher = UserReviewsActionDispatcher(
            analytic = mock(),
            userCourseReviewsInteractor = interactor,
            userCourseReviewOperationObservable = Observable.never(),
            enrollmentUpdatesObservable = Observable.never(),
            backgroundScheduler = Schedulers.trampoline(),
            mainScheduler = Schedulers.trampoline()
        )
        val feature = ReduxFeature(State.Idle, UserReviewsReducer(UserReviewsStateMapper()))
            .wrapWithActionDispatcher(dispatcher)

        return try {
            feature.onNewMessage(Message.InitMessage())
            feature.state
        } finally {
            feature.cancel()
        }
    }

    private fun assertReviewedItems(state: State, expectedItems: List<ReviewedItem>) {
        assertTrue("Expected reviews content, got ${state.javaClass.simpleName}", state is State.Content)
        val reviewItems = (state as State.Content).userCourseReviewsResult.reviewedReviewItems
        assertEquals(expectedItems, reviewItems)
    }
}
