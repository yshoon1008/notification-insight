package com.team8.notificationinsight.data.summary

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.local.dao.SummaryReadDao
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.records.*
import java.time.DateTimeException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@OptIn(ExperimentalCoroutinesApi::class)
internal class RoomSummaryRepository(
    private val dao: SummaryReadDao,
    private val calendar: CalendarRefreshSource,
    private val current: () -> UserContext?,
    private val contexts: Flow<UserContext?>,
    private val live: LiveObservationSource,
    private val activeKeys: ActiveNotificationPort,
    private val now: () -> Long = System::currentTimeMillis,
    private val ticks: () -> Flow<Unit> = { flow { while (true) { emit(Unit); delay(60_000) } } },
) : SummaryRepository {
    private val mapper = NotificationRecordMapper()

    override fun observeHome(context: UserContext, queryId: String): Flow<LoadState<HomeSnapshot>> =
        observe(context, queryId, { combine(calendar.observe(), dao.observeChanges(context.ownerUid)) { day, _ -> day } }) { day ->
            val rows = dao.read(context.ownerUid) // All SELECTs share one Room read transaction.
            val readAt = now()
            val records = rows.records.map { mapper.map(it, context.ownerUid, readAt) }
            val scope = resolveRecordScope(context, RecordQuery(queryId, PeriodFilter.TODAY), day)
            HomeSnapshot(context.contextId, queryId, scope, valueCounts(records.inScope(scope)),
                OverallHomeSummary(records.count { it.finalImportance == AutoImportance.IMPORTANT }.toLong(),
                    records.count { it.finalImportance == AutoImportance.REVIEW }.toLong(), records.size.toLong(), rows.keywordCount,
                    records.filter { it.finalImportance == AutoImportance.IMPORTANT }.take(5)), readAt)
        }

    override fun observeStatistics(context: UserContext, period: StatisticsPeriod, queryId: String): Flow<LoadState<StatisticsSnapshot>> =
        observe(context, queryId, {
            combine(calendar.observe(), dao.observeChanges(context.ownerUid), live.observe(context), ticks()) { day, _, _, _ -> day }
        }) { day ->
            val scope = resolveRecordScope(context, RecordQuery(queryId, PeriodFilter.valueOf(period.name), TypeScope.BASIC), day)
            val rows = dao.read(context.ownerUid)
            val readAt = now()
            val records = rows.records.filter { projection ->
                (scope.startInclusive == null || projection.record.firstObservedAt >= scope.startInclusive) &&
                    (scope.endExclusive == null || projection.record.firstObservedAt < scope.endExclusive)
            }.map { mapper.map(it, context.ownerUid, readAt) }
            val state = (live.readCurrent(context) as? CommandResult.Applied)?.value
            val basicIds = records.filter { it.content.isBasic && it.removal == null }.map { it.ref }.toSet()
            val keys = state?.activeRecords.orEmpty().filter { it.ref in basicIds }.map { it.systemKey }.toSet()
            val active = if (state?.token?.activeSessionId == null || keys.isEmpty()) null else {
                val request = ActiveKeysRequest(context, state.token, keys)
                val result = (activeKeys.queryActiveKeys(request) as? CommandResult.Applied)?.value
                val latest = (live.readCurrent(context) as? CommandResult.Applied)?.value
                result?.takeIf { latest?.token == state.token && it.token == state.token }
            }
            val asOf = active?.checkedAt ?: readAt
            statistics(scope, records.map { withActiveEvidence(it.copy(processing = it.processing.copy(asOf = asOf)), state, active) }, asOf)
        }

    private fun <T> observe(context: UserContext, queryId: String, triggers: () -> Flow<CalendarContext>,
        read: suspend (CalendarContext) -> T): Flow<LoadState<T>> = contexts.onStart { emit(current()) }.distinctUntilChanged()
        .flatMapLatest {
            when {
                current() != context -> flowOf(LoadState.Error(AppError(AppCode.STALE_CONTEXT, false)))
                queryId.isBlank() || context.ownerUid.isBlank() -> flowOf(LoadState.Error(AppError(AppCode.INVALID_INPUT, false)))
                else -> {
                    val generation = AtomicLong()
                    triggers().map { generation.incrementAndGet() to it }.buffer(0).transformLatest { (stamp, day) ->
                        emit(LoadState.Loading)
                        val result: LoadState<T> = try { LoadState.Content(read(day)) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (failure: Exception) { LoadState.Error(readError(failure)) }
                        currentCoroutineContext().ensureActive()
                        if (stamp == generation.get()) emit(result)
                    }.catch { failure -> emit(LoadState.Error(readError(failure))) }
                }
            }
        }.buffer(0).map { if (current() == context) it else LoadState.Error(AppError(AppCode.STALE_CONTEXT, false)) }
        .flowOn(Dispatchers.Default)

    private fun readError(failure: Throwable): AppError = when (failure) {
        is CancellationException -> throw failure
        is Error -> throw failure
        is RecordDataException, is DbEnumConversionException, is DateTimeException, is ArithmeticException -> AppError(AppCode.DATA_INVALID, false)
        else -> AppError(AppCode.READ_FAILED, true)
    }
}
