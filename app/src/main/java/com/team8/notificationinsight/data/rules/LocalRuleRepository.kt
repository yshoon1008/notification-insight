package com.team8.notificationinsight.data.rules

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.text.isStorable
import com.team8.notificationinsight.core.text.prepareKeywordText
import com.team8.notificationinsight.data.settings.AppImportanceSettings
import java.util.UUID
import kotlinx.coroutines.flow.*

/** Team keyword CRUD; all checks/writes now use the same FIFO as collection and analysis. */
internal class LocalRuleRepository(private val store: KeywordStore, private val appImportance: AppImportanceSettings,
    private val commands: RuleCommands, private val newId: () -> String = { UUID.randomUUID().toString() }) : RuleRepository {
    override fun observeRules(context: UserContext): Flow<LoadState<RuleCatalog>> = commands.observe(context) {
        combine(store.observe(context.ownerUid), appImportance.storedRules(context.ownerUid)) { keywords, apps ->
            RuleCatalog(keywords.keywords, apps, keywords.rulesRevision)
        }
    }
    override fun createKeyword(context: UserContext, draft: KeywordDraft): CommandTicket<KeywordRule> {
        if (commands.current() != context) return rejected(AppCode.STALE_CONTEXT)
        val text = prepareKeywordText(draft.phrase)
        if (!text.isStorable) return rejected(AppCode.INVALID_INPUT, "phrase")
        return write(context) { current ->
            if (current.any { it.normalizedPhrase == text.normalizedPhrase }) return@write rejectedResult(AppCode.DUPLICATE_KEYWORD, "phrase")
            val rule = KeywordRule(KeywordRef(context.ownerUid, newId()), text.phrase, text.normalizedPhrase, draft.direction, draft.enabled)
            store.insert(rule)
            CommandResult.Applied(rule)
        }
    }
    override fun updateKeyword(context: UserContext, keywordId: String, patch: KeywordPatch): CommandTicket<KeywordRule> {
        if (commands.current() != context) return rejected(AppCode.STALE_CONTEXT)
        val text = patch.phrase?.let(::prepareKeywordText)
        if (keywordId.isBlank() || (text != null && !text.isStorable)) return rejected(AppCode.INVALID_INPUT, "phrase")
        return write(context) { current ->
            val old = current.firstOrNull { it.ref.keywordId == keywordId } ?: return@write rejectedResult(AppCode.NOT_FOUND)
            val next = old.copy(phrase = text?.phrase ?: old.phrase, normalizedPhrase = text?.normalizedPhrase ?: old.normalizedPhrase,
                direction = patch.direction ?: old.direction, enabled = patch.enabled ?: old.enabled)
            if (current.any { it.ref.keywordId != keywordId && it.normalizedPhrase == next.normalizedPhrase })
                return@write rejectedResult(AppCode.DUPLICATE_KEYWORD, "phrase")
            if (next == old || store.update(next)) CommandResult.Applied(next) else rejectedResult(AppCode.NOT_FOUND)
        }
    }
    override fun setKeywordEnabled(context: UserContext, keywordId: String, enabled: Boolean) = updateKeyword(context, keywordId, KeywordPatch(enabled = enabled))
    override fun deleteKeyword(context: UserContext, keywordId: String): CommandTicket<Unit> {
        if (commands.current() != context) return rejected(AppCode.STALE_CONTEXT)
        if (keywordId.isBlank()) return rejected(AppCode.INVALID_INPUT)
        return write(context) { if (store.delete(context.ownerUid, keywordId)) CommandResult.Applied(Unit) else rejectedResult(AppCode.NOT_FOUND) }
    }
    override fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance) = appImportance.setAppImportance(context, packageName, importance)
    private fun <T> write(context: UserContext, block: suspend (List<KeywordRule>) -> CommandResult<T>): CommandTicket<T> = commands.submit(context) {
        try { block(store.observe(context.ownerUid).first().keywords) } catch (failure: RuleStoreException) {
            if (failure.error.code == AppCode.DUPLICATE_KEYWORD) rejectedResult(AppCode.DUPLICATE_KEYWORD, "phrase") else throw failure
        }
    }
    private fun rejectedResult(code: AppCode, field: String? = null) = CommandResult.Rejected(Rejection(code, field))
    private fun <T> rejected(code: AppCode, field: String? = null): CommandTicket<T> = completedTicket(rejectedResult(code, field))
}
