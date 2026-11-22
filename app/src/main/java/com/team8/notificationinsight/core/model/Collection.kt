package com.team8.notificationinsight.core.model

enum class InitializationState { PENDING, READY, FAILED }
enum class ControlWriteKind { INITIALIZE, START, STOP }
enum class CollectionPrimaryState {
    AUTH_REQUIRED, CHECKING, PREPARATION_FAILED, ENVIRONMENT_UNAVAILABLE, PERMISSION_REQUIRED,
    APPS_REQUIRED, STOPPED, STORAGE_BLOCKED, WAITING_CONNECTION, COLLECTING,
}
data class CollectionSettings(
    val selectedPackages: Set<String>,
    val collectionRequested: Boolean,
    val controlRevision: Long,
)
data class StorageBlock(val blockId: String, val error: AppError)
data class ControlWriteFailure(
    val failedRequestId: String, val kind: ControlWriteKind, val error: AppError,
    val restartMayResume: Boolean = false,
)

/** Starts gated; stored ON alone cannot authorize collection without validated control or process restoration. */
data class CollectionSnapshot(
    val context: UserContext? = null,
    val initialization: InitializationState = InitializationState.PENDING,
    val settings: LoadState<CollectionSettings> = LoadState.Loading,
    val permissionGranted: Boolean = false,
    val listenerConnected: Boolean = false,
    val effectiveDesired: Boolean = false,
    val storageBlock: StorageBlock? = null,
    val controlWriteError: ControlWriteFailure? = null,
    val activeSessionId: String? = null,
    val environmentError: AppError? = null,
) {
    val primaryState: CollectionPrimaryState get() {
        if (context == null) return CollectionPrimaryState.AUTH_REQUIRED
        if (initialization == InitializationState.PENDING || settings is LoadState.Loading)
            return CollectionPrimaryState.CHECKING
        if (initialization == InitializationState.FAILED || settings is LoadState.Error)
            return CollectionPrimaryState.PREPARATION_FAILED
        if (environmentError != null) return CollectionPrimaryState.ENVIRONMENT_UNAVAILABLE
        if (!permissionGranted) return CollectionPrimaryState.PERMISSION_REQUIRED
        val loaded = (settings as? LoadState.Content)?.value
            ?: return CollectionPrimaryState.PREPARATION_FAILED
        if (loaded.selectedPackages.isEmpty()) return CollectionPrimaryState.APPS_REQUIRED
        if (!effectiveDesired) return CollectionPrimaryState.STOPPED
        if (storageBlock != null) return CollectionPrimaryState.STORAGE_BLOCKED
        if (!listenerConnected || activeSessionId == null) return CollectionPrimaryState.WAITING_CONNECTION
        return CollectionPrimaryState.COLLECTING
    }
}
