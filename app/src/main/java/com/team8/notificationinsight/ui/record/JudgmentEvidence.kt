package com.team8.notificationinsight.ui.record

import com.team8.notificationinsight.analysis.NotificationCategories
import com.team8.notificationinsight.core.model.*

/*
 * 알림 상세의 판정 근거(명세 1.1 8.4, DET-01~04). 화면 문구를 만드는 순수 함수라 단위 테스트로 확인한다.
 * 근거는 기록에 저장된 당시 값(AnalysisReasons)만 쓴다. 지금 설정으로 다시 계산하지 않는다(ANL-12).
 */

/** 적용된 항목 한 줄. points는 부호가 있는 값이다. */
data class EvidenceItem(val label: String, val points: Int)

sealed interface EvidenceBody {
    /** 자동 판정 결과가 없을 때 그 이유 한 줄(대기·진행·실패·분석 제외·내용 변경). */
    data class Status(val message: String, val canRetry: Boolean) : EvidenceBody

    /**
     * 자동 판정 결과. filterReason은 점수 구간보다 먼저 판정을 정한 이유 한 줄.
     * total이 null이면 점수를 계산하지 않은 판정("(광고)")이라 합계를 보이지 않는다.
     * isReference는 내용 없음·키워드 충돌처럼 합계가 판정을 정하지 않은 경우(명세 8.3 "참고 30").
     */
    data class Automatic(
        val importance: AutoImportance,
        val filterReason: String?,
        val items: List<EvidenceItem>,
        val total: Int?,
        val isReference: Boolean,
        val wasClamped: Boolean,
        /** 당시 출발점. 지금은 30 고정이지만 저장된 값을 그대로 보여 준다. */
        val baseScore: Int,
    ) : EvidenceBody
}

/** manual이 있으면 "직접 지정: 중요"를 맨 위에 두고, 자동 근거는 아래에 함께 남긴다(8.4). */
data class JudgmentEvidence(val manual: UserImportance?, val body: EvidenceBody)

fun NotificationRecord.judgmentEvidence(): JudgmentEvidence {
    val analysis = validAutomaticAnalysis
    val body = when {
        !content.isBasic -> EvidenceBody.Status("그룹 요약·지속 알림은 자동 판정에서 빼요", canRetry = false)
        analysis != null -> automaticBody(analysis, content.appLabel ?: content.packageName)
        else -> when (progress.status) {
            AnalysisStatus.WAITING -> EvidenceBody.Status("분석을 기다리고 있어요", canRetry = false)
            AnalysisStatus.RUNNING -> EvidenceBody.Status("분석하고 있어요", canRetry = false)
            AnalysisStatus.FAILED -> EvidenceBody.Status("분석하지 못했어요. 다시 분석할 수 있어요.", canRetry = true)
            // 완료됐지만 내용이 바뀐 뒤의 결과라 지금 내용의 근거로 쓰지 않는다(ANL-07).
            AnalysisStatus.COMPLETED, AnalysisStatus.EXCLUDED -> EvidenceBody.Status("알림 내용이 바뀌어 다시 판정해야 해요", canRetry = true)
        }
    }
    return JudgmentEvidence(userImportance, body)
}

/**
 * 8.4: 0점 항목은 보이지 않는다. 같은 방향 키워드가 여럿이면 한 줄에 모은다(점수는 방향마다 한 번, 8.1).
 * 순서는 키워드 → 앱 → 알림 분류로 고정한다.
 */
