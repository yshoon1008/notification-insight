package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow

/** Refines stored processing with current OS evidence for records already linked to this account. */
internal class LiveRecordProcessing(
    private val live: LiveObservationSource,
    private val activeKeys: ActiveNotificationPort,
    private val ticks: () -> Flow<Unit> = ::liveProcessingTicks,
) {
    fun observeChanges(context: UserContext): Flow<Unit> =
        combine(live.observe(context), ticks()) { _, _ -> Unit }

    suspend fun resolve(context: UserContext, records: List<NotificationRecord>, readAt: Long): Result {
        val state = (live.readCurrent(context) as? CommandResult.Applied)?.value
            ?.takeIf { it.token.contextId == context.contextId && it.token.activeSessionId != null }
            ?: return Result(records, readAt)
        val eligible = records.filter { it.content.isBasic && it.removal == null }.map { it.ref }.toSet()
        val keys = state.activeRecords.filter { it.token == state.token && it.ref in eligible }.map { it.systemKey }.toSet()
        if (keys.isEmpty()) return Result(records, readAt)

        val request = ActiveKeysRequest(context, state.token, keys)
        val active = (activeKeys.queryActiveKeys(request) as? CommandResult.Applied)?.value
            ?.takeIf { it.token == state.token } ?: return Result(records, readAt)
        val latest = (live.readCurrent(context) as? CommandResult.Applied)?.value
        if (latest?.token != state.token) return Result(records, readAt)

        val asOf = active.checkedAt
        val updated = records.map { record ->
            val stamped = record.copy(processing = record.processing.copy(asOf = asOf))
            if (record.ref in eligible) withActiveEvidence(stamped, state, active) else stamped
        }
        return Result(updated, asOf)
    }

    data class Result(val records: List<NotificationRecord>, val readAt: Long)
}

internal fun liveProcessingTicks(): Flow<Unit> = flow {
    while (true) {
        emit(Unit)
        delay(60_000)
    }
}

/** Stored removal always wins over live evidence. */
internal fun withActiveEvidence(record: NotificationRecord, state: CurrentObservationState?, active: ActiveNotificationSnapshot?): NotificationRecord {
    if (record.removal != null || state == null || active == null || state.token != active.token ||
        state.token.activeSessionId == null) return record
    val link = state.activeRecords.singleOrNull { it.ref == record.ref && it.token == state.token } ?: return record
    val start = link.firstObservedMonotonicMillis ?: return record
    if (link.systemKey !in active.activeKeys || start < 0 || active.checkedAtMonotonic < start) return record
    val elapsed = active.checkedAtMonotonic - start
    return record.copy(processing = ProcessingObservation(
        if (elapsed >= 1_800_000) ProcessingKind.LONG_REMAINING else ProcessingKind.PENDING, elapsed, active.checkedAt))
}
