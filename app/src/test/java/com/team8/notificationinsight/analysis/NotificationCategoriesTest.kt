package com.team8.notificationinsight.analysis

import android.app.Notification
import org.junit.Assert.assertEquals
import org.junit.Test

/** 문자열 상수가 Android 값과 어긋나면 분류 점수가 조용히 0점이 되므로 직접 비교한다. 컴파일 시 인라인되는 상수라 JVM 테스트에서 읽을 수 있다. */
class NotificationCategoriesTest {
    @Test fun constantsMatchTheAndroidCategoryValues() {
        assertEquals(Notification.CATEGORY_MESSAGE, NotificationCategories.MESSAGE)
        assertEquals(Notification.CATEGORY_MISSED_CALL, NotificationCategories.MISSED_CALL)
        assertEquals(Notification.CATEGORY_EVENT, NotificationCategories.EVENT)
        assertEquals(Notification.CATEGORY_REMINDER, NotificationCategories.REMINDER)
        assertEquals(Notification.CATEGORY_PROMO, NotificationCategories.PROMO)
        assertEquals(Notification.CATEGORY_RECOMMENDATION, NotificationCategories.RECOMMENDATION)
    }

    @Test fun signalsFollowTheSpecTable() {
        listOf(Notification.CATEGORY_MESSAGE, Notification.CATEGORY_MISSED_CALL, Notification.CATEGORY_EVENT, Notification.CATEGORY_REMINDER)
            .forEach { assertEquals(it, CategorySignal.RAISE, NotificationCategories.signalOf(it)) }
        listOf(Notification.CATEGORY_PROMO, Notification.CATEGORY_RECOMMENDATION)
            .forEach { assertEquals(it, CategorySignal.LOWER, NotificationCategories.signalOf(it)) }
        listOf(Notification.CATEGORY_EMAIL, Notification.CATEGORY_SOCIAL, null)
            .forEach { assertEquals(it.toString(), CategorySignal.NONE, NotificationCategories.signalOf(it)) }
    }
}
