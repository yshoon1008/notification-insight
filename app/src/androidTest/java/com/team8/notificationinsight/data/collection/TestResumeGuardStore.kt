package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class TestResumeGuardStore : ResumeGuardStore {
    val records = ConcurrentHashMap<String, ResumeGuardRecord>()
    var beforeWrite: suspend (ResumeGuardRecord) -> Unit = {}
    var fail: (ResumeGuardRecord) -> Boolean = { false }
    private val mutex = Mutex()
    override suspend fun read(ownerUid: String): ResumeGuardRead =
        records[ownerUid]?.let(ResumeGuardRead::Found) ?: ResumeGuardRead.Missing
    override suspend fun writeIfCurrent(record: ResumeGuardRecord, isCurrent: () -> Boolean): ResumeGuardWrite = mutex.withLock {
        if (!isCurrent()) return@withLock ResumeGuardWrite.Superseded
        beforeWrite(record)
        if (!isCurrent()) ResumeGuardWrite.Superseded
        else if (fail(record)) ResumeGuardWrite.Failed(AppError(AppCode.WRITE_FAILED, true))
        else { records[record.ownerUid] = record; ResumeGuardWrite.Confirmed }
    }
}
