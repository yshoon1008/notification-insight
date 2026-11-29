package com.team8.notificationinsight.ui.record

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.format.processingSummary
import com.team8.notificationinsight.ui.theme.AppTheme

/**
 * 판정 근거(명세 1.1 8.4). 판정을 가장 크게, 적용된 항목만 한 줄씩, 맨 아래에 "합계 N점"을 작게.
 * 큰 점수 숫자와 진행 막대는 퍼센트처럼 읽히므로 쓰지 않는다. 문구는 [judgmentEvidence]에서 만든다.
 */
@Composable
internal fun AutomaticJudgment(record: NotificationRecord) {
    val evidence = record.judgmentEvidence()
    val colors = AppTheme.colors
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("판정 근거", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
            evidence.manual?.let { manual ->
                Text("직접 지정: ${manualName(manual)}", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                Text("아래는 자동 판정 근거예요", style = MaterialTheme.typography.labelMedium, color = colors.textTertiary)
                Spacer(Modifier.height(4.dp))
            }
            when (val body = evidence.body) {
                is EvidenceBody.Status -> Text(body.message, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                is EvidenceBody.Automatic -> AutomaticBody(body, emphasize = evidence.manual == null)
            }
        }
    }
}

@Composable
private fun AutomaticBody(body: EvidenceBody.Automatic, emphasize: Boolean) {
    val colors = AppTheme.colors
    val tone: Color = when (body.importance) {
        AutoImportance.IMPORTANT -> colors.important.text
        AutoImportance.REVIEW -> colors.review.text
        AutoImportance.NORMAL -> colors.textPrimary
    }
    // 직접 지정이 있으면 그쪽이 최종 판정이라 자동 판정은 한 단계 작게 둔다.
    Text(
        if (emphasize) importanceName(body.importance) else "자동 판정: ${importanceName(body.importance)}",
        style = if (emphasize) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
        color = tone,
    )
    body.filterReason?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary) }
    if (body.filterReason == null && body.items.isEmpty() && body.total != null) {
        Text("적용된 기준이 없어요", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    }
    body.items.forEach { item ->
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(item.label, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text(signedPoints(item.points), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
    }
    body.total?.let { total ->
        val label = buildString {
            append(if (body.isReference) "참고 합계 ${total}점" else "합계 ${total}점")
            append(" · 기본 ${body.baseScore}점에서 시작")
            if (body.wasClamped) append(" · 0~100점으로 맞춤")
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textTertiary, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * 처리 기록(명세 1.1 3.3): 처리 방식과 걸린 시간 한 줄. 예: "바로 누름 · 2분 뒤", "오래 남아 있음 · 3시간째".
 * 처리 방식 이름은 기록 목록·리포트와 같은 [processingSummary]를 쓴다.
 */
@Composable
internal fun ProcessingRecord(record: NotificationRecord) {
    val colors = AppTheme.colors
    val processing = record.processing
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("처리 기록", style = MaterialTheme.typography.titleSmall, color = colors.textSecondary)
            Text(
                processingLine(processingSummary(processing.kind, record.removal), processing.kind, processing.elapsedMillis),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
            )
            Text(
                "바로 = 3분 이내, 오래 = 30분 이상. 알림이 사라진 방식과 걸린 시간만 기록해요.",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textTertiary,
            )
        }
    }
}
