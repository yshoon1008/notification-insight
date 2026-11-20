package com.team8.notificationinsight.data.settings

import com.team8.notificationinsight.core.contract.CommandCompletion
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.completedTicket
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 앱 중요도 저장·조회(명세 1.1 7.2, APP-01~06). 1.1에서 김현우 담당.
 *
 * 공통 계약상 앱 중요도는 RuleRepository(observeRules의 appRules, setAppImportance)로 노출된다.
 * RuleRepository 구현(진승재 님)은 이 두 동작을 이 클래스에 그대로 넘기면 된다:
 * - observeRules: [observeAppRules]의 결과를 RuleCatalog.appRules로 합친다. 이쪽이 Error면 전체도 Error로 둔다.
 * - setAppImportance: [setAppImportance]를 그대로 반환한다.
 *
 * 판정 결과로 중요도를 바꾸는 경로는 없다(APP-06). 바뀐 값은 저장 성공 뒤 새로 시작하는 분석부터 쓴다(APP-05).
 */
class AppImportanceSettings(
    private val store: AppImportanceStore,
    private val scope: CoroutineScope,
) {
    private val writes = Mutex()

    /**
     * 보통이 아닌 앱만 담는다. 목록에 없는 앱은 보통이다(APP-01). 표시명은 저장하지 않으므로 label은 null이다.
     * 읽기 실패는 오류로 둔다. 실패를 "모두 보통"으로 바꾸지 않는다(APP-05, ANL-02).
     */
    fun observeAppRules(context: UserContext): Flow<LoadState<List<AppRule>>> =
        store.observe(context.ownerUid)
            .map<Map<String, AppImportance>, LoadState<List<AppRule>>> { stored ->
                LoadState.Content(
                    stored.filterValues { it != AppImportance.NORMAL }
                        .map { (pkg, importance) -> AppRule(pkg, label = null, importance = importance) }
                        .sortedBy { it.packageName },
                )
            }
            .onStart { emit(LoadState.Loading) }
            .catch { emit(LoadState.Error(AppError(AppCode.READ_FAILED, retryable = true))) }

    /** 개별 초기화는 NORMAL로 부른다(APP-03). 수집 선택·키워드·기록은 건드리지 않는다. */
    fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance): CommandTicket<AppRule> {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) {
            return completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT, inputField = "packageName")))
        }
        val completion = CommandCompletion<AppRule>()
        scope.launch {
            val result = try {
                writes.withLock { store.write(context.ownerUid, pkg, importance) }
                CommandResult.Applied(AppRule(pkg, label = null, importance = importance))
            } catch (e: CancellationException) {
                completion.complete(CommandResult.Failed(AppError(AppCode.WRITE_FAILED, retryable = true)))
                throw e
            } catch (e: Exception) {
                CommandResult.Failed(AppError(AppCode.WRITE_FAILED, retryable = true))
            }
            completion.complete(result)
        }
        return completion.ticket
    }
}
