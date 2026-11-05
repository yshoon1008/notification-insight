package com.team8.notificationinsight.core.contract

import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.flow.Flow

interface NotificationRepository {
    fun observeRecords(context: UserContext, query: RecordQuery): Flow<LoadState<RecordListSnapshot>>
    fun observeRecord(context: UserContext, recordId: String): Flow<LoadState<NotificationRecord?>>
    fun setUserImportance(context: UserContext, recordId: String, importance: UserImportance?): CommandTicket<Unit>
    fun deleteRecord(context: UserContext, recordId: String): CommandTicket<DeleteReceipt>
    fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt>
    fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef>
}
interface RuleRepository {
    fun observeRules(context: UserContext): Flow<LoadState<RuleCatalog>>
    fun createKeyword(context: UserContext, draft: KeywordDraft): CommandTicket<KeywordRule>
    fun updateKeyword(context: UserContext, keywordId: String, patch: KeywordPatch): CommandTicket<KeywordRule>
    fun setKeywordEnabled(context: UserContext, keywordId: String, enabled: Boolean): CommandTicket<KeywordRule>
    fun deleteKeyword(context: UserContext, keywordId: String): CommandTicket<Unit>
    fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance): CommandTicket<AppRule>
}
interface SummaryRepository {
    fun observeHome(context: UserContext, queryId: String): Flow<LoadState<HomeSnapshot>>
    fun observeStatistics(context: UserContext, period: StatisticsPeriod, queryId: String): Flow<LoadState<StatisticsSnapshot>>
}
interface ImportanceAnalyzer {
    fun analyze(input: AnalysisInput): AnalysisOutput
}
