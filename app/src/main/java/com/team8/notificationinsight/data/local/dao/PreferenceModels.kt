package com.team8.notificationinsight.data.local.dao

import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.ScoringSettings
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity

/** All fields are read in one transaction. Null scoring means a successfully read, unstored setting. */
internal data class PreferenceSnapshot(
    val user: UserPreferencesEntity,
    val applications: List<AppPreferencesEntity>,
    val appImportance: Map<String, AppImportance>,
    val storedScoring: ScoringSettings?,
) {
    val selectedPackages: Set<String> get() = applications.filter { it.collectionEnabled }.map { it.packageName }.toSet()
    val effectiveScoring: ScoringSettings get() = storedScoring ?: ScoringSettings.DEFAULT

    override fun toString(): String =
        "PreferenceSnapshot(controlRevision=${user.controlRevision}, rulesRevision=${user.rulesRevision}, data=REDACTED)"
}

internal enum class PreferenceInputField { OWNER_UID, PACKAGE_NAME, CONTROL_REVISION, SELECTED_PACKAGES, SCORING }

internal sealed interface PreferenceWriteResult {
    data class Applied(val snapshot: PreferenceSnapshot) : PreferenceWriteResult
    data class Unchanged(val snapshot: PreferenceSnapshot) : PreferenceWriteResult
    data class Conflict(val actualControlRevision: Long) : PreferenceWriteResult
    data object NotFound : PreferenceWriteResult
    data class InvalidInput(val field: PreferenceInputField) : PreferenceWriteResult
}

/** SQL failures and cancellation propagate separately; callers map errors outside the transaction. */
internal class PreferencesDataException : IllegalStateException("Invalid stored preferences") {
    val code: AppCode = AppCode.DATA_INVALID
}
