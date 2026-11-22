package com.team8.notificationinsight.core.contract

import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.flow.Flow

interface RecordReadRepository {
    fun observeRecords(context: UserContext, query: RecordQuery): Flow<LoadState<RecordListSnapshot>>
    fun observeRecord(context: UserContext, recordId: String): Flow<LoadState<NotificationRecord?>>
}
interface NotificationRepository : RecordReadRepository {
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
/**
 * 판정 기준 점수 저장·조회(명세 1.1 7.3, CFG-01~06). 키워드·앱 중요도와 따로 UID별로 저장한다.
 * observe: 저장한 적 없으면 Content(ScoringSettings.DEFAULT), 읽기 실패는 Error. 실패를 기본값으로 바꾸지 않는다.
 * set: 범위·5점 단위를 벗어나면 Rejected(INVALID_INPUT). 저장 성공 뒤 새로 시작하는 분석부터 적용하고 과거 기록은 다시 계산하지 않는다.
 * 기본값 복원은 set(ScoringSettings.DEFAULT)이다.
 */
interface ScoringSettingsRepository {
    fun observeScoring(context: UserContext): Flow<LoadState<ScoringSettings>>
    fun setScoring(context: UserContext, settings: ScoringSettings): CommandTicket<ScoringSettings>
}
interface SummaryRepository {
    fun observeHome(context: UserContext, queryId: String): Flow<LoadState<HomeSnapshot>>
    fun observeStatistics(context: UserContext, period: StatisticsPeriod, queryId: String): Flow<LoadState<StatisticsSnapshot>>
}
interface ImportanceAnalyzer {
    fun analyze(input: AnalysisInput): AnalysisOutput
}
