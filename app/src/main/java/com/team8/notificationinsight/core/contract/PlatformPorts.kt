package com.team8.notificationinsight.core.contract

import com.team8.notificationinsight.core.model.*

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
