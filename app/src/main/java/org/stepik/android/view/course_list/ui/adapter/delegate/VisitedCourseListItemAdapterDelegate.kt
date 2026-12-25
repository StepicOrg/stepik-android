package org.stepik.android.view.course_list.ui.adapter.delegate

import android.view.View
import android.view.ViewGroup
import androidx.annotation.ColorRes
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.text.buildSpannedString
import androidx.core.text.strikeThrough
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import dev.androidbroadcast.vbpd.viewBinding
import com.bumptech.glide.Glide
import org.stepic.droid.R
import org.stepic.droid.analytic.Analytic
import org.stepic.droid.databinding.ItemVisitedCourseBinding
import org.stepic.droid.util.DateTimeHelper
import org.stepic.droid.util.displayShowcasePrice
import org.stepik.android.domain.course.analytic.CourseCardSeenAnalyticEvent
import org.stepik.android.domain.course.analytic.batch.CourseCardSeenAnalyticBatchEvent
import org.stepik.android.domain.course.model.EnrollmentState
import org.stepik.android.domain.course_list.model.CourseListItem
import org.stepik.android.domain.course_payments.mapper.DefaultPromoCodeMapper
import org.stepik.android.domain.course_payments.model.DefaultPromoCode
import org.stepik.android.view.course.mapper.DisplayPriceMapper
import ru.nobird.android.ui.adapterdelegates.AdapterDelegate
import ru.nobird.android.ui.adapterdelegates.DelegateViewHolder

class VisitedCourseListItemAdapterDelegate(
    private val analytic: Analytic,
    private val onItemClicked: (CourseListItem.Data) -> Unit,
    private val defaultPromoCodeMapper: DefaultPromoCodeMapper,
    private val displayPriceMapper: DisplayPriceMapper
) : AdapterDelegate<CourseListItem, DelegateViewHolder<CourseListItem>>() {
    override fun isForViewType(position: Int, data: CourseListItem): Boolean =
        data is CourseListItem.Data

    override fun onCreateViewHolder(parent: ViewGroup): DelegateViewHolder<CourseListItem> {
        val parentWidth = parent.measuredWidth - parent.paddingLeft - parent.paddingRight
        val itemMargin = parent.resources.getDimensionPixelSize(R.dimen.course_item_margin) * 2
        val itemView = createView(parent, R.layout.item_visited_course)
        val itemCount = parentWidth / (itemView.resources.getDimensionPixelSize(R.dimen.visited_course_item_width) + itemMargin)

        val itemWidth = parentWidth / itemCount - itemMargin
        itemView.updateLayoutParams { width = itemWidth }
        return ViewHolder(itemView)
    }

    private inner class ViewHolder(root: View) : DelegateViewHolder<CourseListItem>(root) {
        private val viewBinding: ItemVisitedCourseBinding by viewBinding { ItemVisitedCourseBinding.bind(root) }

        init {
            root.setOnClickListener { (itemData as? CourseListItem.Data)?.let(onItemClicked) }
        }

        override fun onBind(data: CourseListItem) {
            data as CourseListItem.Data

            Glide
                .with(context)
                .asBitmap()
                .load(data.course.cover)
                .placeholder(R.drawable.general_placeholder)
                .fitCenter()
                .into(viewBinding.courseItemImage)

            viewBinding.courseItemName.text = data.course.title

            val isEnrolled = data.course.enrollment != 0L
            val isFreeShowcase = data.course.displayShowcasePrice()

            val defaultPromoCode = defaultPromoCodeMapper.mapToDefaultPromoCode(data.course)
            val mustShowDefaultPromoCode = defaultPromoCode != DefaultPromoCode.EMPTY &&
                    (defaultPromoCode.defaultPromoCodeExpireDate == null || defaultPromoCode.defaultPromoCodeExpireDate.time > DateTimeHelper.nowUtc())

            val (@ColorRes textColor, displayPrice) =
                when {
                    isEnrolled ->
                        R.color.material_on_surface_disabled to context.resources.getString(R.string.visited_courses_enrolled)

                    isFreeShowcase ->
                        R.color.color_on_surface_emphasis_medium to context.getString(R.string.course_list_showcase_price)

                    data.course.isPaid ->
                        if (data.courseStats.enrollmentState is EnrollmentState.NotEnrolledMobileTier) {
                            handleCoursePriceMobileTiers(data.courseStats.enrollmentState)
                        } else {
                            handleCoursePrice(data, defaultPromoCode)
                        }

                    else ->
                        R.color.color_overlay_green to context.resources.getString(R.string.course_list_free)
                }

            viewBinding.coursePrice.setTextColor(AppCompatResources.getColorStateList(context, textColor))
            viewBinding.coursePrice.text = displayPrice

            viewBinding.courseOldPrice.isVisible = mustShowDefaultPromoCode && !isEnrolled && !isFreeShowcase
            viewBinding.courseOldPrice.text = buildSpannedString {
                strikeThrough {
                    if (data.courseStats.enrollmentState is EnrollmentState.NotEnrolledMobileTier) {
                        append(data.courseStats.enrollmentState.standardLightSku.price)
                    } else {
                        append(data.course.displayPrice ?: "")
                    }
                }
            }

            viewBinding.courseListWishlist.isVisible = !isEnrolled && data.course.isInWishlist

            analytic.report(CourseCardSeenAnalyticEvent(data.course.id, data.source))
            analytic.report(CourseCardSeenAnalyticBatchEvent(data.course.id, data.source))
        }
    }

    private fun handleCoursePrice(data: CourseListItem.Data, defaultPromoCode: DefaultPromoCode): Pair<Int, String?> =
        if (defaultPromoCode != DefaultPromoCode.EMPTY && (defaultPromoCode.defaultPromoCodeExpireDate == null || defaultPromoCode.defaultPromoCodeExpireDate.time > DateTimeHelper.nowUtc())) {
            R.color.color_overlay_red to displayPriceMapper.mapToDisplayPriceWithCurrency(data.course.currencyCode ?: "", defaultPromoCode.defaultPromoCodePrice)
        } else {
            R.color.color_overlay_violet to data.course.displayPrice
        }

    private fun handleCoursePriceMobileTiers(enrollmentState: EnrollmentState.NotEnrolledMobileTier): Pair<Int, String?> =
        if (enrollmentState.promoLightSku != null) {
            R.color.color_overlay_red to enrollmentState.promoLightSku.price
        } else {
            R.color.color_overlay_violet to enrollmentState.standardLightSku.price
        }
}
