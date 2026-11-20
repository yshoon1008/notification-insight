package com.team8.notificationinsight.data.settings

import com.team8.notificationinsight.core.contract.CommandCompletion
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.ScoringSettingsRepository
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
 * 판정 기준 저장소(명세 1.1 7.3, CFG-01~06). 기기 안 저장 경계([ScoringSettingsStore])만 쓰므로 오프라인에서도 동작한다.
 *
 * @param scope 쓰기를 끝까지 마칠 범위. 화면이 닫혀도 저장이 취소되지 않도록 앱 수준 범위를 넘긴다.
 */
class LocalScoringSettingsRepository(
    private val store: ScoringSettingsStore,
    private val scope: CoroutineScope,
) : ScoringSettingsRepository {
    private val writes = Mutex()

    /** CFG-05: 저장한 적 없으면 기본값, 읽기 실패는 오류. 실패를 기본값으로 바꾸지 않는다. */
    override fun observeScoring(context: UserContext): Flow<LoadState<ScoringSettings>> =
        store.observe(context.ownerUid)
            .map<ScoringSettings?, LoadState<ScoringSettings>> { LoadState.Content(it ?: ScoringSettings.DEFAULT) }
            .onStart { emit(LoadState.Loading) }
            .catch { emit(LoadState.Error(AppError(AppCode.READ_FAILED, retryable = true))) }

    /**
     * CFG-01: 범위·5점 단위를 벗어나면 저장하지 않고 거절한다.
     * 쓰기는 요청 순서대로 하나씩 한다. 저장 성공 뒤 새로 시작하는 분석부터 적용된다(CFG-04).
     */
    override fun setScoring(context: UserContext, settings: ScoringSettings): CommandTicket<ScoringSettings> {
        if (!settings.isValid) {
            return completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT, inputField = "scoring")))
        }
        val completion = CommandCompletion<ScoringSettings>()
        scope.launch {
            val result = try {
                writes.withLock { store.write(context.ownerUid, settings) }
                CommandResult.Applied(settings)
            } catch (e: CancellationException) {
                // 앱 범위가 끝나면 기다리는 쪽이 멈춰 있지 않도록 실패로 닫는다.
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
