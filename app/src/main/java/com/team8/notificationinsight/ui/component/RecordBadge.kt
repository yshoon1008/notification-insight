package com.team8.notificationinsight.ui.component

import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.core.model.NotificationRecord

/**
 * 목록·상세에 붙는 판정 배지 하나. 판정이 있으면 판정을, 없으면 그 이유(분석 상태)를 보여 준다.
 * 대기·실패를 일반이나 0점으로 채우지 않는다(명세 1.1 4.4).
 */
enum class RecordBadge(val text: String) {
    IMPORTANT("중요"),
    REVIEW("확인 필요"),
    NORMAL("일반"),
    WAITING("분석 대기"),
    RUNNING("분석 중"),
    FAILED("분석 실패"),
    EXCLUDED("분석 제외"),
    UNCLASSIFIED("미분류"),
}

/**
 * 명세 1.1 4.4: 최종 판정(직접 지정 우선, 없으면 유효한 자동 판정)이 있으면 그것을 쓴다.
 * 없으면 분석 제외 유형인지, 그다음 분석 상태로 이유를 고른다. 완료됐지만 현재 내용에 맞지 않는 결과는 미분류다.
 */
fun NotificationRecord.badge(): RecordBadge {
    when (finalImportance) {
        AutoImportance.IMPORTANT -> return RecordBadge.IMPORTANT
        AutoImportance.REVIEW -> return RecordBadge.REVIEW
        AutoImportance.NORMAL -> return RecordBadge.NORMAL
        null -> Unit
    }
    if (!content.isBasic) return RecordBadge.EXCLUDED
    return when (progress.status) {
        AnalysisStatus.WAITING -> RecordBadge.WAITING
        AnalysisStatus.RUNNING -> RecordBadge.RUNNING
        AnalysisStatus.FAILED -> RecordBadge.FAILED
        AnalysisStatus.COMPLETED, AnalysisStatus.EXCLUDED -> RecordBadge.UNCLASSIFIED
    }
}
