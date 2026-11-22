package com.team8.notificationinsight.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.ScoringSettings
import com.team8.notificationinsight.ui.component.JudgmentBadge
import com.team8.notificationinsight.ui.component.RecordBadge
import com.team8.notificationinsight.ui.theme.AppTheme

/**
 * 판정 기준 화면(명세 1.1 7.3, CFG-01~06). 상태와 콜백만 받는다.
 * 세 점수를 5점 단위로 고치고 저장한다. 출발점 30과 기준선 60·40은 고정이라 안내만 한다.
 */
@Composable
fun ScoringSettingsScreen(
    state: ScoringUiState,
    onStep: (ScoringItem, up: Boolean) -> Unit,
    onUseDefaults: () -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sampleNotice: String? = null,
) {
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsHeader("판정 기준", onBack, sampleNotice)
        val draft = state.draft
        if (draft == null || state.phase != SettingsPhase.CONTENT) {
            SettingsLoadPlaceholder(
                state.phase,
                failureTitle = "판정 기준을 불러오지 못했어요",
                failureDetail = "기본값을 대신 쓰지 않아요. 다시 시도해 주세요.",
                onRetry = onRetry,
            )
            return@Column
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "알림마다 ${BASE_SCORE}점에서 시작해 아래 점수를 더하거나 빼요.",
                style = MaterialTheme.typography.bodyMedium,
                color = AppTheme.colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            ScoringItem.entries.forEach { item ->
                ScoreRow(item, draft, enabled = !state.saving, onStep = onStep)
            }
            FixedRules()
            Text(
                "저장하면 새로 들어오는 알림부터 적용돼요. 이미 판정된 알림은 그때 점수 그대로예요.",
                style = MaterialTheme.typography.bodySmall,
                color = AppTheme.colors.textTertiary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
        BottomActions(state, onUseDefaults, onSave, onRetry)
    }
}

@Composable
private fun ScoreRow(item: ScoringItem, draft: ScoringSettings, enabled: Boolean, onStep: (ScoringItem, Boolean) -> Unit) {
    val colors = AppTheme.colors
    val value = draft.valueOf(item)
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(item.description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                Text(
                    if (value == 0) "0점이면 이 항목은 판정에 쓰지 않아요"
                    else "${item.range.first}~${item.range.last}점 · ${ScoringSettings.STEP}점 단위",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
            StepButton("−", "${item.title} 내리기", enabled && draft.canStep(item, up = false)) { onStep(item, false) }
            Text(
                "${value}점",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                modifier = Modifier.widthIn(min = 56.dp).padding(horizontal = 4.dp),
                textAlign = TextAlign.Center,
            )
            StepButton("+", "${item.title} 올리기", enabled && draft.canStep(item, up = true)) { onStep(item, true) }
        }
    }
}

@Composable
private fun StepButton(symbol: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = description },
    ) { Text(symbol, style = MaterialTheme.typography.titleLarge) }
}

/*
 * 명세 1.1 8.1의 고정값. 분석기(RuleBasedImportanceAnalyzer)와 같은 값이며 사용자가 바꿀 수 없다.
 * 분석기 브랜치가 합쳐지면 그쪽 상수를 쓰도록 바꾼다.
 */
private const val BASE_SCORE = 30
private const val IMPORTANT_FROM = 60
private const val REVIEW_FROM = 40

/** 고정 기준(설정 대상 아님). 판정 칸 이름에 판정 배지를 그대로 써서 다른 화면과 같은 색으로 읽히게 한다. */
@Composable
private fun FixedRules() {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("고정 기준", style = MaterialTheme.typography.titleMedium)
            Text(
                "출발점 ${BASE_SCORE}점과 아래 기준선은 바꿀 수 없어요.",
                style = MaterialTheme.typography.bodySmall,
                color = AppTheme.colors.textSecondary,
            )
            listOf(
                RecordBadge.IMPORTANT to "${IMPORTANT_FROM}~100점",
                RecordBadge.REVIEW to "${REVIEW_FROM}~${IMPORTANT_FROM - 1}점",
                RecordBadge.NORMAL to "0~${REVIEW_FROM - 1}점",
            ).forEach { (badge, range) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JudgmentBadge(badge)
                    Text(range, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun BottomActions(state: ScoringUiState, onUseDefaults: () -> Unit, onSave: () -> Unit, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(16.dp)) {
        val notice = when (state.notice) {
            SaveNotice.SAVED -> "저장했어요. 새 알림부터 적용돼요."
            SaveNotice.SAVE_FAILED -> "저장 결과를 확인하지 못했어요. 다시 불러와 확인해 주세요."
            SaveNotice.REJECTED -> "현재 저장할 수 없어요. 상태를 다시 확인해 주세요."
            null -> if (state.hasChanges) "저장하지 않은 변경이 있어요." else null
        }
        if (notice != null) {
            Text(notice, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.textSecondary)
            Spacer(Modifier.height(8.dp))
        }
        if (state.notice == SaveNotice.SAVE_FAILED || state.notice == SaveNotice.REJECTED) {
            TextButton(onClick = onRetry, enabled = !state.saving) { Text("다시 불러오기") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onUseDefaults, enabled = state.canResetToDefault, modifier = Modifier.weight(1f)) {
                Text("기본값으로")
            }
            Button(onClick = onSave, enabled = state.canSave, modifier = Modifier.weight(1f)) {
                Text(if (state.saving) "저장 중" else "저장")
            }
        }
    }
}
