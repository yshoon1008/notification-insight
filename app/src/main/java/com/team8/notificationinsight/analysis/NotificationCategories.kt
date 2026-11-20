package com.team8.notificationinsight.analysis

/** 알림 분류가 점수를 올리는지 내리는지(명세 1.1 8.1 알림 분류 표). */
enum class CategorySignal { RAISE, LOWER, NONE }

/**
 * Notification.category 값 분류. 값은 android.app.Notification.CATEGORY_* 문자열과 같다
 * (NotificationCategoriesTest에서 확인). 분석기를 Android 의존성 없이 두려고 문자열로 갖고 있다.
 */
object NotificationCategories {
    const val MESSAGE = "msg"
    const val MISSED_CALL = "missed_call"
    const val EVENT = "event"
    const val REMINDER = "reminder"
    const val PROMO = "promo"
    const val RECOMMENDATION = "recommendation"

    private val raising = setOf(MESSAGE, MISSED_CALL, EVENT, REMINDER)
    private val lowering = setOf(PROMO, RECOMMENDATION)

    /** 명세 1.1 8.1: 올리는 분류 넷, 내리는 분류 둘, 그 밖의 분류와 분류 없음은 0점. */
    fun signalOf(category: String?): CategorySignal = when (category) {
        in raising -> CategorySignal.RAISE
        in lowering -> CategorySignal.LOWER
        else -> CategorySignal.NONE
    }
}
