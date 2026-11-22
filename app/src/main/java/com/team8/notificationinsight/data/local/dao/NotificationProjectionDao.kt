package com.team8.notificationinsight.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import com.team8.notificationinsight.data.local.view.NotificationProjection
import com.team8.notificationinsight.core.model.ResolvedScope
import com.team8.notificationinsight.core.model.TypeScope
import kotlinx.coroutines.flow.Flow

@Dao
internal abstract class NotificationProjectionDao {
    suspend fun findById(ownerUid: String, recordId: String): NotificationProjection? {
        require(ownerUid.isNotBlank()) { "Owner UID is required" }
        require(recordId.isNotBlank()) { "Record ID is required" }
        return selectById(ownerUid, recordId)
    }

    @Query("SELECT * FROM notification_projection WHERE owner_uid = :ownerUid AND record_id = :recordId LIMIT 1")
    protected abstract suspend fun selectById(ownerUid: String, recordId: String): NotificationProjection?

    fun observeById(ownerUid: String, recordId: String): Flow<NotificationProjection?> {
        require(ownerUid.isNotBlank() && recordId.isNotBlank())
        return selectObservedById(ownerUid, recordId)
    }

    fun observeScope(scope: ResolvedScope): Flow<List<NotificationProjection>> {
        require(scope.ownerUid.isNotBlank())
        val escaped = scope.searchText.replace("!", "!!").replace("%", "!%").replace("_", "!_")
        return selectObservedScope(scope.ownerUid, scope.startInclusive, scope.endExclusive,
            scope.typeScope == TypeScope.BASIC, scope.packageName, scope.finalFilter.name,
            scope.searchText.isEmpty(), "%$escaped%")
    }

    @Query("SELECT * FROM notification_projection WHERE owner_uid = :ownerUid AND record_id = :recordId LIMIT 1")
    protected abstract fun selectObservedById(ownerUid: String, recordId: String): Flow<NotificationProjection?>

    @Query("""
        SELECT * FROM notification_projection
        WHERE owner_uid = :ownerUid
            AND (:start IS NULL OR first_observed_at >= :start)
            AND (:end IS NULL OR first_observed_at < :end)
            AND (:basicOnly = 0 OR is_excluded = 0)
            AND (:packageName IS NULL OR package_name = :packageName)
            AND (:finalFilter = 'ALL'
                OR (:finalFilter = 'UNCLASSIFIED' AND is_excluded = 0 AND effective_importance IS NULL)
                OR effective_importance = :finalFilter)
            AND (:noSearch = 1 OR app_label LIKE :pattern ESCAPE '!'
                OR title LIKE :pattern ESCAPE '!' OR body LIKE :pattern ESCAPE '!')
        ORDER BY first_observed_at DESC, record_id ASC
    """)
    protected abstract fun selectObservedScope(ownerUid: String, start: Long?, end: Long?, basicOnly: Boolean,
        packageName: String?, finalFilter: String, noSearch: Boolean, pattern: String): Flow<List<NotificationProjection>>
}
