package com.team8.notificationinsight.sample

import com.team8.notificationinsight.core.contract.AppCatalogPort
import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.AppDescriptor
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.KeywordRef
import com.team8.notificationinsight.core.model.KeywordRule
import com.team8.notificationinsight.core.model.ScoringSettings
import com.team8.notificationinsight.data.rules.KeywordStore
import com.team8.notificationinsight.data.rules.StoredKeywords
import com.team8.notificationinsight.data.settings.AppImportanceStore
import com.team8.notificationinsight.data.settings.ScoringSettingsStore
import java.io.IOException
import kotlinx.coroutines.flow.*

/*
 * debug 전용 메모리 저장 경계. 앱을 끄면 사라진다. Room 구현이 들어오면 실제 앱에서는 쓰지 않는다.
 * 샘플 상태 버튼과 연결해 오류(읽기·쓰기 실패)와 로딩을 재현한다.
 */

private fun <T> Flow<T>.followScenario(scenario: StateFlow<SampleScenario>): Flow<T> =
    combine(scenario, this, ::Pair).transform { (mode, value) ->
        when (mode) {
            SampleScenario.LOADING -> Unit // 아무것도 보내지 않아 저장소가 Loading에 머문다.
            SampleScenario.ERROR -> throw IOException("sample read failure")
            else -> emit(value)
        }
    }

class InMemoryScoringSettingsStore(private val scenario: StateFlow<SampleScenario>) : ScoringSettingsStore {
    private val values = MutableStateFlow<Map<String, ScoringSettings>>(emptyMap())

    override fun observe(ownerUid: String): Flow<ScoringSettings?> =
        values.map { it[ownerUid] }.distinctUntilChanged().followScenario(scenario)

    override suspend fun write(ownerUid: String, settings: ScoringSettings) {
        if (scenario.value == SampleScenario.ERROR) throw IOException("sample write failure")
        values.update { it + (ownerUid to settings) }
    }
}

class InMemoryAppImportanceStore(
    private val scenario: StateFlow<SampleScenario>,
    initial: Map<String, Map<String, AppImportance>> = emptyMap(),
) : AppImportanceStore {
    private val values = MutableStateFlow(initial)

    override fun observe(ownerUid: String): Flow<Map<String, AppImportance>> =
        values.map { it[ownerUid].orEmpty() }.distinctUntilChanged().followScenario(scenario)

    override suspend fun write(ownerUid: String, packageName: String, importance: AppImportance) {
        if (scenario.value == SampleScenario.ERROR) throw IOException("sample write failure")
        values.update { all ->
            val mine = all[ownerUid].orEmpty()
            all + (ownerUid to if (importance == AppImportance.NORMAL) mine - packageName else mine + (packageName to importance))
        }
    }
}

/** 실제 기기 앱 목록 대신 합성 앱 목록. 빈 결과 상태면 빈 목록을 돌려준다. */
class SampleAppCatalogPort(private val scenario: StateFlow<SampleScenario>) : AppCatalogPort {
    override suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>> =
        CommandResult.Applied(if (scenario.value == SampleScenario.EMPTY) emptyList() else SampleData.apps)
}

/** 키워드 메모리 저장 경계. 샘플 키워드를 지우면 추천 칩(KEY-10)이 보인다. */
class InMemoryKeywordStore(
    private val scenario: StateFlow<SampleScenario>,
    initial: List<KeywordRule> = emptyList(),
) : KeywordStore {
    private val values = MutableStateFlow(StoredKeywords(initial, rulesRevision = 1))

    override fun observe(ownerUid: String): Flow<StoredKeywords> =
        values.map { stored ->
            val mine = stored.keywords.filter { it.ref.ownerUid == ownerUid }
            StoredKeywords(mine.sortedWith(compareBy({ it.normalizedPhrase }, { it.ref.keywordId })), stored.rulesRevision)
        }.distinctUntilChanged().followScenario(scenario)

    override suspend fun insert(rule: KeywordRule) = write { it + rule }
    override suspend fun update(rule: KeywordRule): Boolean {
        if (values.value.keywords.none { it.ref == rule.ref }) return false
        write { all -> all.map { if (it.ref == rule.ref) rule else it } }
        return true
    }

    override suspend fun delete(ownerUid: String, keywordId: String): Boolean {
        val ref = KeywordRef(ownerUid, keywordId)
        if (values.value.keywords.none { it.ref == ref }) return false
        write { all -> all.filter { it.ref != ref } }
        return true
    }

    private fun write(change: (List<KeywordRule>) -> List<KeywordRule>) {
        if (scenario.value == SampleScenario.ERROR) throw IOException("sample write failure")
        values.update { StoredKeywords(change(it.keywords), it.rulesRevision + 1) }
    }
}
