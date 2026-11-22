package com.team8.notificationinsight.data.local.view

import androidx.room.ColumnInfo
import androidx.room.DatabaseView
import androidx.room.Embedded
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.core.model.ReactionState
import com.team8.notificationinsight.data.local.entity.NotificationRecordEntity

private const val PROJECTION_QUERY = """
    SELECT checked.*,
        CASE
            WHEN checked.user_importance IS NOT NULL THEN checked.user_importance
            WHEN checked.has_valid_auto_analysis = 1 THEN checked.auto_importance
            ELSE NULL
        END AS effective_importance,
        CASE
            WHEN checked.removed_observed_at IS NULL OR checked.removal_reason IS NULL THEN 'UNOBSERVED'
            WHEN checked.removal_reason = 1 THEN 'CLICK'
            WHEN checked.removal_reason IN (2, 3) THEN 'DISMISSED'
            ELSE 'OTHER'
        END AS reaction_state,
        CASE
            WHEN checked.removed_observed_at IS NOT NULL AND checked.removal_reason IS NOT NULL
                AND checked.removal_elapsed_ms IS NOT NULL AND checked.removal_elapsed_ms >= 0
            THEN 1 ELSE 0
        END AS has_valid_removal_elapsed
    FROM (
        SELECT original.*,
            CASE WHEN original.is_group_summary <> 0 OR original.is_ongoing <> 0 THEN 1 ELSE 0 END AS is_excluded,
            CASE WHEN original.is_group_summary = 0 AND original.is_ongoing = 0
                AND original.analysis_status = 'COMPLETED'
                AND original.content_version >= 1
                AND original.analysis_content_version IS NOT NULL
                AND original.analysis_content_version = original.content_version
                AND (
                    (original.analysis_decision_rule = 'SCORED'
                        AND original.analysis_score BETWEEN 0 AND 100
                        AND original.auto_importance IN ('IMPORTANT', 'NORMAL', 'REVIEW'))
                    OR (original.analysis_decision_rule = 'AD_LABEL'
                        AND original.analysis_score IS NULL AND original.auto_importance = 'NORMAL')
                )
                AND original.analysis_app_importance IN ('LOW', 'NORMAL', 'HIGH')
                AND original.analysis_rules_revision IS NOT NULL AND original.analysis_rules_revision >= 0
                AND original.analysis_algorithm_version IS NOT NULL AND length(trim(original.analysis_algorithm_version)) > 0
                AND original.analysis_reason_json IS NOT NULL AND length(trim(original.analysis_reason_json)) > 0
                AND original.analysis_error_code IS NULL
            THEN 1 ELSE 0 END AS has_valid_auto_analysis
        FROM notification_records AS original
    ) AS checked
"""

/** SQL validity checks only presence/ranges; reason JSON must be decoded by the later read boundary. */
@DatabaseView(viewName = "notification_projection", value = PROJECTION_QUERY)
internal data class NotificationProjection(
    @Embedded
    val record: NotificationRecordEntity,
    @ColumnInfo(name = "is_excluded")
    val isExcluded: Boolean,
    @ColumnInfo(name = "has_valid_auto_analysis")
    val hasValidAutoAnalysis: Boolean,
    @ColumnInfo(name = "effective_importance")
    val effectiveImportance: AutoImportance?,
    @ColumnInfo(name = "reaction_state")
    val reactionState: ReactionState,
    @ColumnInfo(name = "has_valid_removal_elapsed")
    val hasValidRemovalElapsed: Boolean,
)
