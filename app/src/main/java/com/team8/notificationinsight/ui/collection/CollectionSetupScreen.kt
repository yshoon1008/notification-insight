package com.team8.notificationinsight.ui.collection

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.ui.common.canRequestCollectionStop
import com.team8.notificationinsight.ui.common.collectionPersistenceNotice
import com.team8.notificationinsight.ui.settings.SettingsHeader

/** The same preparation screen is used from a tab or settings; its parent owns return navigation. */
@Composable
fun CollectionSetupScreen(
    context: UserContext, snapshot: CollectionSnapshot, apps: LoadState<List<AppDescriptor>>, action: CollectionActionState,
    onStart: () -> Unit, onStop: () -> Unit, onAccessSettings: () -> Unit, onRefresh: () -> Unit,
    onLoadApps: () -> Unit, onSaveApps: (Set<String>) -> Unit, onRetryPreparation: () -> Unit,
    onRetryStorage: () -> Unit, onRetryStop: () -> Unit, onBack: () -> Unit, appsOnly: Boolean = false,
) {
    val current = snapshot.takeIf { it.context == context }
    val stored = (current?.settings as? LoadState.Content)?.value?.selectedPackages ?: emptySet()
    val ready = current?.initialization == InitializationState.READY && current.settings is LoadState.Content
    val enteredAction = rememberSaveable(context.contextId, appsOnly) { action.id }
    var selecting by rememberSaveable(context.contextId, appsOnly) { mutableStateOf(appsOnly) }
    var draft by rememberSaveable(context.contextId, stateSaver = listSaver<Set<String>, String>(
        save = { it.toList() }, restore = { it.toSet() })) { mutableStateOf(stored.toSet()) }
    var confirmLeave by rememberSaveable(context.contextId) { mutableStateOf(false) }
    fun closeSelection() { confirmLeave = false; if (appsOnly) onBack() else selecting = false }
    fun leaveSelection() { if (action.busy || draft != stored) confirmLeave = true else closeSelection() }
    BackHandler(enabled = selecting) { leaveSelection() }
    LaunchedEffect(action.id, action.selectionSavedFor, action.setupCompletedFor) {
        if (action.id > enteredAction) {
            if (selecting && action.selectionSavedFor == context) closeSelection()
            else if (!selecting && action.setupCompletedFor == context) onBack()
        }
    }
    LaunchedEffect(appsOnly) { if (appsOnly) onLoadApps() }
    Column(Modifier.fillMaxSize()) {
        SettingsHeader(if (selecting) "수집할 앱 선택" else "수집 관리", { if (selecting) leaveSelection() else onBack() }, null)
        if (selecting) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("선택한 앱의 새 알림만 기기에 저장합니다. ${draft.size}개 선택", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSaveApps(draft.toSet()) }, enabled = ready && apps is LoadState.Content && !action.busy) { Text("저장") }
                    OutlinedButton(onClick = ::leaveSelection) { Text("취소") }
                    TextButton(onClick = onLoadApps, enabled = !action.busy) { Text("다시 조회") }
                }
                action.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
            when (apps) {
                LoadState.Loading -> CircularProgressIndicator(Modifier.padding(24.dp))
                is LoadState.Error -> Text("앱 목록을 불러오지 못했습니다. 기존 선택은 유지됩니다. 다시 조회해 주세요.", modifier = Modifier.padding(16.dp))
                is LoadState.Content -> {
                    val visible = apps.value.map { it.packageName }.toSet()
                    val all = apps.value + stored.filterNot { it in visible }.sorted().map { AppDescriptor(it, null) }
                    LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp)) {
                        items(all, key = { it.packageName }) { app ->
                            Row(Modifier.fillMaxWidth().clickable(enabled = ready && !action.busy) {
                                draft = if (app.packageName in draft) draft - app.packageName else draft + app.packageName
                            }.padding(vertical = 8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(app.packageName in draft, onCheckedChange = null, enabled = ready && !action.busy)
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(app.label ?: app.packageName)
                                    if (app.packageName !in visible) Text("현재 앱 목록에 없음 · 저장된 선택", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        } else LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                Text(current?.primaryState?.let(::stateLabel) ?: "수집 준비 중", style = MaterialTheme.typography.titleMedium)
                Text("수집 앱 ${stored.size}개 · ${if (current?.listenerConnected == true) "리스너 연결됨" else "리스너 연결 대기"}", style = MaterialTheme.typography.bodyMedium)
                Text("수집을 켜 두면 같은 계정으로 앱을 다시 실행할 때 준비 상태를 확인하고 재개합니다.", style = MaterialTheme.typography.bodySmall)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAccessSettings, modifier = Modifier.fillMaxWidth()) { Text("알림 접근 설정") }
                    OutlinedButton(onClick = onRefresh, enabled = ready && !action.busy, modifier = Modifier.fillMaxWidth()) { Text("상태 다시 확인") }
                    OutlinedButton(onClick = { draft = stored.toSet(); selecting = true; onLoadApps() }, enabled = ready && !action.busy, modifier = Modifier.fillMaxWidth()) { Text("수집할 앱 선택") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onStart, enabled = ready && current?.permissionGranted == true && stored.isNotEmpty() &&
                            current.environmentError == null && !current.effectiveDesired && !action.busy, modifier = Modifier.weight(1f)) { Text("수집 시작") }
                        OutlinedButton(onClick = onStop, enabled = canRequestCollectionStop(context, snapshot, action.busy), modifier = Modifier.weight(1f)) { Text("수집 중지") }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current?.initialization == InitializationState.FAILED) TextButton(onClick = onRetryPreparation, enabled = !action.busy) { Text("수집 준비 다시 시도") }
                    if (current?.storageBlock != null) {
                        Text("알림 저장 오류로 새 수집이 차단되어 있습니다.", color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = onRetryStorage, enabled = !action.busy) { Text("저장 상태 다시 확인") }
                    }
                    collectionPersistenceNotice(context, snapshot)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (current?.controlWriteError?.kind == ControlWriteKind.STOP)
                        TextButton(onClick = onRetryStop, enabled = !action.busy) { Text("중지 설정 저장 재시도") }
                    action.message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
    }
    if (confirmLeave) AlertDialog(onDismissRequest = { confirmLeave = false },
        title = { Text(if (action.busy) "저장 중인 화면 나가기" else "변경 내용을 버릴까요?") },
        text = { Text(if (action.busy) "요청한 저장은 계속 처리됩니다. 설정에서 결과를 다시 확인해 주세요." else "저장하지 않은 앱 선택은 적용되지 않습니다.") },
        confirmButton = { TextButton(onClick = ::closeSelection) { Text(if (action.busy) "나가기" else "변경 버리기") } },
        dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("계속 편집") } })
}
