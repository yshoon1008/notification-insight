package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.contract.RecordReadRepository
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.dao.NotificationProjectionDao
import java.time.DateTimeException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** Read side of NotificationRepository. No placeholder mutation/analysis commands are supplied. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RoomRecordReader(
    private val records: NotificationProjectionDao,
    private val calendar: CalendarRefreshSource,
    private val currentContext: () -> UserContext?,
    private val contextChanges: Flow<UserContext?>,
    private val now: () -> Long = System::currentTimeMillis,
    private val mapper: NotificationRecordMapper = NotificationRecordMapper(),
    private val liveProcessing: LiveRecordProcessing? = null,
) : RecordReadRepository {
    private data class Read<T>(val generation: Long, val state: LoadState<T>)

    override fun observeRecords(context: UserContext, query: RecordQuery): Flow<LoadState<RecordListSnapshot>> =
        observe(context, query.queryId.isNotBlank() && (query.packageName == null || query.packageName.isNotBlank())) { generation ->
            calendar.observe().map { generation.incrementAndGet() to resolveRecordScope(context, query, it) }
                .flatMapLatest { (stamp, scope) ->
                    val rows = combine(records.observeScope(scope), observationChanges(context)) { rows, _ -> rows }
                    read(stamp, rows.mapLatest { rows ->
                        val readAt = now()
                        val mapped = rows.map { mapper.map(it, context.ownerUid, readAt) }
                        val resolved = liveProcessing?.resolve(context, mapped, readAt)
                        RecordListSnapshot(scope, resolved?.records ?: mapped, resolved?.readAt ?: readAt)
                    })
                }
        }

    override fun observeRecord(context: UserContext, recordId: String): Flow<LoadState<NotificationRecord?>> =
        observe(context, recordId.isNotBlank()) { generation ->
            val row = combine(records.observeById(context.ownerUid, recordId), observationChanges(context)) { row, _ -> row }
            read(generation.get(), row.mapLatest { row ->
                val readAt = now()
                val record = row?.let { mapper.map(it, context.ownerUid, readAt) } ?: return@mapLatest null
                liveProcessing?.resolve(context, listOf(record), readAt)?.records?.single() ?: record
            })
        }

    private fun observationChanges(context: UserContext): Flow<Unit> =
        liveProcessing?.observeChanges(context) ?: flowOf(Unit)

    private fun <T> observe(context: UserContext, validInput: Boolean,
        content: (AtomicLong) -> Flow<Read<T>>): Flow<LoadState<T>> = flow {
        // Each subscription owns its generation. A later subscription cannot invalidate another one.
        val generation = AtomicLong()
        val source = contextChanges.onStart { emit(currentContext()) }.distinctUntilChanged()
            .map { generation.incrementAndGet(); it }
            .flatMapLatest {
                when {
                    context.ownerUid.isBlank() || context.contextId.isBlank() || currentContext() != context ->
                        flowOf(Read<T>(generation.get(), LoadState.Error(AppError(AppCode.STALE_CONTEXT, false))))
                    !validInput -> flowOf(Read<T>(generation.get(), LoadState.Error(AppError(AppCode.INVALID_INPUT, false))))
                    else -> flow {
                        emit(Read<T>(generation.get(), LoadState.Loading))
                        emitAll(content(generation))
                    }.catch { emit(Read(generation.get(), LoadState.Error(readError(it)))) }
                }
            }.buffer(0)
        source.collect { result ->
            if (result.generation == generation.get()) {
                // Guard even if the auth observer is delayed, or decoding finished after a switch.
                emit(if (currentContext() != context) LoadState.Error(AppError(AppCode.STALE_CONTEXT, false)) else result.state)
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun <T> read(stamp: Long, values: Flow<T>): Flow<Read<T>> = values
        .map<T, Read<T>> { Read(stamp, LoadState.Content(it)) }
        .onStart { emit(Read(stamp, LoadState.Loading)) }
        .catch { emit(Read(stamp, LoadState.Error(readError(it)))) }

    private fun readError(failure: Throwable): AppError = when (failure) {
        is CancellationException -> throw failure
        is Error -> throw failure
        is RecordDataException, is DbEnumConversionException, is DateTimeException -> AppError(AppCode.DATA_INVALID, false)
        else -> AppError(AppCode.READ_FAILED, true)
    }
}
