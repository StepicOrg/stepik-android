package org.stepik.android.presentation.course

import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigValue
import com.jakewharton.rxrelay2.PublishRelay
import com.nhaarman.mockitokotlin2.any
import com.nhaarman.mockitokotlin2.doAnswer
import com.nhaarman.mockitokotlin2.eq
import com.nhaarman.mockitokotlin2.mock
import com.nhaarman.mockitokotlin2.whenever
import io.reactivex.Completable
import io.reactivex.Maybe
import io.reactivex.Observable
import io.reactivex.Single
import io.reactivex.schedulers.TestScheduler
import io.reactivex.subjects.BehaviorSubject
import io.reactivex.subjects.MaybeSubject
import io.reactivex.subjects.PublishSubject
import io.reactivex.subjects.SingleSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.stepic.droid.configuration.RemoteConfig
import org.stepik.android.domain.base.DataSourceType
import org.stepik.android.domain.course.analytic.CourseViewSource
import org.stepik.android.domain.course.interactor.CourseInteractor
import org.stepik.android.domain.course.interactor.CourseStatsInteractor
import org.stepik.android.domain.course.mapper.CourseStateMapper
import org.stepik.android.domain.course.mapper.CourseStatsMapper
import org.stepik.android.domain.course.model.CourseHeaderData
import org.stepik.android.domain.course.model.CourseStats
import org.stepik.android.domain.course.model.EnrollmentState
import org.stepik.android.domain.course.repository.CourseRepository
import org.stepik.android.domain.course_payments.mapper.DefaultPromoCodeMapper
import org.stepik.android.domain.notification.interactor.CourseNotificationInteractor
import org.stepik.android.domain.solutions.interactor.SolutionsInteractor
import org.stepik.android.domain.user_courses.interactor.UserCoursesInteractor
import org.stepik.android.domain.user_courses.model.UserCourse
import org.stepik.android.domain.visited_courses.interactor.VisitedCoursesInteractor
import org.stepik.android.model.Course
import org.stepik.android.presentation.user_courses.model.UserCourseAction
import ru.nobird.android.presentation.base.DefaultPresenterViewContainer
import java.io.IOException

class CoursePresenterOfflineTest {
    @Test
    fun `opening a downloaded course delivers the cached header even when refresh fails before the main thread runs`() {
        val fixture = Fixture()
        fixture.remoteResponse = Maybe.error(IOException("Offline"))

        fixture.openCourse()

        assertEquals(fixture.cachedCourse, fixture.shownHeader().course)
    }

    @Test
    fun `manually refreshing an open downloaded course offline keeps the displayed header`() {
        val fixture = Fixture()
        fixture.openCourse()
        val headerBeforeRefresh = fixture.shownHeader()
        assertEquals(fixture.remoteCourse, headerBeforeRefresh.course)

        fixture.remoteResponse = Maybe.error(IOException("Offline"))
        fixture.openCourse(forceUpdate = true)

        assertEquals(headerBeforeRefresh, fixture.shownHeader())
    }

    @Test
    fun `failed refresh keeps a favorite change that finishes during the request`() {
        val fixture = Fixture()
        fixture.openCourse()
        val refresh = MaybeSubject.create<Course>()
        fixture.remoteResponse = refresh
        fixture.addToFavorites()
        fixture.openCourse(forceUpdate = true)

        fixture.completeFavoriteSave()
        refresh.onError(IOException("Offline"))
        fixture.deliverUpdates()

        val enrollment = fixture.shownHeader().stats.enrollmentState as EnrollmentState.Enrolled
        assertTrue(enrollment.userCourse.isFavorite)
        assertFalse(enrollment.isUserCourseUpdating)
    }

    private class Fixture {
        val cachedCourse = Course(id = 42, title = "Downloaded course", enrollment = 1)
        val remoteCourse = cachedCourse.copy(title = "Updated course")
        var remoteResponse: Maybe<Course> = Maybe.just(remoteCourse)

        private val intentCourse = cachedCourse.copy(title = "Course from Downloads")
        private val userCourse = UserCourse(course = cachedCourse.id, user = 7, lastViewed = null)
        private val favoriteSave = SingleSubject.create<UserCourse>()
        private val backgroundScheduler = TestScheduler()
        private val mainScheduler = TestScheduler()
        private val view = mock<CourseView>()
        private var shownState: CourseView.State = CourseView.State.Idle
        private val presenter: CoursePresenter

