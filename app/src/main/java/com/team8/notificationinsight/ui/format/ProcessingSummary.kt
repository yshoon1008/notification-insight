package com.team8.notificationinsight.ui.format

import android.service.notification.NotificationListenerService.REASON_GROUP_SUMMARY_CANCELED
import com.team8.notificationinsight.core.model.ProcessingKind
import com.team8.notificationinsight.core.model.RemovalObservation

internal fun processingSummary(kind: ProcessingKind, removal: RemovalObservation? = null): String = when (kind) {
    ProcessingKind.CLICK_IMMEDIATE -> "바로 누름"
    ProcessingKind.CLICK_LATER -> "나중에 누름"
    ProcessingKind.CLICK_TIME_UNKNOWN -> "누름 · 시간 모름"
    ProcessingKind.DISMISS_IMMEDIATE -> "바로 지움"
    ProcessingKind.DISMISS_LATER -> "나중에 지움"
    ProcessingKind.DISMISS_TIME_UNKNOWN -> "지움 · 시간 모름"
    ProcessingKind.PENDING -> "처리 전"
    ProcessingKind.LONG_REMAINING -> "오래 남아 있음"
    ProcessingKind.UNOBSERVED_UNKNOWN -> "못 봄 · 현재 상태 모름"
    ProcessingKind.OTHER_REMOVED -> if (removal?.rawReason == REASON_GROUP_SUMMARY_CANCELED)
        "묶음과 함께 제거됨" else "기타 제거"
}
