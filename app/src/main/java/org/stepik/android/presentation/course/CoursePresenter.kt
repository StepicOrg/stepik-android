package org.stepik.android.presentation.course

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.jakewharton.rxrelay2.PublishRelay
import io.reactivex.Observable
import io.reactivex.Scheduler
import io.reactivex.Single
import io.reactivex.disposables.CompositeDisposable
import io.reactivex.rxkotlin.plusAssign
import io.reactivex.rxkotlin.subscribeBy
import org.stepic.droid.analytic.Analytic
import org.stepic.droid.di.qualifiers.BackgroundScheduler
import org.stepic.droid.di.qualifiers.CourseId
import org.stepic.droid.di.qualifiers.MainScheduler
import ru.nobird.android.domain.rx.emptyOnErrorStub
import org.stepic.droid.util.plus
import org.stepik.android.domain.course.analytic.CoursePreviewScreenOpenedAnalyticEvent
import org.stepik.android.domain.course.analytic.CourseViewSource
import org.stepik.android.domain.course.analytic.UserCourseActionEvent
import org.stepik.android.domain.course.analytic.batch.CoursePreviewScreenOpenedAnalyticBatchEvent
import org.stepik.android.domain.course.interactor.CourseEnrollmentInteractor
import org.stepik.android.domain.course.interactor.CourseInteractor
import org.stepik.android.domain.course.mapper.CourseStateMapper
import org.stepik.android.domain.course.model.CourseHeaderData
import org.stepik.android.domain.course.model.EnrollmentState
import org.stepik.android.domain.course_payments.model.CoursePurchaseInfo
import org.stepik.android.domain.notification.interactor.CourseNotificationInteractor
import org.stepik.android.domain.purchase_notification.interactor.PurchaseReminderInteractor
import org.stepik.android.domain.solutions.interactor.SolutionsInteractor
import org.stepik.android.domain.solutions.model.SolutionItem
import org.stepik.android.domain.user_courses.interactor.UserCoursesInteractor
import org.stepik.android.domain.user_courses.model.UserCourse
import org.stepik.android.domain.visited_courses.interactor.VisitedCoursesInteractor
import org.stepik.android.domain.wishlist.analytic.CourseWishlistAddedEvent
import org.stepik.android.domain.wishlist.analytic.CourseWishlistRemovedEvent
import org.stepik.android.domain.wishlist.interactor.WishlistInteractor
import org.stepik.android.domain.wishlist.model.WishlistOperationData
import org.stepik.android.model.Course
import org.stepik.android.presentation.course.mapper.toEnrollmentError
import org.stepik.android.presentation.course.model.EnrollmentError
import org.stepik.android.presentation.course.resolver.CoursePurchaseDataResolver
import org.stepik.android.presentation.course_continue.delegate.CourseContinuePresenterDelegate
import org.stepik.android.presentation.course_continue.delegate.CourseContinuePresenterDelegateImpl
import org.stepik.android.presentation.course_continue.model.CourseContinueInteractionSource
import org.stepik.android.presentation.user_courses.model.UserCourseAction
import org.stepik.android.presentation.wishlist.model.WishlistAction
import org.stepik.android.view.injection.course.EnrollmentCourseUpdates
import org.stepik.android.view.injection.course_list.UserCoursesOperationBus
import org.stepik.android.view.injection.course_list.WishlistOperationBus
import org.stepik.android.view.injection.solutions.SolutionsBus
import org.stepik.android.view.injection.solutions.SolutionsSentBus
import ru.nobird.app.core.model.safeCast
import ru.nobird.android.presentation.base.PresenterBase
import ru.nobird.android.presentation.base.PresenterViewContainer
import ru.nobird.android.presentation.base.delegate.PresenterDelegate
import javax.inject.Inject

