package com.team8.notificationinsight.sample

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.settings.AppImportanceSettings
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.*

enum class SampleScenario { CONTENT, EMPTY, LOADING, ERROR }

class FakeCalendarRefreshSource : CalendarRefreshSource {
    private val current = MutableStateFlow(SampleData.calendar)
    override fun observe(): StateFlow<CalendarContext> = current.asStateFlow()
    override fun refreshNow() = Unit // Deliberately frozen; no OS adapter or midnight timer.
    fun nextDay() {
        val old = current.value
        current.value = old.copy(referenceDate = LocalDate.parse(old.referenceDate).plusDays(1).toString(), calendarRevision = old.calendarRevision + 1)
    }
}

private fun scope(context: UserContext, query: RecordQuery, calendar: CalendarContext): ResolvedScope {
    val date = LocalDate.parse(calendar.referenceDate)
    val zone = ZoneId.of(calendar.zoneId)
    val days = when (query.period) {
        PeriodFilter.ALL -> null
        PeriodFilter.TODAY -> 1L
        PeriodFilter.LAST_7_DAYS -> 7L
        PeriodFilter.LAST_30_DAYS -> 30L
    }
    return ResolvedScope(
        context.contextId, context.ownerUid, query.queryId, query.period, calendar,
        days?.let { date.minusDays(it - 1).atStartOfDay(zone).toInstant().toEpochMilli() },
        days?.let { date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() },
        if (query.finalFilter == FinalFilter.UNCLASSIFIED) TypeScope.BASIC else query.typeScope,
        query.packageName, query.finalFilter, query.searchText,
    )
}

private fun readAt(calendar: CalendarContext): EpochMillis =
    LocalDate.parse(calendar.referenceDate).atTime(9, 1).atZone(ZoneId.of(calendar.zoneId)).toInstant().toEpochMilli()

private fun select(records: List<NotificationRecord>, s: ResolvedScope): List<NotificationRecord> =
    records.filter { record ->
        val c = record.content
        record.ref.ownerUid == s.ownerUid &&
            (s.startInclusive == null || c.firstObservedAt >= s.startInclusive) &&
            (s.endExclusive == null || c.firstObservedAt < s.endExclusive) &&
            (s.typeScope == TypeScope.ALL || c.isBasic) &&
            (s.packageName == null || s.packageName == c.packageName) &&
            when (s.finalFilter) {
                FinalFilter.ALL -> true
                FinalFilter.IMPORTANT -> record.finalImportance == AutoImportance.IMPORTANT
                FinalFilter.NORMAL -> record.finalImportance == AutoImportance.NORMAL
                FinalFilter.REVIEW -> record.finalImportance == AutoImportance.REVIEW
                FinalFilter.UNCLASSIFIED -> record.finalImportance == null
            } &&
            (s.searchText.isEmpty() || listOf(c.appLabel, c.title, c.body).any { it?.contains(s.searchText, ignoreCase = true) == true })
    }.sortedWith(compareByDescending<NotificationRecord> { it.content.firstObservedAt }.thenBy { it.ref.recordId })

private fun <T> sampleState(scenario: SampleScenario, context: UserContext, build: (Boolean) -> T): LoadState<T> {
    if (context != SampleData.context) return LoadState.Error(AppError(AppCode.STALE_CONTEXT, false))
    return when (scenario) {
        SampleScenario.LOADING -> LoadState.Loading
        SampleScenario.ERROR -> LoadState.Error(AppError(AppCode.READ_FAILED, true))
        SampleScenario.EMPTY -> LoadState.Content(build(true))
        SampleScenario.CONTENT -> LoadState.Content(build(false))
    }
}

internal fun <T> unconnected(): CommandTicket<T> =
    completedTicket(CommandResult.Failed(AppError(AppCode.IMPLEMENTATION_UNAVAILABLE, false)))

/** Read-only UI fake. Writes fail explicitly instead of claiming persistence. */
class FakeNotificationRepository(
    private val scenario: StateFlow<SampleScenario>,
    private val calendar: CalendarRefreshSource,
) : NotificationRepository {
    override fun observeRecords(context: UserContext, query: RecordQuery): Flow<LoadState<RecordListSnapshot>> =
        combine(scenario, calendar.observe()) { mode, date ->
            sampleState(mode, context) { empty ->
                val resolved = scope(context, query, date)
                RecordListSnapshot(resolved, select(if (empty) emptyList() else SampleData.records, resolved), readAt(date))
            }
        }
    override fun observeRecord(context: UserContext, recordId: String): Flow<LoadState<NotificationRecord?>> =
        scenario.map { mode -> sampleState(mode, context) { empty -> if (empty) null else SampleData.records.find { it.ref.recordId == recordId } } }
    override fun setUserImportance(context: UserContext, recordId: String, importance: UserImportance?): CommandTicket<Unit> = unconnected()
    override fun deleteRecord(context: UserContext, recordId: String): CommandTicket<DeleteReceipt> = unconnected()
    override fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt> = unconnected()
    override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> = unconnected()
}

