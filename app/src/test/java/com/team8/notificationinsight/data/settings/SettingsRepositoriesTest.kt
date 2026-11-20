package com.team8.notificationinsight.data.settings

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** 판정 기준(CFG)·앱 중요도(APP) 저장소 규칙. 저장 경계는 이 테스트 안의 가짜를 쓴다. */
class SettingsRepositoriesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val alice = UserContext("alice", "ctx-a")
    private val bob = UserContext("bob", "ctx-b")

    @After fun stop() = scope.cancel()

    // ---- 판정 기준 ----

    @Test fun unsetScoringReadsAsTheDefault() = runBlocking {
        val repo = LocalScoringSettingsRepository(FakeScoringStore(), scope)
        assertEquals(LoadState.Content(ScoringSettings.DEFAULT), repo.observeScoring(alice).settled())
    }

    @Test fun aFailedScoringReadIsAnErrorNotTheDefault() = runBlocking {
        val repo = LocalScoringSettingsRepository(FakeScoringStore(failRead = true), scope)
        val load = repo.observeScoring(alice).settled()
        assertTrue(load is LoadState.Error)
        assertEquals(AppCode.READ_FAILED, (load as LoadState.Error).error.code)
    }

    @Test fun outOfRangeOrOffStepScoresAreRejectedWithoutWriting() = runBlocking {
        val store = FakeScoringStore()
        val repo = LocalScoringSettingsRepository(store, scope)
        listOf(ScoringSettings(55, 20, 5), ScoringSettings(40, 20, 7), ScoringSettings(40, -5, 5)).forEach {
            val result = repo.setScoring(alice, it).awaitResult()
            assertEquals(AppCode.INVALID_INPUT, (result as CommandResult.Rejected).reason.code)
        }
        assertEquals(0, store.writes)
    }

    @Test fun savedScoresAreReadBackPerOwner() = runBlocking {
        val repo = LocalScoringSettingsRepository(FakeScoringStore(), scope)
        val saved = ScoringSettings(25, 20, 5)
        assertEquals(CommandResult.Applied(saved), repo.setScoring(alice, saved).awaitResult())
        assertEquals(LoadState.Content(saved), repo.observeScoring(alice).settled())
        assertEquals(LoadState.Content(ScoringSettings.DEFAULT), repo.observeScoring(bob).settled())
    }

    @Test fun aFailedWriteIsReportedAndKeepsTheOldValue() = runBlocking {
        val store = FakeScoringStore()
        val repo = LocalScoringSettingsRepository(store, scope)
        store.failWrite = true
        val result = repo.setScoring(alice, ScoringSettings(10, 10, 10)).awaitResult()
        assertEquals(AppCode.WRITE_FAILED, (result as CommandResult.Failed).error.code)
        assertTrue(result.error.retryable)
        assertEquals(LoadState.Content(ScoringSettings.DEFAULT), repo.observeScoring(alice).settled())
    }

    // ---- 앱 중요도 ----

    @Test fun unsetAppsAreNormalSoOnlyNonNormalRulesAreListed() = runBlocking {
        val settings = AppImportanceSettings(FakeAppStore(), scope)
        assertEquals(LoadState.Content(emptyList<AppRule>()), settings.observeAppRules(alice).settled())
        settings.setAppImportance(alice, "sample.school", AppImportance.HIGH).awaitResult()
        settings.setAppImportance(alice, "sample.shop", AppImportance.LOW).awaitResult()
        val rules = (settings.observeAppRules(alice).settled() as LoadState.Content).value
        assertEquals(listOf("sample.school" to AppImportance.HIGH, "sample.shop" to AppImportance.LOW), rules.map { it.packageName to it.importance })
    }

    @Test fun resettingToNormalRemovesTheRule() = runBlocking {
        val settings = AppImportanceSettings(FakeAppStore(), scope)
        settings.setAppImportance(alice, "sample.school", AppImportance.HIGH).awaitResult()
        val reset = settings.setAppImportance(alice, "sample.school", AppImportance.NORMAL).awaitResult()
        assertEquals(AppImportance.NORMAL, (reset as CommandResult.Applied).value.importance)
        assertEquals(LoadState.Content(emptyList<AppRule>()), settings.observeAppRules(alice).settled())
    }

    @Test fun appImportanceIsSeparatedByOwnerAndPackageNotLabel() = runBlocking {
        val settings = AppImportanceSettings(FakeAppStore(), scope)
        settings.setAppImportance(alice, "same.label.one", AppImportance.HIGH).awaitResult()
        settings.setAppImportance(alice, "same.label.two", AppImportance.LOW).awaitResult()
        assertEquals(2, (settings.observeAppRules(alice).settled() as LoadState.Content).value.size)
        assertEquals(LoadState.Content(emptyList<AppRule>()), settings.observeAppRules(bob).settled())
    }

    @Test fun aFailedAppReadIsAnErrorNotAllNormal() = runBlocking {
        val settings = AppImportanceSettings(FakeAppStore(failRead = true), scope)
        assertTrue(settings.observeAppRules(alice).settled() is LoadState.Error)
    }

    @Test fun aFailedAppWriteIsReportedAndBlankPackagesAreRejected() = runBlocking {
        val store = FakeAppStore()
        val settings = AppImportanceSettings(store, scope)
        assertTrue(settings.setAppImportance(alice, "  ", AppImportance.HIGH).awaitResult() is CommandResult.Rejected)
        store.failWrite = true
        val result = settings.setAppImportance(alice, "sample.school", AppImportance.HIGH).awaitResult()
        assertEquals(AppCode.WRITE_FAILED, (result as CommandResult.Failed).error.code)
        assertEquals(LoadState.Content(emptyList<AppRule>()), settings.observeAppRules(alice).settled())
    }

    // ---- 도우미 ----

    private suspend fun <T> Flow<LoadState<T>>.settled(): LoadState<T> = withTimeout(2_000) { first { it !is LoadState.Loading } }

    private class FakeScoringStore(private val failRead: Boolean = false) : ScoringSettingsStore {
        private val values = MutableStateFlow<Map<String, ScoringSettings>>(emptyMap())
        var failWrite = false
        var writes = 0
        override fun observe(ownerUid: String): Flow<ScoringSettings?> =
            if (failRead) flow { throw IOException("read") } else values.map { it[ownerUid] }
        override suspend fun write(ownerUid: String, settings: ScoringSettings) {
            writes++
            if (failWrite) throw IOException("write")
            values.update { it + (ownerUid to settings) }
        }
    }

    private class FakeAppStore(private val failRead: Boolean = false) : AppImportanceStore {
        private val values = MutableStateFlow<Map<String, Map<String, AppImportance>>>(emptyMap())
        var failWrite = false
        override fun observe(ownerUid: String): Flow<Map<String, AppImportance>> =
            if (failRead) flow { throw IOException("read") } else values.map { it[ownerUid].orEmpty() }
        override suspend fun write(ownerUid: String, packageName: String, importance: AppImportance) {
            if (failWrite) throw IOException("write")
            values.update { all -> all + (ownerUid to all[ownerUid].orEmpty() + (packageName to importance)) }
        }
    }
}
