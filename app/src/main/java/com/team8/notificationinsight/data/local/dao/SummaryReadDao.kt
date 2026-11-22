package com.team8.notificationinsight.data.local.dao

import androidx.room.*
import com.team8.notificationinsight.data.local.view.NotificationProjection
import kotlinx.coroutines.flow.Flow

internal data class SummaryRows(val records: List<NotificationProjection>, val keywordCount: Long)

@Dao
internal abstract class SummaryReadDao {
    // Do not distinct this trigger: updates to existing IDs must also refresh summaries.
    @Query("SELECT record_id FROM notification_records WHERE owner_uid=:uid UNION ALL SELECT keyword_id FROM keyword_rules WHERE owner_uid=:uid")
    abstract fun observeChanges(uid: String): Flow<List<String>>

    @Query("SELECT * FROM notification_projection WHERE owner_uid=:uid ORDER BY first_observed_at DESC, record_id ASC")
    protected abstract suspend fun records(uid: String): List<NotificationProjection>
    @Query("SELECT count(*) FROM keyword_rules WHERE owner_uid=:uid")
    protected abstract suspend fun keywordCount(uid: String): Long

    @Transaction
    open suspend fun read(uid: String): SummaryRows {
        require(uid.isNotBlank())
        return SummaryRows(records(uid), keywordCount(uid))
    }
}
