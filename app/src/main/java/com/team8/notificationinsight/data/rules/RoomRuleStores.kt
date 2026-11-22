package com.team8.notificationinsight.data.rules

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.local.dao.*
import com.team8.notificationinsight.data.settings.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*

internal class RoomKeywordStore(private val dao: RulesDao) : KeywordStore {
    override fun observe(ownerUid: String) = dao.observeRevision(ownerUid).distinctUntilChanged().map { dao.read(ownerUid) }
    override suspend fun insert(rule: KeywordRule) = dao.insert(rule)
    override suspend fun update(rule: KeywordRule) = dao.update(rule)
    override suspend fun delete(ownerUid: String, keywordId: String) = dao.delete(ownerUid, keywordId)
}

internal class RoomScoringSettingsStore(private val preferences: PreferencesDao, private val rules: RulesDao) : ScoringSettingsStore {
    override fun observe(ownerUid: String): Flow<ScoringSettings?> = rules.observeRevision(ownerUid).distinctUntilChanged().map {
        val snapshot = preferences.readSnapshot(ownerUid) ?: throw RuleStoreException(AppError(AppCode.NOT_INITIALIZED, true))
        snapshot.storedScoring
    }
    override suspend fun write(ownerUid: String, settings: ScoringSettings) { stored { preferences.setScoring(ownerUid, settings) } }
}
internal class RoomAppImportanceStore(private val preferences: PreferencesDao, private val rules: RulesDao) : AppImportanceStore {
    override fun observe(ownerUid: String): Flow<Map<String, AppImportance>> = rules.observeRevision(ownerUid).distinctUntilChanged().map {
        preferences.readSnapshot(ownerUid)?.appImportance ?: throw RuleStoreException(AppError(AppCode.NOT_INITIALIZED, true))
    }
    override suspend fun write(ownerUid: String, packageName: String, importance: AppImportance) { stored { preferences.setAppImportance(ownerUid, packageName, importance) } }
}
private suspend fun stored(write: suspend () -> PreferenceWriteResult) {
    try { when (write()) {
        is PreferenceWriteResult.Applied, is PreferenceWriteResult.Unchanged -> Unit
        PreferenceWriteResult.NotFound -> throw RuleStoreException(AppError(AppCode.NOT_INITIALIZED, true))
        else -> throw RuleStoreException(AppError(AppCode.DATA_INVALID, false))
    } } catch (cancelled: CancellationException) { throw cancelled
    } catch (failure: Exception) { throw RuleStoreException(storeError(failure, AppCode.WRITE_FAILED)) }
}