        init {
            val courseRepository = mock<CourseRepository>()
            whenever(courseRepository.getCourse(eq(cachedCourse.id), eq(DataSourceType.CACHE), any()))
                .thenReturn(Maybe.just(cachedCourse))
            whenever(courseRepository.getCourse(eq(cachedCourse.id), eq(DataSourceType.REMOTE), any()))
                .thenReturn(Maybe.defer { remoteResponse })

            val remoteConfig = mock<FirebaseRemoteConfig>()
            val purchaseFlow = mock<FirebaseRemoteConfigValue>()
            whenever(remoteConfig.getValue(RemoteConfig.PURCHASE_FLOW_ANDROID)).thenReturn(purchaseFlow)
            whenever(purchaseFlow.asString()).thenReturn("WEB")

            val courseStatsInteractor = mock<CourseStatsInteractor>()
            val stats = CourseStats(
                review = 0.0,
                learnersCount = 0,
                readiness = 0.0,
                progress = null,
                enrollmentState = EnrollmentState.Enrolled(userCourse)
            )
            whenever(courseStatsInteractor.getCourseStats(any(), any(), any())).thenReturn(Single.just(listOf(stats)))
            val solutionsInteractor = mock<SolutionsInteractor>()
            whenever(solutionsInteractor.fetchAttemptCacheItems(cachedCourse.id, localOnly = true))
                .thenReturn(Single.just(emptyList()))

            val courseInteractor = CourseInteractor(
                courseRepository = courseRepository,
                solutionsInteractor = solutionsInteractor,
                coursePublishSubject = BehaviorSubject.create(),
                courseStatsInteractor = courseStatsInteractor,
                defaultPromoCodeMapper = DefaultPromoCodeMapper(),
                firebaseRemoteConfig = remoteConfig,
                coursePurchaseDataRepository = mock(),
                coursePurchaseDataResolver = mock(),
                profileRepository = mock(),
                billingRepository = mock()
            )

            val notifications = mock<CourseNotificationInteractor>()
            whenever(notifications.markCourseNotificationsAsRead(cachedCourse.id)).thenReturn(Completable.complete())
            val visitedCourses = mock<VisitedCoursesInteractor>()
            whenever(visitedCourses.saveVisitedCourse(cachedCourse.id)).thenReturn(Completable.complete())
            val userCourseUpdates = PublishSubject.create<UserCourse>()
            val userCoursesInteractor = mock<UserCoursesInteractor>()
            whenever(userCoursesInteractor.saveUserCourse(userCourse.copy(isFavorite = true)))
                .thenReturn(favoriteSave.doOnSuccess(userCourseUpdates::onNext))
            doAnswer { invocation ->
                shownState = invocation.getArgument(0)
                null
            }.whenever(view).setState(any())

            presenter = CoursePresenter(
                courseId = cachedCourse.id,
                viewContainer = DefaultPresenterViewContainer(),
                courseContinuePresenterDelegateImpl = mock(),
                courseStateMapper = CourseStateMapper(CourseStatsMapper()),
                courseInteractor = courseInteractor,
                courseEnrollmentInteractor = mock(),
                solutionsInteractor = solutionsInteractor,
                userCoursesInteractor = userCoursesInteractor,
                visitedCoursesInteractor = visitedCourses,
                wishlistInteractor = mock(),
                courseNotificationInteractor = notifications,
                coursePurchaseReminderInteractor = mock(),
                enrollmentUpdatesObservable = Observable.never(),
                solutionsObservable = Observable.never(),
                solutionsSentObservable = Observable.never(),
                userCourseOperationObservable = userCourseUpdates,
                wishlistOperationObservable = Observable.never(),
                purchaseListenerBehaviorRelay = PublishRelay.create(),
                backgroundScheduler = backgroundScheduler,
                mainScheduler = mainScheduler,
                analytic = mock(),
                coursePurchaseDataResolver = mock()
            )
            presenter.attachView(view)
        }

        fun openCourse(forceUpdate: Boolean = false) {
            presenter.onCourse(intentCourse, CourseViewSource.Downloads, forceUpdate)
            deliverUpdates()
        }

        fun addToFavorites() {
            presenter.toggleUserCourse(UserCourseAction.ADD_FAVORITE)
        }

        fun completeFavoriteSave() {
            favoriteSave.onSuccess(userCourse.copy(isFavorite = true))
            deliverUpdates()
        }

        fun deliverUpdates() {
            // Let both the cache and the network finish before the UI processes their results.
            backgroundScheduler.triggerActions()
            mainScheduler.triggerActions()
        }

        fun shownHeader(): CourseHeaderData {
            val state = shownState
            assertTrue("Expected CourseLoaded, got ${state.javaClass.simpleName}", state is CourseView.State.CourseLoaded)
            return (state as CourseView.State.CourseLoaded).courseHeaderData
        }
    }
}
