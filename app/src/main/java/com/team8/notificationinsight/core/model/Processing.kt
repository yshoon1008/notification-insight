package com.team8.notificationinsight.core.model

/** Presentation categories, never proof that notification content was read. */
enum class ProcessingKind(val reactionState: ReactionState) {
    CLICK_IMMEDIATE(ReactionState.CLICK),
    CLICK_LATER(ReactionState.CLICK),
    CLICK_TIME_UNKNOWN(ReactionState.CLICK),
    DISMISS_IMMEDIATE(ReactionState.DISMISSED),
    DISMISS_LATER(ReactionState.DISMISSED),
    DISMISS_TIME_UNKNOWN(ReactionState.DISMISSED),
    PENDING(ReactionState.UNOBSERVED),
    LONG_REMAINING(ReactionState.UNOBSERVED),
    UNOBSERVED_UNKNOWN(ReactionState.UNOBSERVED),
    OTHER_REMOVED(ReactionState.OTHER),
}

data class ProcessingObservation(val kind: ProcessingKind, val elapsedMillis: DurationMillis?, val asOf: EpochMillis) {
    init {
        require(elapsedMillis == null || elapsedMillis >= 0) { "Elapsed time must be nonnegative or unknown" }
    }
}

/** Require an explicit count for every kind; missing aggregation is not an empty distribution. */
data class ProcessingCounts(val counts: Map<ProcessingKind, Long>) {
    init {
        require(counts.keys == ProcessingKind.entries.toSet()) { "All processing kinds are required" }
        require(counts.values.all { it >= 0 }) { "Processing counts must be nonnegative" }
        counts.values.fold(0L) { total, count -> Math.addExact(total, count) }
    }

    operator fun get(kind: ProcessingKind): Long = counts.getValue(kind)
    val total: Long get() = counts.values.fold(0L) { total, count -> Math.addExact(total, count) }
}