class CoursePresenter
@Inject
constructor(
    @CourseId
    private val courseId: Long,

    viewContainer: PresenterViewContainer<CourseView>,

    private val courseContinuePresenterDelegateImpl: CourseContinuePresenterDelegateImpl,

    private val courseStateMapper: CourseStateMapper,

    private val courseInteractor: CourseInteractor,
    private val courseEnrollmentInteractor: CourseEnrollmentInteractor,
    private val solutionsInteractor: SolutionsInteractor,
    private val userCoursesInteractor: UserCoursesInteractor,
    private val visitedCoursesInteractor: VisitedCoursesInteractor,
    private val wishlistInteractor: WishlistInteractor,

    private val courseNotificationInteractor: CourseNotificationInteractor,
    private val coursePurchaseReminderInteractor: PurchaseReminderInteractor,

    @EnrollmentCourseUpdates
    private val enrollmentUpdatesObservable: Observable<Course>,

    @SolutionsBus
    private val solutionsObservable: Observable<Unit>,

    @SolutionsSentBus
    private val solutionsSentObservable: Observable<Unit>,

    @UserCoursesOperationBus
    private val userCourseOperationObservable: Observable<UserCourse>,

    @WishlistOperationBus
    private val wishlistOperationObservable: Observable<WishlistOperationData>,

    private val purchaseListenerBehaviorRelay: PublishRelay<Pair<BillingResult, List<Purchase>?>>,

    @BackgroundScheduler
    private val backgroundScheduler: Scheduler,
    @MainScheduler
    private val mainScheduler: Scheduler,
    private val analytic: Analytic,
    private val coursePurchaseDataResolver: CoursePurchaseDataResolver
) : PresenterBase<CourseView>(viewContainer), CourseContinuePresenterDelegate by courseContinuePresenterDelegateImpl {
    private var state: CourseView.State = CourseView.State.Idle
        set(value) {
            field = value
            view?.setState(value)
        }

    private var isCoursePreviewLogged = false
    private var isCourseOpenedHandled = false
    private var isInitialPurchaseActionResolved = false
    private var isNeedCheckCourseEnrollment = false
    private var isCourseRefreshInProgress = false
    private lateinit var viewSource: CourseViewSource

    override val delegates: List<PresenterDelegate<in CourseView>> =
        listOf(courseContinuePresenterDelegateImpl)

    private val userCourseDisposable = CompositeDisposable()

    init {
        compositeDisposable += userCourseDisposable
        subscriberForEnrollmentUpdates()
        subscribeForLocalSubmissionsUpdates()
        subscribeForUserCoursesUpdates()
        subscribeForWishlistUpdates()
        subscribeForPurchaseUpdates()
    }

    override fun attachView(view: CourseView) {
        super.attachView(view)
        view.setState(state)
    }

    /**
     * Data initialization variants
     */
    fun onCourseId(courseId: Long, viewSource: CourseViewSource, promo: String? = null, forceUpdate: Boolean = false) {
        val courseHeaderDataSource = (state as? CourseView.State.CourseLoaded)
            ?.courseHeaderData
            ?.course
            ?.let { courseInteractor.observeCourseHeaderData(it, forceUpdate) }
            ?: courseInteractor.observeCourseHeaderData(courseId, promo = promo, forceUpdate)
        observeCourseData(courseHeaderDataSource, viewSource, forceUpdate)
    }

    fun onCourse(course: Course, viewSource: CourseViewSource, forceUpdate: Boolean = false) {
        val courseToPass = (state as? CourseView.State.CourseLoaded)
            ?.courseHeaderData
            ?.course
            ?: course
        observeCourseData(courseInteractor.observeCourseHeaderData(courseToPass, forceUpdate), viewSource, forceUpdate)
    }

    private fun observeCourseData(courseDataSource: Observable<CourseHeaderData>, viewSource: CourseViewSource, forceUpdate: Boolean) {
        val canLoadCourse = state == CourseView.State.Idle ||
            (forceUpdate && (state == CourseView.State.NetworkError || state is CourseView.State.CourseLoaded))
        if (!canLoadCourse || isCourseRefreshInProgress) {
            return
        }

        this.viewSource = viewSource

        val isRefreshingLoadedCourse = state is CourseView.State.CourseLoaded
        if (isRefreshingLoadedCourse) {
            isCourseRefreshInProgress = true
        } else {
            state = CourseView.State.Loading
        }

        var lastCourseHeaderData: CourseHeaderData? = null
        compositeDisposable += courseDataSource
            // Deliver any queued cached header before a remote error.
            .observeOn(mainScheduler, true)
            .subscribeOn(backgroundScheduler)
            .doFinally {
                if (isRefreshingLoadedCourse) {
                    isCourseRefreshInProgress = false
                }
            }
            .subscribeBy(
                onComplete = {
                    if (lastCourseHeaderData == null) {
                        state = CourseView.State.EmptyCourse
                    }
                },
                onNext  = {
                    lastCourseHeaderData = it
                    state = CourseView.State.CourseLoaded(it)
                    if (!isCourseOpenedHandled) {
                        isCourseOpenedHandled = true
                        postCourseViewedNotification(it.courseId)
                        logCoursePreviewOpenedEvent(it.course, viewSource)
                        saveVisitedCourse(it.courseId)
                    }
                    /**
                     * Open IAP purchase dialog to finalize purchase
                     */
                    if (!isInitialPurchaseActionResolved &&
                        it.coursePurchaseInfo is CoursePurchaseInfo.Result &&
                        it.coursePurchaseInfo.purchaseState == Purchase.PurchaseState.PURCHASED
                    ) {
                        isInitialPurchaseActionResolved = true
                        resolveShowInAppAction(it)
                    }
                },
                onError = {
                    if (lastCourseHeaderData == null) {
                        if (isRefreshingLoadedCourse) {
                            view?.setState(state)
                        } else {
                            state = CourseView.State.NetworkError
                        }
                    }
                }
            )
    }

    private fun saveVisitedCourse(courseId: Long) {
        compositeDisposable += visitedCoursesInteractor
            .saveVisitedCourse(courseId)
            .observeOn(mainScheduler)
            .subscribeOn(backgroundScheduler)
            .subscribeBy(onError = emptyOnErrorStub)
    }

    private fun postCourseViewedNotification(courseId: Long) {
        compositeDisposable += courseNotificationInteractor
            .markCourseNotificationsAsRead(courseId)
            .observeOn(mainScheduler)
            .subscribeOn(backgroundScheduler)
            .subscribeBy(onError = emptyOnErrorStub)
    }

    /**
     * Enrollment
     */
    fun autoEnroll() {
        val headerData = (state as? CourseView.State.CourseLoaded)
            ?.courseHeaderData
            ?: return

        val enrollmentState = headerData
            .stats
            .enrollmentState

        when (enrollmentState) {
            EnrollmentState.NotEnrolledFree ->
                enrollCourse()

            EnrollmentState.NotEnrolledWeb ->
                openCoursePurchaseInWeb()

            is EnrollmentState.NotEnrolledMobileTier ->
                resolveShowInAppAction(headerData)

            else ->
                Unit
        }
    }

    fun enrollCourse() {
        toggleEnrollment(CourseEnrollmentInteractor::enrollCourse)
    }

    fun dropCourse() {
        toggleEnrollment(CourseEnrollmentInteractor::dropCourse)
    }

    private inline fun toggleEnrollment(enrollmentAction: CourseEnrollmentInteractor.(Long) -> Single<Course>) {
        val headerData = (state as? CourseView.State.CourseLoaded)
            ?.courseHeaderData
            ?.takeIf { it.stats.enrollmentState != EnrollmentState.Pending }
            ?: return

        state = CourseView.State.BlockingLoading(
            headerData.copy(
                stats = headerData.stats.copy(
                    enrollmentState = EnrollmentState.Pending
                )
            )
        )

        userCourseDisposable.clear()

        compositeDisposable += courseEnrollmentInteractor
            .enrollmentAction(headerData.courseId)
            .observeOn(mainScheduler)
            .subscribeOn(backgroundScheduler)
            .subscribeBy(
                onError = {
                    state = CourseView.State.CourseLoaded(headerData) // roll back data

                    val errorType = it.toEnrollmentError()
                    if (errorType == EnrollmentError.UNAUTHORIZED) {
                        view?.showEmptyAuthDialog(headerData.course)
                    } else {
                        view?.showEnrollmentError(errorType)
                    }
                }
            )
    }

    private fun subscriberForEnrollmentUpdates() {
        compositeDisposable += enrollmentUpdatesObservable
            .filter { it.id == courseId }
            .concatMap { courseInteractor.getCourseHeaderData(it).toObservable() }
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onNext  = {
                    val oldEnrollmentState = (state as? CourseView.State.CourseLoaded)
                        ?.courseHeaderData
                        ?.stats
                        ?.enrollmentState

                    state = CourseView.State.CourseLoaded(it)

                    if (oldEnrollmentState !is EnrollmentState.NotEnrolledMobileTier) {
                        continueLearning()
                        resolveCourseShareTooltip(it)
                    }
                },
                onError = { state = CourseView.State.NetworkError; subscriberForEnrollmentUpdates() }
            )
    }

    private fun subscribeForLocalSubmissionsUpdates() {
        compositeDisposable += (solutionsObservable + solutionsSentObservable)
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onNext = { updateLocalSubmissionsCount() },
                onError = emptyOnErrorStub
            )
    }

    private fun updateLocalSubmissionsCount() {
        compositeDisposable += solutionsInteractor
            .fetchAttemptCacheItems(courseId, localOnly = true)
            .map { localSubmissions -> localSubmissions.count { it is SolutionItem.SubmissionItem } }
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onSuccess = { localSubmissionsCount ->
                    val oldState =
                        (state as? CourseView.State.CourseLoaded)
                        ?: return@subscribeBy

                    val courseHeaderData = oldState
                        .courseHeaderData
                        .copy(localSubmissionsCount = localSubmissionsCount)
                    state = CourseView.State.CourseLoaded(courseHeaderData)
                },
                onError = emptyOnErrorStub
            )
    }

    private fun resolveCourseShareTooltip(courseHeaderData: CourseHeaderData) {
        if (courseHeaderData.stats.enrollmentState is EnrollmentState.Enrolled) {
            view?.showCourseShareTooltip()
        }
    }

    fun handleCoursePurchasePressed() {
        if (!isNeedCheckCourseEnrollment) {
            return
        }

        isNeedCheckCourseEnrollment = false
        userCourseDisposable += courseEnrollmentInteractor
            .fetchCourseEnrollmentAfterPurchaseInWeb(courseId)
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(onError = emptyOnErrorStub)
    }

    fun openCoursePurchaseInWeb(queryParams: Map<String, List<String>>? = null) {
        isNeedCheckCourseEnrollment = true
        view?.openCoursePurchaseInWeb(courseId, queryParams)
    }

    /**
     * Continue learning
     */
    fun continueLearning() {
        val headerData = (state as? CourseView.State.CourseLoaded)
            ?.courseHeaderData
            ?.takeIf { it.stats.enrollmentState is EnrollmentState.Enrolled }
            ?: return

        courseContinuePresenterDelegateImpl.continueCourse(headerData.course, viewSource, CourseContinueInteractionSource.COURSE_SCREEN)
    }

    fun tryLessonFree(lessonId: Long, unitId: Long) {
        view?.showTrialLesson(lessonId, unitId)
    }

    /**
     * Sharing
     */
    fun shareCourse() {
        val course = (state as? CourseView.State.CourseLoaded)
            ?.courseHeaderData
            ?.course
            ?: return

        view?.shareCourse(course)
    }

    /**
     * User course operations
     */

    fun toggleUserCourse(userCourseAction: UserCourseAction) {
        val oldUserCourse = state.safeCast<CourseView.State.CourseLoaded>()
            ?.courseHeaderData
            ?.stats
            ?.enrollmentState
            ?.safeCast<EnrollmentState.Enrolled>()
            ?.userCourse
            ?: return

        val userCourse =
            when (userCourseAction) {
                UserCourseAction.ADD_ARCHIVE ->
                    oldUserCourse.copy(isArchived = true)

                UserCourseAction.REMOVE_ARCHIVE ->
                    oldUserCourse.copy(isArchived = false)

                UserCourseAction.ADD_FAVORITE ->
                    oldUserCourse.copy(isFavorite = true)

                UserCourseAction.REMOVE_FAVORITE ->
                    oldUserCourse.copy(isFavorite = false)
            }

        state = courseStateMapper.mutateEnrolledState(state) { copy(isUserCourseUpdating = true) }
        saveUserCourse(userCourse, userCourseAction)
    }

    private fun saveUserCourse(userCourse: UserCourse, userCourseAction: UserCourseAction) {
        userCourseDisposable += userCoursesInteractor
            .saveUserCourse(userCourse = userCourse)
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onSuccess = {
                    logUserCourseAction(userCourseAction, viewSource)
                    view?.showSaveUserCourseSuccess(userCourseAction)
                },
                onError = {
                    state = courseStateMapper.mutateEnrolledState(state) { copy(isUserCourseUpdating = false) }
                    view?.showSaveUserCourseError(userCourseAction)
                }
            )
    }

    fun toggleWishlist(wishlistAction: WishlistAction) {
        val courseHeaderData = state.safeCast<CourseView.State.CourseLoaded>()
            ?.courseHeaderData
            ?: return

        state = CourseView.State.CourseLoaded(
            courseHeaderData = courseHeaderData.copy(
                isWishlistUpdating = true
            )
        )
        saveWishlistAction(wishlistAction)
    }

    fun schedulePurchaseReminder() {
        compositeDisposable += coursePurchaseReminderInteractor
            .savePurchaseNotificationSchedule(courseId)
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onError = emptyOnErrorStub
            )
    }

    private fun saveWishlistAction(wishlistAction: WishlistAction) {
        compositeDisposable += wishlistInteractor
            .updateWishlistWithOperation(WishlistOperationData(courseId, wishlistAction))
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onComplete = {
                    val oldState = state.safeCast<CourseView.State.CourseLoaded>()
                        ?: return@subscribeBy
                    val isWishlisted = wishlistAction == WishlistAction.ADD
                    state = CourseView.State.CourseLoaded(oldState.courseHeaderData.copy(course = oldState.courseHeaderData.course.copy(isInWishlist = isWishlisted)))
                    logWishlistAction(wishlistAction, viewSource)
                    view?.showWishlistActionSuccess(wishlistAction)
                },
                onError = {
                    val oldState = state.safeCast<CourseView.State.CourseLoaded>()
                        ?: return@subscribeBy
                    state = CourseView.State.CourseLoaded(oldState.courseHeaderData.copy(isWishlistUpdating = false))
                    view?.showWishlistActionFailure(wishlistAction)
                }
            )
    }

    private fun subscribeForUserCoursesUpdates() {
        compositeDisposable += userCourseOperationObservable
            .filter { it.course == courseId }
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onNext = { userCourse ->
                    state = courseStateMapper.mutateEnrolledState(state) { copy(userCourse = userCourse, isUserCourseUpdating = false) }
                },
                onError = emptyOnErrorStub
            )
    }

    private fun subscribeForWishlistUpdates() {
        compositeDisposable += wishlistOperationObservable
            .filter { it.courseId == courseId }
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onNext = { wishlistOperation ->
                    val oldState = state.safeCast<CourseView.State.CourseLoaded>()
                        ?: return@subscribeBy
                    val isWishlisted = wishlistOperation.wishlistAction == WishlistAction.ADD

                    state = CourseView.State.CourseLoaded(
                        courseHeaderData = oldState.courseHeaderData.copy(
                            course = oldState.courseHeaderData.course.copy(isInWishlist = isWishlisted),
                            isWishlistUpdating = false
                        )
                    )
                },
                onError = emptyOnErrorStub
            )
    }

    private fun subscribeForPurchaseUpdates() {
        compositeDisposable += purchaseListenerBehaviorRelay
            .subscribeOn(backgroundScheduler)
            .observeOn(mainScheduler)
            .subscribeBy(
                onNext = { (billingResult, purchases) ->
                    val oldState = state.safeCast<CourseView.State.CourseLoaded>()
                        ?: return@subscribeBy

                    val updatedCoursePurchaseInfo =
                        if (billingResult.responseCode == BillingClient.BillingResponseCode.OK &&
                            purchases != null &&
                            oldState.courseHeaderData.coursePurchaseInfo !is CoursePurchaseInfo.Unavailable
                        ) {
                            courseInteractor.resolvePurchaseResult(oldState.courseHeaderData.coursePurchaseInfo, purchases)
                        } else {
                            null
                        }

                    if (updatedCoursePurchaseInfo != null) {
                        val updatedCourseHeaderData = oldState.courseHeaderData.copy(coursePurchaseInfo = updatedCoursePurchaseInfo)
                        state = CourseView.State.CourseLoaded(courseHeaderData = updatedCourseHeaderData)
                        courseInteractor.updatePurchaseData(updatedCourseHeaderData)

                        if (updatedCoursePurchaseInfo is CoursePurchaseInfo.Result &&
                            updatedCoursePurchaseInfo.purchaseState == Purchase.PurchaseState.PURCHASED
                        ) {
                            resolveShowInAppAction(updatedCourseHeaderData)
                        }
                    }
                },
                onError = emptyOnErrorStub
            )
    }

    private fun resolveShowInAppAction(courseHeaderData: CourseHeaderData) {
        coursePurchaseDataResolver
            .resolveCoursePurchaseData(courseHeaderData)
            ?.let { coursePurchaseData ->
                view?.openCoursePurchaseInApp(coursePurchaseData)
            }
    }

    /**
     * Analytics
     */
    private fun logCoursePreviewOpenedEvent(course: Course, source: CourseViewSource) {
        if (isCoursePreviewLogged) {
            return
        }
        isCoursePreviewLogged = true
        analytic.report(CoursePreviewScreenOpenedAnalyticEvent(course, source))
        analytic.report(CoursePreviewScreenOpenedAnalyticBatchEvent(course, source))
    }

    private fun logUserCourseAction(userCourseAction: UserCourseAction, source: CourseViewSource) {
        val course = state.safeCast<CourseView.State.CourseLoaded>()
            ?.courseHeaderData
            ?.course
            ?: return

        analytic.report(UserCourseActionEvent(userCourseAction, course, source))
    }

    private fun logWishlistAction(wishlistAction: WishlistAction, source: CourseViewSource) {
        val course = state.safeCast<CourseView.State.CourseLoaded>()
            ?.courseHeaderData
            ?.course
            ?: return

        val event =
            if (wishlistAction == WishlistAction.ADD) {
                CourseWishlistAddedEvent(course, source)
            } else {
                CourseWishlistRemovedEvent(course, source)
            }
        analytic.report(event)
    }
}
