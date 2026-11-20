package com.team8.notificationinsight.data.rules

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.settings.AppImportanceSettings
import com.team8.notificationinsight.data.settings.AppImportanceStore
import com.team8.notificationinsight.ui.keywords.keywordMessage
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 키워드 저장소 규칙(KEY-01~09). 저장 경계는 이 테스트 안의 가짜를 쓴다. */
class LocalRuleRepositoryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val alice = UserContext("alice", "ctx-a")
    private val bob = UserContext("bob", "ctx-b")
    private val store = FakeKeywordStore()
    private var ids = 0
    private val repo = LocalRuleRepository(store, AppImportanceSettings(EmptyAppStore(), scope), scope, newId = { "k${++ids}" })

    @After fun stop() = scope.cancel()

    @Test fun createTrimsAndKeepsDisplayCase() = runBlocking {
        val rule = repo.createKeyword(alice, KeywordDraft("  Zoom 링크 ")).applied()
        assertEquals("Zoom 링크", rule.phrase)
        assertEquals("zoom 링크", rule.normalizedPhrase)
        assertEquals(listOf(rule), keywords(alice))
    }

    @Test fun blankPhraseIsRejectedWithoutWriting() = runBlocking {
        assertEquals(AppCode.INVALID_INPUT, repo.createKeyword(alice, KeywordDraft("   ")).rejected())
        assertEquals(0, store.writes)
    }

    @Test fun duplicateIgnoresAsciiCaseDirectionAndEnabled() = runBlocking<Unit> {
        repo.createKeyword(alice, KeywordDraft("Zoom")).applied()
        val dup = repo.createKeyword(alice, KeywordDraft(" zoom", KeywordDirection.DECREASE, enabled = false))
        assertEquals(AppCode.DUPLICATE_KEYWORD, dup.rejected())
        assertEquals(1, keywords(alice).size)
        // 다른 UID는 따로다(AUTH-04).
        repo.createKeyword(bob, KeywordDraft("zoom")).applied()
    }

    @Test fun concurrentSameCreatesStoreOnlyOne() = runBlocking {
        val tickets = List(10) { repo.createKeyword(alice, KeywordDraft("마감")) }
        assertEquals(1, tickets.count { it.awaitResult() is CommandResult.Applied })
        assertEquals(1, keywords(alice).size)
    }

    @Test fun updateAllowsSelfButNotAnother() = runBlocking {
        val a = repo.createKeyword(alice, KeywordDraft("과제")).applied()
        repo.createKeyword(alice, KeywordDraft("마감")).applied()
        assertEquals("과제", repo.updateKeyword(alice, a.ref.keywordId, KeywordPatch(phrase = " 과제 ")).applied().phrase)
        assertEquals(AppCode.DUPLICATE_KEYWORD, repo.updateKeyword(alice, a.ref.keywordId, KeywordPatch(phrase = "마감")).rejected())
        assertEquals(AppCode.INVALID_INPUT, repo.updateKeyword(alice, a.ref.keywordId, KeywordPatch(phrase = "")).rejected())
    }

    @Test fun partialPatchKeepsOtherFieldsAndNoChangeDoesNotWrite() = runBlocking {
        val a = repo.createKeyword(alice, KeywordDraft("할인", KeywordDirection.DECREASE)).applied()
        val writes = store.writes
        repo.updateKeyword(alice, a.ref.keywordId, KeywordPatch(direction = KeywordDirection.DECREASE)).applied()
        assertEquals(writes, store.writes)
        val off = repo.setKeywordEnabled(alice, a.ref.keywordId, false).applied()
        assertEquals(a.copy(enabled = false), off)
        assertEquals(listOf(off), keywords(alice)) // 비활성도 목록에 남는다(KEY-05)
    }

    @Test fun missingTargetsAreNotFoundAndNotRecreated() = runBlocking {
        val a = repo.createKeyword(alice, KeywordDraft("배송")).applied()
        repo.deleteKeyword(alice, a.ref.keywordId).awaitResult().let { assertTrue(it is CommandResult.Applied) }
        assertEquals(AppCode.NOT_FOUND, repo.updateKeyword(alice, a.ref.keywordId, KeywordPatch(phrase = "배송")).rejected())
        assertEquals(AppCode.NOT_FOUND, repo.deleteKeyword(alice, a.ref.keywordId).rejected())
        // 다른 UID의 키워드는 고칠 수 없다.
        val b = repo.createKeyword(bob, KeywordDraft("결제")).applied()
        assertEquals(AppCode.NOT_FOUND, repo.deleteKeyword(alice, b.ref.keywordId).rejected())
        assertTrue(keywords(alice).isEmpty())
    }

    @Test fun writeFailureKeepsOldValueAndReadFailureIsAnError() = runBlocking {
        val a = repo.createKeyword(alice, KeywordDraft("과제")).applied()
        store.failWrite = true
        val failed = repo.updateKeyword(alice, a.ref.keywordId, KeywordPatch(phrase = "숙제")).awaitResult()
        assertEquals(AppCode.WRITE_FAILED, (failed as CommandResult.Failed).error.code)
        assertEquals("저장하지 못했어요. 기존 값을 그대로 둬요.", keywordMessage(failed))
        assertEquals(listOf(a), keywords(alice))
        store.failRead = true
        assertTrue(repo.observeRules(alice).settled() is LoadState.Error) // 빈 목록으로 바꾸지 않는다(KEY-01)
    }

    @Test fun eachChangeRaisesRulesRevision() = runBlocking {
        val before = (repo.observeRules(alice).settled() as LoadState.Content).value.rulesRevision
        repo.createKeyword(alice, KeywordDraft("과제")).applied()
        assertTrue((repo.observeRules(alice).settled() as LoadState.Content).value.rulesRevision > before)
    }

    // ---- 도우미 ----

    private suspend fun keywords(ctx: UserContext) = (repo.observeRules(ctx).settled() as LoadState.Content).value.keywords
    private suspend fun <T> Flow<LoadState<T>>.settled(): LoadState<T> = withTimeout(2_000) { first { it !is LoadState.Loading } }
    private suspend fun <T> com.team8.notificationinsight.core.contract.CommandTicket<T>.applied(): T =
        (awaitResult() as CommandResult.Applied).value
    private suspend fun com.team8.notificationinsight.core.contract.CommandTicket<*>.rejected(): AppCode =
        (awaitResult() as CommandResult.Rejected).reason.code

    private class FakeKeywordStore : KeywordStore {
        private val values = MutableStateFlow(StoredKeywords(emptyList(), 0))
        var failRead = false
        var failWrite = false
        var writes = 0
        override fun observe(ownerUid: String): Flow<StoredKeywords> = flow {
            if (failRead) throw IOException("read")
            emitAll(values.map { s -> s.copy(keywords = s.keywords.filter { it.ref.ownerUid == ownerUid }) })
        }
        override suspend fun insert(rule: KeywordRule) = write { it + rule }
        override suspend fun update(rule: KeywordRule): Boolean =
            values.value.keywords.any { it.ref == rule.ref }.also { if (it) write { all -> all.map { k -> if (k.ref == rule.ref) rule else k } } }
        override suspend fun delete(ownerUid: String, keywordId: String): Boolean {
            val ref = KeywordRef(ownerUid, keywordId)
            return values.value.keywords.any { it.ref == ref }.also { if (it) write { all -> all.filter { k -> k.ref != ref } } }
        }
        private fun write(change: (List<KeywordRule>) -> List<KeywordRule>) {
            if (failWrite) throw IOException("write")
            writes++
            values.update { StoredKeywords(change(it.keywords), it.rulesRevision + 1) }
        }
    }

    private class EmptyAppStore : AppImportanceStore {
        override fun observe(ownerUid: String): Flow<Map<String, AppImportance>> = flowOf(emptyMap())
        override suspend fun write(ownerUid: String, packageName: String, importance: AppImportance) = Unit
    }
}
