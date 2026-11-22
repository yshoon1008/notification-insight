package com.team8.notificationinsight.ui.keywords

import com.team8.notificationinsight.ui.theme.AppTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.KeywordDirection
import com.team8.notificationinsight.core.model.KeywordRule
import com.team8.notificationinsight.ui.settings.SettingsHeader
import com.team8.notificationinsight.ui.settings.SettingsLoadPlaceholder
import com.team8.notificationinsight.ui.settings.SettingsPhase

data class KeywordActions(val retry: () -> Unit, val addSuggestion: (String, KeywordDirection) -> Unit,
    val openEdit: (String) -> Unit, val setEnabled: (String, Boolean) -> Unit, val delete: (String) -> Unit,
    val dismissMessage: () -> Unit, val openNew: () -> Unit, val cancelEdit: () -> Unit,
    val editPhrase: (String) -> Unit, val editDirection: (KeywordDirection) -> Unit, val saveEdit: () -> Unit)

private fun KeywordDirection.label() = if (this == KeywordDirection.INCREASE) "중요도 올림" else "중요도 내림"

/** 키워드 화면(T-16, KEY-01~10). 상태와 콜백을 받는다. 삭제는 확인을 받은 뒤 보낸다(KEY-04). */
@Composable
fun KeywordScreen(
    state: KeywordUiState,
    actions: KeywordActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    sampleNotice: String? = null,
) {
    var confirmDelete by remember { mutableStateOf<KeywordRule?>(null) }
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsHeader("키워드", onBack, sampleNotice)
        if (state.phase != SettingsPhase.CONTENT) {
            SettingsLoadPlaceholder(
                state.phase,
                failureTitle = "키워드를 불러오지 못했어요",
                failureDetail = "저장된 키워드는 그대로 있어요. 다시 시도해 주세요.",
                onRetry = actions.retry,
            )
            return@Column
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    "제목이나 본문에 이 문구가 들어간 알림의 중요도를 올리거나 내려요. 바꾼 값은 새로 들어오는 알림부터 적용돼요.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            if (state.showSuggestions) item { Suggestions(state, actions.addSuggestion) }
            items(state.keywords, key = { it.ref.keywordId }) { rule ->
                KeywordRow(rule, busy = rule.ref.keywordId in state.busy, actions.openEdit, actions.setEnabled) { confirmDelete = rule }
            }
        }
        if (state.message != null) {
            Text(
                state.message,
                style = MaterialTheme.typography.labelMedium,
                color = AppTheme.colors.textSecondary,
                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = actions.dismissMessage).padding(16.dp),
            )
        }
        Button(onClick = actions.openNew, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("키워드 추가") }
    }

    state.editor?.let { EditorDialog(it, actions) }
    confirmDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("'${rule.phrase}' 삭제") },
            text = { Text("이 키워드만 지워요. 이미 받은 알림과 그때의 판정 근거는 그대로 남아요.") },
            confirmButton = { TextButton(onClick = { actions.delete(rule.ref.keywordId); confirmDelete = null }) { Text("삭제") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("취소") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Suggestions(state: KeywordUiState, onAdd: (String, KeywordDirection) -> Unit) {
    Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("아직 키워드가 없어요. 눌러서 추가해 보세요.", style = MaterialTheme.typography.titleSmall)
        KeywordDirection.entries.forEach { direction ->
            Text(direction.label(), style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.textTertiary)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SUGGESTED_KEYWORDS.filter { it.second == direction }.forEach { (phrase, dir) ->
                    AssistChip(onClick = { onAdd(phrase, dir) }, enabled = phrase !in state.busy, label = { Text("+ $phrase") })
                }
            }
        }
    }
}

@Composable
private fun KeywordRow(
    rule: KeywordRule,
    busy: Boolean,
    onEdit: (String) -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = AppTheme.colors
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, modifier = Modifier.clickable(enabled = !busy) { onEdit(rule.ref.keywordId) }) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(rule.phrase, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (rule.enabled) MaterialTheme.colorScheme.onSurface else colors.textTertiary)
                Text(
                    rule.direction.label() + if (rule.enabled) "" else " · 꺼짐",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textTertiary,
                )
            }
            Switch(checked = rule.enabled, onCheckedChange = { onSetEnabled(rule.ref.keywordId, it) }, enabled = !busy)
            TextButton(onClick = onDelete, enabled = !busy) { Text("삭제") }
        }
    }
}

@Composable
private fun EditorDialog(editor: KeywordEditor, actions: KeywordActions) {
    AlertDialog(
        onDismissRequest = { if (!editor.saving) actions.cancelEdit() },
        title = { Text(if (editor.keywordId == null) "키워드 추가" else "키워드 수정") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = editor.phrase,
                    onValueChange = actions.editPhrase,
                    label = { Text("문구") },
                    singleLine = true,
                    isError = editor.error != null,
                    supportingText = editor.error?.let { { Text(it) } },
                    enabled = !editor.saving,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KeywordDirection.entries.forEach { direction ->
                        FilterChip(
                            selected = editor.direction == direction,
                            onClick = { actions.editDirection(direction) },
                            enabled = !editor.saving,
                            label = { Text(direction.label()) },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = actions.saveEdit, enabled = !editor.saving) { Text(if (editor.saving) "저장 중" else "저장") } },
        dismissButton = { TextButton(onClick = actions.cancelEdit, enabled = !editor.saving) { Text("취소") } },
    )
}