/**
 * 키워드는 읽기 전용 합성 자료. 앱 중요도는 [AppImportanceSettings]에 넘긴다.
 * 실제 RuleRepository(진승재 님)도 앱 중요도를 같은 방식으로 넘기면 된다.
 */
class FakeRuleRepository(
    private val scenario: StateFlow<SampleScenario>,
    private val appImportance: AppImportanceSettings? = null,
) : RuleRepository {
    override fun observeRules(context: UserContext): Flow<LoadState<RuleCatalog>> {
        val keywords = scenario.map { mode -> sampleState(mode, context) { empty -> if (empty) RuleCatalog(emptyList(), emptyList(), 1) else SampleData.rules } }
        val apps = appImportance?.observeAppRules(context) ?: return keywords
        return combine(keywords, apps) { catalog, appRules ->
            when {
                catalog !is LoadState.Content -> catalog
                appRules is LoadState.Content -> LoadState.Content(catalog.value.copy(appRules = appRules.value))
                appRules is LoadState.Error -> appRules
                else -> LoadState.Loading
            }
        }
    }
    override fun createKeyword(context: UserContext, draft: KeywordDraft): CommandTicket<KeywordRule> = unconnected()
    override fun updateKeyword(context: UserContext, keywordId: String, patch: KeywordPatch): CommandTicket<KeywordRule> = unconnected()
    override fun setKeywordEnabled(context: UserContext, keywordId: String, enabled: Boolean): CommandTicket<KeywordRule> = unconnected()
    override fun deleteKeyword(context: UserContext, keywordId: String): CommandTicket<Unit> = unconnected()
    override fun setAppImportance(context: UserContext, packageName: String, importance: AppImportance): CommandTicket<AppRule> =
        appImportance?.setAppImportance(context, packageName, importance) ?: unconnected()
}

private fun values(records: List<NotificationRecord>): ValueCounts {
    val basic = records.filter { it.content.isBasic }
    fun count(importance: AutoImportance?) = basic.count { it.finalImportance == importance }.toLong()
    return ValueCounts(records.size.toLong(), (records.size - basic.size).toLong(), basic.size.toLong(),
        count(AutoImportance.IMPORTANT), count(AutoImportance.NORMAL), count(AutoImportance.REVIEW), count(null),
        records.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong())
}

class FakeSummaryRepository(
    private val scenario: StateFlow<SampleScenario>,
    private val calendar: CalendarRefreshSource,
) : SummaryRepository {
    override fun observeHome(context: UserContext, queryId: String): Flow<LoadState<HomeSnapshot>> =
        combine(scenario, calendar.observe()) { mode, date ->
            sampleState(mode, context) { empty ->
                val all = if (empty) emptyList() else SampleData.records
                val todayScope = scope(context, RecordQuery(queryId, PeriodFilter.TODAY), date)
                HomeSnapshot(context.contextId, queryId, todayScope, values(select(all, todayScope)),
                    OverallHomeSummary(all.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong(),
                        all.count { it.finalImportance == AutoImportance.REVIEW }.toLong(), all.size.toLong(),
                        if (empty) 0 else SampleData.rules.keywords.size.toLong(),
                        all.filter { it.finalImportance == AutoImportance.IMPORTANT }),
                    readAt(date))
            }
        }
    override fun observeStatistics(context: UserContext, period: StatisticsPeriod, queryId: String): Flow<LoadState<StatisticsSnapshot>> =
        combine(scenario, calendar.observe()) { mode, date ->
            sampleState(mode, context) { empty ->
                val p = when (period) {
                    StatisticsPeriod.TODAY -> PeriodFilter.TODAY
                    StatisticsPeriod.LAST_7_DAYS -> PeriodFilter.LAST_7_DAYS
                    StatisticsPeriod.LAST_30_DAYS -> PeriodFilter.LAST_30_DAYS
                }
                val resolved = scope(context, RecordQuery(queryId, p), date)
                val records = select(if (empty) emptyList() else SampleData.records, resolved)
                val basic = records.filter { it.content.isBasic }
                fun reactions(r: ReactionState) = basic.count { it.reactionState == r }.toLong()
                val c = reactions(ReactionState.CLICK)
                StatisticsSnapshot(resolved, values(records),
                    basic.groupBy { it.content.packageName }.map { (pkg, rows) ->
                        AppStat(pkg, rows.first().content.appLabel, rows.size.toLong(), rows.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong())
                    },
                    ReactionCounts(c, reactions(ReactionState.DISMISSED), reactions(ReactionState.OTHER),
                        reactions(ReactionState.UNOBSERVED), if (basic.isEmpty()) null else 100.0 * c / basic.size),
                    timing = null, readAt(date))
            }
        }
}
