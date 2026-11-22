package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.CollectionSettings

/** Only the shared command consumer calls these methods. No authentication or runtime intent lives here. */
internal interface CollectionControlStore {
    suspend fun readSettings(ownerUid: String): CollectionSettings
    suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult
    suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult
    /** Returns only after a real write transaction commits, without changing settings or versions. */
    suspend fun verifyStorage(ownerUid: String): CollectionSettings
}

internal sealed interface ControlStoreResult {
    data class Saved(val settings: CollectionSettings) : ControlStoreResult
    data object Conflict : ControlStoreResult
}

/** Safe error only; SQL messages, identifiers and causes are not part of the contract. */
internal class CollectionControlException(val error: AppError) : IllegalStateException("Collection control failed")
