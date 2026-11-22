package com.team8.notificationinsight.core.model

data class ObservationToken(val contextId: String, val activeSessionId: String?, val observationRevision: Long)

data class ActiveRecordObservation(
    val ref: RecordRef,
    val systemKey: String,
    val firstObservedMonotonicMillis: MonotonicMillis?,
    val token: ObservationToken,
) {
    override fun toString(): String = "ActiveRecordObservation(REDACTED)"
}

data class CurrentObservationState(val token: ObservationToken, val activeRecords: List<ActiveRecordObservation>)

data class ActiveKeysRequest(val context: UserContext, val token: ObservationToken, val keys: Set<String>) {
    override fun toString(): String = "ActiveKeysRequest(REDACTED)"
}

data class ActiveNotificationSnapshot(
    val token: ObservationToken,
    val activeKeys: Set<String>,
    val checkedAt: EpochMillis,
    val checkedAtMonotonic: MonotonicMillis,
) {
    override fun toString(): String = "ActiveNotificationSnapshot(REDACTED)"
}