private fun automaticBody(analysis: AutomaticAnalysis, appLabel: String): EvidenceBody.Automatic {
    val r = analysis.reasons
    if (AnalysisExceptionReason.AD_LABEL in r.exceptionReasons) {
        return EvidenceBody.Automatic(analysis.importance, "(광고) 알림이에요", emptyList(), total = null, isReference = false, wasClamped = false, baseScore = r.baseScore)
    }
    fun phrases(direction: KeywordDirection) =
        r.matchedKeywords.filter { it.direction == direction }.joinToString("·") { "'${it.phrase}'" }
    val items = buildList {
        if (r.increaseContribution != 0) add(EvidenceItem("키워드 ${phrases(KeywordDirection.INCREASE)} 일치", r.increaseContribution))
        if (r.decreaseContribution != 0) add(EvidenceItem("키워드 ${phrases(KeywordDirection.DECREASE)} 일치", r.decreaseContribution))
        if (r.appContribution != 0) {
            val kind = if (r.appContribution > 0) "중요하게 지정한 앱" else "덜 중요하게 지정한 앱"
            add(EvidenceItem("$appLabel · $kind", r.appContribution))
        }
        if (r.categoryContribution != 0) add(EvidenceItem("알림 분류 '${categoryName(r.category)}'", r.categoryContribution))
    }
    val filterReason = when {
        AnalysisExceptionReason.NO_USABLE_TEXT in r.exceptionReasons -> "제목과 본문에 분석할 내용이 없어요"
        AnalysisExceptionReason.CONFLICTING_KEYWORDS in r.exceptionReasons -> "올리는 키워드와 내리는 키워드가 함께 있어요"
        else -> null
    }
    val raw = r.baseScore + r.appContribution + r.increaseContribution + r.decreaseContribution + r.categoryContribution
    return EvidenceBody.Automatic(
        importance = analysis.importance,
        filterReason = filterReason,
        items = items,
        total = analysis.score,
        isReference = filterReason != null,
        wasClamped = analysis.score != null && analysis.score != raw,
        baseScore = r.baseScore,
    )
}

/** Notification.category 원래 값을 화면 이름으로. 점수에 쓰는 여섯 가지만 나온다(0점은 숨기므로). */
internal fun categoryName(category: String?): String = when (category) {
    NotificationCategories.MESSAGE -> "메시지"
    NotificationCategories.MISSED_CALL -> "부재중 전화"
    NotificationCategories.EVENT -> "일정"
    NotificationCategories.REMINDER -> "리마인더"
    NotificationCategories.PROMO -> "프로모션"
    NotificationCategories.RECOMMENDATION -> "추천"
    else -> category ?: "없음"
}

fun signedPoints(points: Int): String = if (points > 0) "+$points" else "−${-points}"

/** 판정 이름. 화면에는 행동이나 해석을 붙이지 않고 판정 이름만 쓴다. */
fun importanceName(value: AutoImportance): String = when (value) {
    AutoImportance.IMPORTANT -> "중요"
    AutoImportance.REVIEW -> "확인 필요"
    AutoImportance.NORMAL -> "일반"
}

fun manualName(value: UserImportance): String = when (value) {
    UserImportance.IMPORTANT -> "중요"
    UserImportance.NORMAL -> "일반"
}

/**
 * 처리 기록 한 줄(명세 1.1 3.3): "바로 누름 · 2분 뒤", "오래 남아 있음 · 3시간째".
 * 제거된 알림은 "뒤", 아직 남아 있는 알림은 "째". 시간을 재지 못했으면 처리 방식 이름만 쓴다(시간 모름).
 */
fun processingLine(summary: String, kind: ProcessingKind, elapsedMillis: DurationMillis?): String {
    if (elapsedMillis == null) return summary
    val suffix = when (kind) {
        ProcessingKind.PENDING, ProcessingKind.LONG_REMAINING -> "째"
        ProcessingKind.UNOBSERVED_UNKNOWN, ProcessingKind.CLICK_TIME_UNKNOWN, ProcessingKind.DISMISS_TIME_UNKNOWN -> return summary
        else -> " 뒤"
    }
    return "$summary · ${durationText(elapsedMillis)}$suffix"
}

/** 1분 미만은 초, 1시간 미만은 분, 하루 미만은 시간(분), 그 이상은 일(시간). */
fun durationText(millis: DurationMillis): String {
    val seconds = millis / 1_000
    val minutes = seconds / 60
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "${seconds}초"
        hours < 1 -> "${minutes}분"
        days < 1 -> if (minutes % 60 == 0L) "${hours}시간" else "${hours}시간 ${minutes % 60}분"
        else -> if (hours % 24 == 0L) "${days}일" else "${days}일 ${hours % 24}시간"
    }
}
