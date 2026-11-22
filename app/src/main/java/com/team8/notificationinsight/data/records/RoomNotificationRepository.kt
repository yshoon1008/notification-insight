package com.team8.notificationinsight.data.records

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.data.collection.CollectionCoordinator
import com.team8.notificationinsight.data.local.dao.NotificationWriteDao
import com.team8.notificationinsight.data.rules.RuleCommands

/** Complete UI contract composed from the existing reader, collector and analysis owner. */
internal class RoomNotificationRepository(
    private val reader: RecordReadRepository,
    private val writes: NotificationWriteDao,
    private val commands: RuleCommands,
    private val collection: CollectionCoordinator,
    private val analysis: AnalysisController,
) : NotificationRepository, RecordReadRepository by reader {
    override fun setUserImportance(context: UserContext, recordId: String, importance: UserImportance?): CommandTicket<Unit> {
        if (commands.current() != context) return completedTicket(CommandResult.Rejected(Rejection(AppCode.STALE_CONTEXT)))
        if (recordId.isBlank()) return completedTicket(CommandResult.Rejected(Rejection(AppCode.INVALID_INPUT)))
        return commands.submit(context) {
            if (writes.setUserImportance(context.ownerUid, recordId, importance) == 0)
                CommandResult.Rejected(Rejection(AppCode.NOT_FOUND))
            else CommandResult.Applied(Unit)
        }
    }
    // Delegate directly. Wrapping these tickets in another queued operation could deadlock the FIFO.
    override fun deleteRecord(context: UserContext, recordId: String) = collection.deleteRecord(context, recordId)
    override fun deleteAll(context: UserContext) = collection.deleteAll(context)
    override fun retryAnalysis(context: UserContext, recordId: String) = analysis.retryAnalysis(context, recordId)
}
