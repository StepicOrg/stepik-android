package org.stepik.android.view.course.ui.delegates

import android.app.Activity
import android.graphics.drawable.AnimationDrawable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.text.buildSpannedString
import androidx.core.text.strikeThrough
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.bumptech.glide.load.MultiTransformation
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.request.RequestOptions
import com.google.android.material.appbar.AppBarLayout
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import jp.wasabeef.glide.transformations.BlurTransformation
import org.stepic.droid.R
import org.stepic.droid.analytic.AmplitudeAnalytic
import org.stepic.droid.databinding.ActivityCourseBinding
import org.stepic.droid.analytic.Analytic
import org.stepic.droid.analytic.experiments.DiscountButtonAppearanceSplitTest
import org.stepic.droid.ui.util.PopupHelper
import org.stepic.droid.util.DateTimeHelper
import org.stepic.droid.util.DateTimeHelper.getPrintableOfIsoDate
import org.stepic.droid.util.resolveColorAttribute
import org.stepik.android.domain.course.analytic.BuyCoursePressedEvent
import org.stepik.android.domain.course.analytic.CourseJoinedEvent
import org.stepik.android.domain.course.analytic.CourseViewSource
import org.stepik.android.domain.course.analytic.batch.BuyCoursePressedAnalyticBatchEvent
import org.stepik.android.domain.course.model.CourseHeaderData
import org.stepik.android.domain.course.model.EnrollmentState
import org.stepik.android.domain.course_continue.analytic.CourseContinuePressedEvent
import org.stepik.android.domain.course_payments.model.DeeplinkPromoCode
import org.stepik.android.domain.course_payments.model.PromoCodeSku
import org.stepik.android.model.CourseProductKind
import org.stepik.android.presentation.course.CoursePresenter
import org.stepik.android.presentation.course.resolver.CoursePurchaseDataResolver
import org.stepik.android.presentation.course_continue.model.CourseContinueInteractionSource
import org.stepik.android.presentation.course_purchase.model.CoursePurchaseData
import org.stepik.android.presentation.user_courses.model.UserCourseAction
import org.stepik.android.presentation.wishlist.model.WishlistAction
import org.stepik.android.view.base.ui.extension.ColorExtensions
import org.stepik.android.view.course.mapper.DisplayPriceMapper
import org.stepik.android.view.course.resolver.CoursePromoCodeResolver
import org.stepik.android.view.ui.delegate.ViewStateDelegate
import ru.nobird.app.core.model.safeCast
import ru.nobird.android.view.base.ui.extension.getAllQueryParameters
import ru.nobird.android.view.base.ui.extension.getDrawableCompat
import java.util.TimeZone
import kotlin.math.abs

