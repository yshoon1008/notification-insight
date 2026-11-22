package com.team8.notificationinsight.ui.record

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.*

@Composable
internal fun AutomaticJudgment(record: NotificationRecord) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("자동 판정 근거", style = MaterialTheme.typography.titleMedium)
            val automatic = record.validAutomaticAnalysis
            if (automatic == null) {
                Text(when (record.progress.status) {
                    AnalysisStatus.RUNNING -> "최신 내용으로 분석하고 있습니다."
                    AnalysisStatus.FAILED -> "분석에 실패했습니다. 다시 분석할 수 있습니다."
                    AnalysisStatus.EXCLUDED -> "이 유형은 자동 분석 대상에서 제외됩니다."
                    else -> "최신 내용에 대한 자동 판정이 없습니다."
                })
                return@Column
            }
            val reasons = automatic.reasons
            if (AnalysisExceptionReason.AD_LABEL in reasons.exceptionReasons) {
                Text("제목 또는 본문의 '(광고)' 표기로 일반 확정했습니다.")
                Text("점수를 계산하지 않은 판정입니다.")
            } else {
                Text("자동 ${automatic.score}점 · ${importanceLabel(automatic.importance)}")
                Text("기본 ${reasons.baseScore}점")
                Text("앱 중요도 ${appLabel(automatic.appImportanceUsed)}: ${signed(reasons.appContribution)}점")
                Text("올리는 키워드: ${signed(reasons.increaseContribution)}점 · 내리는 키워드: ${signed(reasons.decreaseContribution)}점")
                Text("알림 분류: ${signed(reasons.categoryContribution)}점")
                if (reasons.matchedKeywords.isEmpty()) Text("일치한 키워드 없음")
                else reasons.matchedKeywords.forEach {
                    Text("${if (it.direction == KeywordDirection.INCREASE) "올림" else "내림"} · ${it.phrase}")
                }
                if (AnalysisExceptionReason.NO_USABLE_TEXT in reasons.exceptionReasons) Text("분석할 제목·본문이 없어 확인이 필요합니다.")
                if (AnalysisExceptionReason.CONFLICTING_KEYWORDS in reasons.exceptionReasons) Text("올리는 문구와 내리는 문구가 함께 일치해 확인이 필요합니다.")
                Text("판정 당시 기준: 키워드 ${reasons.scoring.keywordPoints} · 앱 ${reasons.scoring.appPoints} · 분류 ${reasons.scoring.categoryPoints}점",
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("당시 사용한 설정과 근거를 표시합니다.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun ProcessingRecord(record: NotificationRecord) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("처리 기록", style = MaterialTheme.typography.titleMedium)
            Text(when (record.processing.kind) {
                ProcessingKind.CLICK_IMMEDIATE -> "바로 누름"
                ProcessingKind.CLICK_LATER -> "나중에 누름"
                ProcessingKind.CLICK_TIME_UNKNOWN -> "누름 · 시간 모름"
                ProcessingKind.DISMISS_IMMEDIATE -> "바로 지움"
                ProcessingKind.DISMISS_LATER -> "나중에 지움"
                ProcessingKind.DISMISS_TIME_UNKNOWN -> "지움 · 시간 모름"
                ProcessingKind.OTHER_REMOVED -> "앱·시스템 등의 기타 제거"
                ProcessingKind.PENDING -> "처리 전으로 확인됨"
                ProcessingKind.LONG_REMAINING -> "오래 남아 있음으로 확인됨"
                ProcessingKind.UNOBSERVED_UNKNOWN -> "현재 상태를 확인할 수 없음"
            })
            record.processing.elapsedMillis?.let { Text("최초 관측부터의 경과: ${duration(it)}") }
            Text("시스템에서 관측한 반응이며 실제 내용 열람을 확정하지 않습니다.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
private fun signed(value: Int) = if (value > 0) "+$value" else value.toString()
private fun importanceLabel(value: AutoImportance) = when (value) { AutoImportance.IMPORTANT -> "중요"; AutoImportance.NORMAL -> "일반"; AutoImportance.REVIEW -> "확인 필요" }
private fun appLabel(value: AppImportance) = when (value) { AppImportance.HIGH -> "높음"; AppImportance.NORMAL -> "보통"; AppImportance.LOW -> "낮음" }
private fun duration(ms: Long): String {
    val seconds = ms / 1_000
    return when { seconds >= 3_600 -> "${seconds / 3_600}시간 ${(seconds % 3_600) / 60}분"
        seconds >= 60 -> "${seconds / 60}분 ${seconds % 60}초"; else -> "${seconds}초" }
}
