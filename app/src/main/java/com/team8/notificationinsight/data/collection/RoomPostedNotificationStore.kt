package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.dao.NotificationWriteDao
import com.team8.notificationinsight.data.local.dao.InvalidPostedDataException
import kotlinx.coroutines.CancellationException

internal class RoomPostedNotificationStore(private val notifications: NotificationWriteDao) : PostedNotificationStore {
    override suspend fun writePosted(write: PostedRecordWrite): PostedWriteResult = mapped { notifications.writePosted(write) }
    override suspend fun writeRemoved(write: RemovedRecordWrite): RemovedWriteResult = mapped { notifications.writeRemoved(write) }
    override suspend fun deleteRecords(ownerUid: String, recordId: String?): Long = mapped { notifications.deleteRecords(ownerUid, recordId) }

    private suspend fun <T> mapped(operation: suspend () -> T): T = try {
        operation()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: InvalidPostedDataException) {
        throw PostedWriteException(AppError(AppCode.DATA_INVALID, false))
    } catch (_: DbEnumConversionException) {
        throw PostedWriteException(AppError(AppCode.DATA_INVALID, false))
    } catch (_: ArithmeticException) {
        throw PostedWriteException(AppError(AppCode.DATA_INVALID, false))
    } catch (_: Exception) {
        // Conversion is outside the DAO transaction. No raw SQL/text/cause escapes.
        throw PostedWriteException(AppError(AppCode.WRITE_FAILED, true))
    }
}
