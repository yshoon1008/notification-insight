package com.team8.notificationinsight.core.contract

import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.flow.Flow

interface NotificationAccessPort {
    fun readAccessState(): AccessSnapshot
    fun openAccessSettings(): CommandResult<Unit>
}
interface AppCatalogPort {
    suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>>
}
interface NotificationCapturePort {
    fun tryAcquirePermit(packageName: String): CapturePermit?
    fun offerPosted(permit: CapturePermit, observation: PostedObservation): CaptureReceipt
    fun offerRemoved(permit: CapturePermit, observation: RemovedObservation): CaptureReceipt
    fun listenerConnectionChanged(connected: Boolean)
}

/** Checks only keys supplied by the current runtime owner; it does not capture notification text. */
interface ActiveNotificationPort {
    suspend fun queryActiveKeys(request: ActiveKeysRequest): CommandResult<ActiveNotificationSnapshot>
}

/** Implemented by the same owner as collection state and active record mappings. */
internal interface LiveObservationSource {
    fun observe(context: UserContext): Flow<LoadState<CurrentObservationState>>
    fun readCurrent(context: UserContext): CommandResult<CurrentObservationState>
}
