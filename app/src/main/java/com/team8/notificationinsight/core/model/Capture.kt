package com.team8.notificationinsight.core.model

/** Issuer identity must be validated; matching the exposed fields is not sufficient. */
interface CapturePermit {
    val context: UserContext
    val collectionSessionId: String
    val packageName: String
    val appAdmissionId: String
}
data class PostedObservation(
    val systemKey: String,
    val packageName: String,
    val appLabel: String?,
    val title: String?,
    val body: String?,
    val isGroupSummary: Boolean,
    val isOngoing: Boolean,
    val observedAt: EpochMillis,
    val monotonicMillis: MonotonicMillis? = null,
    val category: String? = null,
) {
    override fun toString(): String = "PostedObservation(REDACTED)"
}
data class RemovedObservation(
    val systemKey: String,
    val packageName: String,
    val rawReason: Int,
    val observedAt: EpochMillis,
    val monotonicMillis: MonotonicMillis? = null,
) {
    override fun toString(): String = "RemovedObservation(REDACTED)"
}
enum class CaptureIgnoreReason { STOPPED, UNSELECTED, STALE_PERMIT, SUPPRESSED, NO_ACTIVE_RECORD, DUPLICATE_REMOVAL }
sealed interface CaptureReceipt {
    data class Accepted(val sequence: Long) : CaptureReceipt
    data class Ignored(val reason: CaptureIgnoreReason) : CaptureReceipt
    data object SuppressionReleased : CaptureReceipt
    data class Failed(val error: AppError) : CaptureReceipt
}
data class AccessSnapshot(val permissionGranted: Boolean)
data class AppDescriptor(val packageName: String, val label: String?, val iconReference: String? = null)
