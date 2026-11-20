package com.team8.notificationinsight.data.rules

import com.team8.notificationinsight.core.contract.CommandCompletion
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.CommandTicket
import com.team8.notificationinsight.core.contract.RuleRepository
import com.team8.notificationinsight.core.contract.completedTicket
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.text.isStorable
import com.team8.notificationinsight.core.text.prepareKeywordText
import com.team8.notificationinsight.data.settings.AppImportanceSettings
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 키워드 CRUD와 앱 중요도를 묶은 RuleRepository(T-10, KEY-01~09). 기기 안 저장 경계만 써서 오프라인에서도 동작한다.
 * 앱 중요도는 [AppImportanceSettings]에 그대로 넘긴다(인계 문서 1).
 *
 * @param scope 쓰기를 끝까지 마칠 앱 수준 범위. 화면이 닫혀도 저장이 취소되지 않는다.
 */
class LocalRuleRepository(
    private val store: KeywordStore,
    private val appImportance: AppImportanceSettings,
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : RuleRepository {
    // 중복 검사와 쓰기를 한 번에 하나씩 해서 동시 등록이 둘 다 통과하지 않게 한다(DB-02). Room UNIQUE는 마지막 방어선이다.
    private val writes = Mutex()

    override fun observeRules(context: UserContext): Flow<LoadState<RuleCatalog>> {
        val keywords = store.observe(context.ownerUid)
            .map<StoredKeywords, LoadState<RuleCatalog>> { LoadState.Content(RuleCatalog(it.keywords, emptyList(), it.rulesRevision)) }
            .onStart { emit(LoadState.Loading) }
            .catch { emit(LoadState.Error(AppError(AppCode.READ_FAILED, retryable = true))) }
        return combine(keywords, appImportance.observeAppRules(context)) { catalog, appRules ->
            when {
                catalog !is LoadState.Content -> catalog
                appRules is LoadState.Content -> LoadState.Content(catalog.value.copy(appRules = appRules.value))
                appRules is LoadState.Error -> appRules // 앱 중요도 읽기 실패를 "모두 보통"으로 바꾸지 않는다(APP-05)
                else -> LoadState.Loading
            }
        }
    }

    /** KEY-02·06·07: 빈 문구는 거절, 같은 UID에 같은 비교 문구가 있으면 방향·활성과 관계없이 중복. */
    override fun createKeyword(context: UserContext, draft: KeywordDraft): CommandTicket<KeywordRule> {
        val text = prepareKeywordText(draft.phrase)
        if (!text.isStorable) return rejected(AppCode.INVALID_INPUT, "phrase")
        return write(context) { current ->
            if (current.any { it.normalizedPhrase == text.normalizedPhrase }) return@write CommandResult.Rejected(Rejection(AppCode.DUPLICATE_KEYWORD, "phrase"))
            val rule = KeywordRule(KeywordRef(context.ownerUid, newId()), text.phrase, text.normalizedPhrase, draft.direction, draft.enabled)
            store.insert(rule)
            CommandResult.Applied(rule)
        }
    }

    /** KEY-03·07·09: null 항목은 그대로 둔다. 자기 자신과는 중복이 아니다. 없는 대상은 만들지 않는다. */
    override fun updateKeyword(context: UserContext, keywordId: String, patch: KeywordPatch): CommandTicket<KeywordRule> {
        val text = patch.phrase?.let(::prepareKeywordText)
        if (text != null && !text.isStorable) return rejected(AppCode.INVALID_INPUT, "phrase")
        return write(context) { current ->
            val old = current.firstOrNull { it.ref.keywordId == keywordId } ?: return@write notFound()
            val new = old.copy(
                phrase = text?.phrase ?: old.phrase,
                normalizedPhrase = text?.normalizedPhrase ?: old.normalizedPhrase,
                direction = patch.direction ?: old.direction,
                enabled = patch.enabled ?: old.enabled,
            )
            if (current.any { it.ref.keywordId != keywordId && it.normalizedPhrase == new.normalizedPhrase }) {
                return@write CommandResult.Rejected(Rejection(AppCode.DUPLICATE_KEYWORD, "phrase"))
            }
            when {
                new == old -> CommandResult.Applied(old) // 바뀐 게 없으면 규칙 버전을 올리지 않는다(DB 설계 354행)
                store.update(new) -> CommandResult.Applied(new)
                else -> notFound()
            }
        }
    }

    /** KEY-05: 비활성은 목록에 남고 새 분석에서만 빠진다. */
    override fun setKeywordEnabled(context: UserContext, keywordId: String, enabled: Boolean): CommandTicket<KeywordRule> =
        updateKeyword(context, keywordId, KeywordPatch(enabled = enabled))

    /** KEY-04: 이 키워드만 지운다. 기록·당시 분석 근거·사용자 판정은 건드리지 않는다. */
    override fun deleteKeyword(context: UserContext, keywordId: String): CommandTicket<Unit> =
        write(context) { _ -> if (store.delete(context.ownerUid, keywordId)) CommandResult.Applied(Unit) else notFound() }

    override fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance): CommandTicket<AppRule> =
        appImportance.setAppImportance(context, packageName, importance)

    /** 현재 키워드를 읽고 [block]을 잠금 안에서 실행한다. 읽기·쓰기 실패는 WRITE_FAILED로 닫고 기존 값을 보존한다(KEY-08). */
    private fun <T> write(context: UserContext, block: suspend (current: List<KeywordRule>) -> CommandResult<T>): CommandTicket<T> {
        val completion = CommandCompletion<T>()
        scope.launch {
            val result = try {
                writes.withLock { block(store.observe(context.ownerUid).first().keywords) }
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

    private fun <T> rejected(code: AppCode, field: String): CommandTicket<T> = completedTicket(CommandResult.Rejected(Rejection(code, field)))
    private fun notFound() = CommandResult.Rejected(Rejection(AppCode.NOT_FOUND))
}