class CourseHeaderDelegate
@AssistedInject
constructor(
    @Assisted private val courseActivity: Activity,
    @Assisted private val courseBinding: ActivityCourseBinding,
    private val analytic: Analytic,
    @Assisted private val coursePresenter: CoursePresenter,
    private val discountButtonAppearanceSplitTest: DiscountButtonAppearanceSplitTest,
    private val displayPriceMapper: DisplayPriceMapper,
    private val coursePromoCodeResolver: CoursePromoCodeResolver,
    private val coursePurchaseDataResolver: CoursePurchaseDataResolver,
    @Assisted private val courseViewSource: CourseViewSource,
    @Assisted("isAuthorized")
    private val isAuthorized: Boolean,
    @Assisted("mustShowCourseRevenue")
    private val mustShowCourseRevenue: Boolean,
    @Assisted("showCourseRevenueAction")
    private val showCourseRevenueAction: () -> Unit,
    @Assisted("onSubmissionCountClicked")
    onSubmissionCountClicked: () -> Unit,
    @Assisted("isLocalSubmissionsEnabled")
    isLocalSubmissionsEnabled: Boolean,
    @Assisted("showCourseSearchAction")
    private val showSearchCourseAction: () -> Unit,
    @Assisted private val openShowcaseInBrowserAction: (Long) -> Unit,
    @Assisted private val coursePurchaseFlowAction: (CoursePurchaseData, Boolean) -> Unit
) {
    companion object {
        private val CourseHeaderData.enrolledState: EnrollmentState.Enrolled?
            get() = stats.enrollmentState.safeCast<EnrollmentState.Enrolled>()

        private const val EVALUATION_FRAME_DURATION_MS = 250
    }

    var courseHeaderData: CourseHeaderData? = null
        set(value) {
            field = value
            value?.let(::setCourseData)
        }

    private var courseBenefitsMenuItem: MenuItem? = null
    private var courseSearchMenuItem: MenuItem? = null
    private var dropCourseMenuItem: MenuItem? = null
    private var shareCourseMenuItem: MenuItem? = null
    private var restorePurchaseCourseMenuItem: MenuItem? = null

    private val courseStatsDelegate = CourseStatsDelegate(courseBinding.headerCourse.courseStats)
    private val courseProgressDelegate = CourseProgressDelegate(courseBinding.headerCourse.courseProgress, onSubmissionCountClicked, isLocalSubmissionsEnabled)

    private val courseCollapsingToolbar = courseBinding.courseCollapsingToolbar

    private val viewStateDelegate = ViewStateDelegate<EnrollmentState>()

    private enum class CourseHeaderBanner {
        PURCHASE_STATUS,
        SHOWCASE
    }

    init {
        initCollapsingAnimation()
        initActions()
        initViewStateDelegate()
    }

    private fun initCollapsingAnimation() {
        courseBinding.courseToolbarScrim.setBackgroundColor(ColorExtensions.colorSurfaceWithElevationOverlay(courseCollapsingToolbar.context, 4))

        courseBinding.courseAppBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { _, verticalOffset ->
            val ratio = abs(verticalOffset).toFloat() / (courseCollapsingToolbar.height - courseBinding.courseToolbar.height)
            courseBinding.courseToolbarScrim.alpha = ratio * 1.5f
        })
    }

    private fun initActions() {
        with(courseBinding.headerCourse) {
            courseOpenShowcaseAction.setOnClickListener {
                courseHeaderData?.let { openShowcaseInBrowserAction(it.courseId) }
            }

            courseEnrollAction.setOnClickListener {
                coursePresenter.enrollCourse()

                courseHeaderData?.let { headerData ->
                    analytic.report(
                        CourseJoinedEvent(
                            CourseJoinedEvent.SOURCE_PREVIEW,
                            headerData.course,
                            headerData.course.isInWishlist
                        )
                    )
                }
            }

            courseContinueAction.setOnClickListener {
                coursePresenter.continueLearning()

                courseHeaderData?.let { headerData ->
                    analytic.report(
                        CourseContinuePressedEvent(
                            headerData.course,
                            CourseContinueInteractionSource.COURSE_SCREEN,
                            courseViewSource
                        )
                    )
                }
            }

            courseWishlistAction.setOnClickListener {
                courseHeaderData?.let {
                    val action =
                        if (it.course.isInWishlist) {
                            WishlistAction.REMOVE
                        } else {
                            WishlistAction.ADD
                        }
                    coursePresenter.toggleWishlist(action)
                }
            }

            courseBuyInWebAction.setOnClickListener {
                courseHeaderData?.let(::setupBuyAction)
            }

            courseBuyInWebActionDiscounted.root.setOnClickListener {
                courseHeaderData?.let(::setupBuyAction)
            }

            courseTryFree.setOnClickListener {
                val course = courseHeaderData
                    ?.course
                    ?: return@setOnClickListener

                coursePresenter.tryLessonFree(course.previewLesson, course.previewUnit)
            }
        }
    }

    private fun buyInWebAction() {
        val queryParams = courseActivity
            .intent
            ?.data
            ?.getAllQueryParameters()

        coursePresenter.openCoursePurchaseInWeb(queryParams)
    }

    private fun initViewStateDelegate() {
        with(courseBinding.headerCourse) {
            viewStateDelegate.addState<EnrollmentState.Enrolled>(courseContinueAction)
            viewStateDelegate.addState<EnrollmentState.NotEnrolledFree>(courseEnrollAction)
            viewStateDelegate.addState<EnrollmentState.Pending>(courseEnrollmentProgress)
            viewStateDelegate.addState<EnrollmentState.NotEnrolledUnavailableIAP>(courseWishlistAction)
            viewStateDelegate.addState<EnrollmentState.NotEnrolledEnded>(courseWishlistAction)
            viewStateDelegate.addState<EnrollmentState.NotEnrolledCantBeBought>(courseWishlistAction)
            viewStateDelegate.addState<EnrollmentState.NotEnrolledWeb>(purchaseContainer)
            viewStateDelegate.addState<EnrollmentState.NotEnrolledMobileTier>(purchaseContainer)
            // viewStateDelegate.addState<EnrollmentState.NotEnrolledInApp>(courseBuyInAppAction)
        }
    }

    private fun setCourseData(courseHeaderData: CourseHeaderData) {
        val multi = MultiTransformation(BlurTransformation(), CenterCrop())
        Glide
            .with(courseActivity)
            .load(courseHeaderData.cover)
            .placeholder(R.drawable.general_placeholder)
            .apply(RequestOptions.bitmapTransform(multi))
            .into(courseBinding.courseCover)

        courseBinding.courseToolbarTitle.text = courseHeaderData.title

        val headerBinding = courseBinding.headerCourse
        val isNeedShowProgress = courseHeaderData.stats.progress != null
        headerBinding.courseProgress.root.isVisible = isNeedShowProgress
        headerBinding.courseProgressSeparator.root.isVisible = isNeedShowProgress
        headerBinding.courseStats.root.isVisible = !isNeedShowProgress

        if (courseHeaderData.stats.progress != null) {
            courseProgressDelegate.setProgress(courseHeaderData.stats.progress)
            courseProgressDelegate.setSolutionsCount(courseHeaderData.localSubmissionsCount)
        } else {
            courseStatsDelegate.setStats(courseHeaderData.stats)
        }

        val enrollmentState = courseHeaderData.stats.enrollmentState
        val banner = when {
            courseHeaderData.course.productKind == CourseProductKind.SHOWCASE -> CourseHeaderBanner.SHOWCASE
            enrollmentState is EnrollmentState.NotEnrolledUnavailableIAP ||
                enrollmentState is EnrollmentState.NotEnrolledEnded ||
                enrollmentState is EnrollmentState.NotEnrolledCantBeBought -> CourseHeaderBanner.PURCHASE_STATUS
            else -> null
        }
        val isShowcase = banner == CourseHeaderBanner.SHOWCASE
        headerBinding.courseOpenShowcaseAction.isVisible = isShowcase
        if (isShowcase) {
            headerBinding.courseContinueAction.isVisible = false
            headerBinding.courseEnrollAction.isVisible = false
            headerBinding.courseEnrollmentProgress.isVisible = false
            headerBinding.courseWishlistAction.isVisible = false
            headerBinding.purchaseContainer.isVisible = false
        } else {
            viewStateDelegate.switchState(enrollmentState)
            setupWishlistAction(courseHeaderData)
            if (enrollmentState is EnrollmentState.NotEnrolledMobileTier) {
                setupIAP(courseHeaderData)
            } else {
                setupWeb(courseHeaderData)
            }
        }

        headerBinding.courseDefaultPromoInfo.text = courseHeaderData.defaultPromoCode.defaultPromoCodeExpireDate?.let {
            val formattedDate = DateTimeHelper.getPrintableDate(it, DateTimeHelper.DISPLAY_DAY_MONTH_PATTERN, TimeZone.getDefault())
            courseActivity.getString(R.string.course_promo_code_date, formattedDate)
        }

        headerBinding.courseDefaultPromoInfo.isVisible = !isShowcase &&
            (courseHeaderData.defaultPromoCode.defaultPromoCodeExpireDate?.time ?: -1L) > DateTimeHelper.nowUtc() &&
            courseHeaderData.course.enrollment == 0L &&
            (courseHeaderData.deeplinkPromoCode == DeeplinkPromoCode.EMPTY || courseHeaderData.deeplinkPromoCode.name == courseHeaderData.defaultPromoCode.defaultPromoCodeName)

        dropCourseMenuItem?.isVisible = enrollmentState is EnrollmentState.Enrolled
        restorePurchaseCourseMenuItem?.isVisible = enrollmentState is EnrollmentState.NotEnrolledMobileTier

        headerBinding.courseTryFree.isVisible = !isShowcase &&
            courseHeaderData.course.previewLesson != 0L &&
            courseHeaderData.course.enrollment == 0L &&
            courseHeaderData.course.isPaid &&
            (enrollmentState is EnrollmentState.NotEnrolledMobileTier ||
                enrollmentState is EnrollmentState.NotEnrolledWeb ||
                enrollmentState is EnrollmentState.NotEnrolledUnavailableIAP)

        shareCourseMenuItem?.isVisible = true
        bindBanner(banner, courseHeaderData)
    }

    private fun canShowToolbarWishlist(courseHeaderData: CourseHeaderData?): Boolean =
        courseHeaderData?.course?.enrollment == 0L && isAuthorized

    private fun bindBanner(banner: CourseHeaderBanner?, courseHeaderData: CourseHeaderData) {
        val headerBinding = courseBinding.headerCourse
        headerBinding.courseFeedbackContainer.isVisible = banner == CourseHeaderBanner.PURCHASE_STATUS
        headerBinding.courseShowcaseFeedback.isVisible = banner == CourseHeaderBanner.SHOWCASE

        when (banner) {
            CourseHeaderBanner.SHOWCASE -> {
                headerBinding.courseShowcaseBody.text = buildString {
                    append(courseActivity.getString(R.string.course_showcase_body))
                    if (canShowToolbarWishlist(courseHeaderData)) {
                        append("\n\n")
                        append(courseActivity.getString(R.string.course_showcase_wishlist))
                    }
                }
            }
            CourseHeaderBanner.PURCHASE_STATUS -> {
                ViewCompat.setBackgroundTintList(
                    headerBinding.coursePurchaseFeedbackUnder,
                    AppCompatResources.getColorStateList(courseActivity, R.color.black_alpha_30)
                )
                headerBinding.coursePurchaseFeedback.text = getPurchaseFeedback(courseHeaderData)
            }
            null -> Unit
        }
    }

    private fun getPurchaseFeedback(courseHeaderData: CourseHeaderData): String =
        when (courseHeaderData.stats.enrollmentState) {
            is EnrollmentState.NotEnrolledUnavailableIAP ->
                courseActivity.getString(R.string.course_purchase_unavailable)
            is EnrollmentState.NotEnrolledEnded ->
                if (courseHeaderData.course.endDate != null) {
                    courseActivity.getString(
                        R.string.course_payments_not_available_ended,
                        getPrintableOfIsoDate(courseHeaderData.course.endDate, DateTimeHelper.DISPLAY_DAY_MONTH_YEAR_GENITIVE_PATTERN, TimeZone.getDefault())
                    )
                } else {
                    courseActivity.getString(R.string.course_payments_not_available)
                }
            is EnrollmentState.NotEnrolledCantBeBought ->
                courseActivity.getString(R.string.course_payments_cant_be_bought)
            else -> ""
        }

    private fun setupIAP(courseHeaderData: CourseHeaderData) {
        val headerBinding = courseBinding.headerCourse
        val notEnrolledMobileTierState = courseHeaderData.stats.enrollmentState as EnrollmentState.NotEnrolledMobileTier
        val promoCodeSku = when {
            courseHeaderData.deeplinkPromoCodeSku != PromoCodeSku.EMPTY ->
                courseHeaderData.deeplinkPromoCodeSku

            notEnrolledMobileTierState.promoLightSku != null -> {
                PromoCodeSku(courseHeaderData.course.defaultPromoCodeName.orEmpty(), notEnrolledMobileTierState.promoLightSku)
            }

            else ->
                PromoCodeSku.EMPTY
        }

        headerBinding.courseBuyInWebAction.text =
            if (courseHeaderData.course.displayPrice != null) {
                if (promoCodeSku.lightSku != null) {
                    displayPriceMapper.mapToDiscountedDisplayPriceSpannedString(notEnrolledMobileTierState.standardLightSku.price, promoCodeSku.lightSku.price)
                } else {
                    courseActivity.getString(R.string.course_payments_purchase_in_web_with_price, notEnrolledMobileTierState.standardLightSku.price)
                }
            } else {
                courseActivity.getString(R.string.course_payments_purchase_in_web)
            }

        headerBinding.courseBuyInWebActionDiscounted.courseBuyInWebActionDiscountedNewPrice.text =
                courseActivity.getString(R.string.course_payments_purchase_in_web_with_price, promoCodeSku.lightSku?.price)

        headerBinding.courseBuyInWebActionDiscounted.courseBuyInWebActionDiscountedOldPrice.text =
                buildSpannedString {
                    strikeThrough {
                        append(notEnrolledMobileTierState.standardLightSku.price)
                    }
                }

        setupDiscountButtons(hasDiscount = promoCodeSku.lightSku != null)
    }

    private fun setupWeb(courseHeaderData: CourseHeaderData) {
        val headerBinding = courseBinding.headerCourse
        val (_, currencyCode, promoPrice, hasPromo) = coursePromoCodeResolver.resolvePromoCodeInfo(
            courseHeaderData.deeplinkPromoCode,
            courseHeaderData.defaultPromoCode,
            courseHeaderData.course
        )

        val courseDisplayPrice = courseHeaderData.course.displayPrice

        headerBinding.courseBuyInWebAction.text =
            if (courseDisplayPrice != null) {
                if (hasPromo) {
                    displayPriceMapper.mapToDiscountedDisplayPriceSpannedString(
                        courseDisplayPrice,
                        promoPrice,
                        currencyCode
                    )
                } else {
                    courseActivity.getString(
                        R.string.course_payments_purchase_in_web_with_price,
                        courseDisplayPrice
                    )
                }
            } else {
                courseActivity.getString(R.string.course_payments_purchase_in_web)
            }

        headerBinding.courseBuyInWebActionDiscounted.courseBuyInWebActionDiscountedNewPrice.text =
            courseActivity.getString(R.string.course_payments_purchase_in_web_with_price, displayPriceMapper.mapToDisplayPriceWithCurrency(currencyCode, promoPrice))

        headerBinding.courseBuyInWebActionDiscounted.courseBuyInWebActionDiscountedOldPrice.text =
            buildSpannedString {
                strikeThrough {
                    append(courseHeaderData.course.displayPrice)
                }
            }

        setupDiscountButtons(hasDiscount = courseHeaderData.course.displayPrice != null && hasPromo)
    }

    private fun setupBuyAction(courseHeaderData: CourseHeaderData) {
        coursePresenter.schedulePurchaseReminder()
        analytic.report(BuyCoursePressedEvent(courseHeaderData.course, BuyCoursePressedEvent.COURSE_SCREEN, courseHeaderData.course.isInWishlist))
        analytic.report(BuyCoursePressedAnalyticBatchEvent(courseHeaderData.courseId))
        val coursePurchaseData = coursePurchaseDataResolver.resolveCoursePurchaseData(courseHeaderData)
        if (coursePurchaseData != null) {
            coursePurchaseFlowAction(coursePurchaseData, false)
        } else {
            buyInWebAction()
        }
    }

    private fun setupDiscountButtons(hasDiscount: Boolean) {
        val headerBinding = courseBinding.headerCourse
        if (hasDiscount) {
            when (discountButtonAppearanceSplitTest.currentGroup) {
                DiscountButtonAppearanceSplitTest.Group.DiscountTransparent -> {
                    headerBinding.courseBuyInWebAction.isVisible = false
                    headerBinding.courseBuyInWebActionDiscounted.root.isVisible = true
                }
                DiscountButtonAppearanceSplitTest.Group.DiscountGreen -> {
                    headerBinding.courseBuyInWebAction.isVisible = true
                    headerBinding.courseBuyInWebActionDiscounted.root.isVisible = false
                    ViewCompat.setBackgroundTintList(headerBinding.courseBuyInWebAction, AppCompatResources.getColorStateList(courseActivity, R.color.color_overlay_green))
                }
                DiscountButtonAppearanceSplitTest.Group.DiscountPurple -> {
                    headerBinding.courseBuyInWebAction.isVisible = true
                    headerBinding.courseBuyInWebActionDiscounted.root.isVisible = false
                    ViewCompat.setBackgroundTintList(headerBinding.courseBuyInWebAction, AppCompatResources.getColorStateList(courseActivity, R.color.color_overlay_violet))
                }
            }
        } else {
            headerBinding.courseBuyInWebAction.isVisible = true
            headerBinding.courseBuyInWebActionDiscounted.root.isVisible = false
        }
    }

    private fun setupWishlistAction(courseHeaderData: CourseHeaderData) {
        val headerBinding = courseBinding.headerCourse
        headerBinding.courseWishlistAction.isEnabled = !courseHeaderData.course.isInWishlist && !courseHeaderData.isWishlistUpdating

        val wishlistText = if (courseHeaderData.isWishlistUpdating) {
            if (courseHeaderData.course.isInWishlist) {
                courseActivity.getString(R.string.course_purchase_wishlist_removing)
            } else {
                courseActivity.getString(R.string.course_purchase_wishlist_adding)
            }
        } else {
            if (courseHeaderData.course.isInWishlist) {
                courseActivity.getString(R.string.course_purchase_wishlist_added)
            } else {
                courseActivity.getString(R.string.course_purchase_wishlist_add)
            }
        }
        headerBinding.courseWishlistAction.text = wishlistText

        if (courseHeaderData.isWishlistUpdating) {
            val evaluationDrawable = AnimationDrawable()
            evaluationDrawable.addFrame(courseActivity.getDrawableCompat(R.drawable.ic_step_quiz_evaluation_frame_1), EVALUATION_FRAME_DURATION_MS)
            evaluationDrawable.addFrame(courseActivity.getDrawableCompat(R.drawable.ic_step_quiz_evaluation_frame_2), EVALUATION_FRAME_DURATION_MS)
            evaluationDrawable.addFrame(courseActivity.getDrawableCompat(R.drawable.ic_step_quiz_evaluation_frame_3), EVALUATION_FRAME_DURATION_MS)
            evaluationDrawable.isOneShot = false

            headerBinding.courseWishlistAction.icon = evaluationDrawable
            evaluationDrawable.start()
        } else {
            headerBinding.courseWishlistAction.icon = null
        }
    }

    fun showCourseShareTooltip() {
        val menuItemView = courseBinding.courseToolbar
            .findViewById<View>(R.id.share_course)
            ?: return

        PopupHelper
            .showPopupAnchoredToView(
                courseActivity,
                menuItemView,
                courseActivity.getString(R.string.course_share_description),
                theme = PopupHelper.PopupTheme.LIGHT,
                cancelableOnTouchOutside = true,
                withArrow = true
            )
    }

    fun onOptionsMenuCreated(menu: Menu) {
        val userCourseState = courseHeaderData?.enrolledState

        courseBenefitsMenuItem = menu.findItem(R.id.course_benefits)
        courseBenefitsMenuItem?.isVisible = mustShowCourseRevenue

        courseSearchMenuItem = menu.findItem(R.id.course_search)
        courseSearchMenuItem?.isVisible = courseHeaderData?.stats?.enrollmentState is EnrollmentState.Enrolled

        menu.findItem(R.id.favorite_course)
            ?.let { favoriteCourseMenuItem ->

                favoriteCourseMenuItem.isVisible = userCourseState != null
                favoriteCourseMenuItem.isEnabled = userCourseState?.isUserCourseUpdating == false
                favoriteCourseMenuItem.title =
                    if (userCourseState?.userCourse?.isFavorite == true) {
                        courseActivity.getString(R.string.course_action_favorites_remove)
                    } else {
                        courseActivity.getString(R.string.course_action_favorites_add)
                    }
            }

        menu.findItem(R.id.archive_course)
            ?.let { archiveCourseMenuItem ->
                archiveCourseMenuItem.isVisible = userCourseState != null
                archiveCourseMenuItem.isEnabled = userCourseState?.isUserCourseUpdating == false
                archiveCourseMenuItem.title =
                    if (userCourseState?.userCourse?.isArchived == true) {
                        courseActivity.getString(R.string.course_action_archive_remove)
                    } else {
                        courseActivity.getString(R.string.course_action_archive_add)
                    }
            }

        dropCourseMenuItem = menu.findItem(R.id.drop_course)
        dropCourseMenuItem?.isVisible = courseHeaderData?.stats?.enrollmentState is EnrollmentState.Enrolled
        val dropCourseMenuItemSpan = SpannableString(dropCourseMenuItem?.title)
        dropCourseMenuItemSpan.setSpan(ForegroundColorSpan(courseCollapsingToolbar.context.resolveColorAttribute(R.attr.colorError)), 0, dropCourseMenuItemSpan.length, 0)
        dropCourseMenuItem?.title = dropCourseMenuItemSpan

        menu.findItem(R.id.wishlist_course)
            ?.let { wishlistCourseMenuItem ->
                wishlistCourseMenuItem.isVisible = canShowToolbarWishlist(courseHeaderData)
                wishlistCourseMenuItem.isEnabled = courseHeaderData?.isWishlistUpdating == false
                val (icon, title) =
                    if (courseHeaderData?.course?.isInWishlist == true) {
                        ContextCompat.getDrawable(courseActivity, R.drawable.ic_wishlist_active) to courseActivity.getString(R.string.wishlist_add_action)
                    } else {
                        ContextCompat.getDrawable(courseActivity, R.drawable.ic_wishlist_inactive) to courseActivity.getString(R.string.wishlist_remove_action)
                    }
                wishlistCourseMenuItem.icon = icon
                wishlistCourseMenuItem.title = title
            }

        shareCourseMenuItem = menu.findItem(R.id.share_course)
        shareCourseMenuItem?.isVisible = courseHeaderData != null

        restorePurchaseCourseMenuItem = menu.findItem(R.id.restore_purchase)
        restorePurchaseCourseMenuItem?.isVisible = courseHeaderData?.stats?.enrollmentState is EnrollmentState.NotEnrolledMobileTier
    }

    fun onOptionsItemSelected(item: MenuItem): Boolean =
        when (item.itemId) {
            R.id.course_benefits -> {
                showCourseRevenueAction()
                true
            }
            R.id.course_search -> {
                showSearchCourseAction()
                true
            }
            R.id.drop_course -> {
                coursePresenter.dropCourse()

                courseHeaderData?.let { headerData ->
                    analytic.reportAmplitudeEvent(
                        AmplitudeAnalytic.Course.UNSUBSCRIBED, mapOf(
                            AmplitudeAnalytic.Course.Params.COURSE to headerData.courseId
                        )
                    )
                }
                true
            }
            R.id.favorite_course -> {
                courseHeaderData?.enrolledState?.let {
                    val action =
                        if (it.userCourse.isFavorite) {
                            UserCourseAction.REMOVE_FAVORITE
                        } else {
                            UserCourseAction.ADD_FAVORITE
                        }
                    coursePresenter.toggleUserCourse(action)
                }
                true
            }
            R.id.archive_course -> {
                courseHeaderData?.enrolledState?.let {
                    val action =
                        if (it.userCourse.isArchived) {
                            UserCourseAction.REMOVE_ARCHIVE
                        } else {
                            UserCourseAction.ADD_ARCHIVE
                        }
                    coursePresenter.toggleUserCourse(action)
                }
                true
            }

            R.id.wishlist_course -> {
                courseHeaderData?.course?.let {
                    val action =
                        if (it.isInWishlist) {
                            WishlistAction.REMOVE
                        } else {
                            WishlistAction.ADD
                        }
                    coursePresenter.toggleWishlist(action)
                }
                true
            }

            R.id.share_course -> {
                coursePresenter.shareCourse()
                true
            }
            R.id.restore_purchase -> {
                val coursePurchaseData = courseHeaderData?.let(coursePurchaseDataResolver::resolveCoursePurchaseData)
                if (coursePurchaseData != null) {
                    coursePurchaseFlowAction(coursePurchaseData, true)
                }
                true
            }
            else ->
                false
        }
}