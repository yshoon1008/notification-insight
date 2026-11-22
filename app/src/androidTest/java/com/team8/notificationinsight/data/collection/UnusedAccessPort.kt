package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.contract.NotificationAccessPort
import com.team8.notificationinsight.core.model.AccessSnapshot

internal object UnusedAccessPort : NotificationAccessPort {
    override fun readAccessState(): AccessSnapshot = AccessSnapshot(false)
    override fun openAccessSettings(): CommandResult<Unit> = error("This fixture must not open settings")
}

internal object UnusedPostedStore : PostedNotificationStore {
    override suspend fun deleteRecords(ownerUid: String, recordId: String?): Long = error("This fixture must not delete records")
    override suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult = error("This fixture must not store removals")
    override suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult = error("This fixture must not store posted events")
}
