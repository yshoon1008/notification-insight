package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.CollectionSettings

/** Direct authentication resets intent; process restoration must preserve existing settings. */
internal interface CollectionPreparationStore {
    suspend fun initializeOff(ownerUid: String): CollectionSettings
    suspend fun readForRestore(ownerUid: String): CollectionSettings
}

internal class CollectionPreparationException(val error: AppError) : IllegalStateException("Collection preparation failed")
