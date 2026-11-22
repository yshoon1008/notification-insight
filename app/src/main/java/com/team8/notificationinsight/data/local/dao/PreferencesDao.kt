package com.team8.notificationinsight.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.ScoringSettings
import com.team8.notificationinsight.data.local.entity.AppImportanceEntity
import com.team8.notificationinsight.data.local.entity.AppPreferencesEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity

@Dao
internal abstract class PreferencesDao {
    @Transaction
    open suspend fun ensureUser(ownerUid: String): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        val existing = loadSnapshot(ownerUid)
        if (existing != null) return PreferenceWriteResult.Unchanged(existing)
        insertUser(UserPreferencesEntity(ownerUid))
        return applied(ownerUid)
    }

    @Transaction
    open suspend fun readSnapshot(ownerUid: String): PreferenceSnapshot? {
        require(ownerUid.isNotBlank()) { "Owner UID is required" }
        return loadSnapshot(ownerUid)
    }

    @Transaction
    open suspend fun initializeCollectionOff(ownerUid: String): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        val existing = loadSnapshot(ownerUid)
        if (existing == null) {
            insertUser(UserPreferencesEntity(ownerUid))
            return applied(ownerUid)
        }
        if (!existing.user.collectionRequested) return PreferenceWriteResult.Unchanged(existing)
        val nextRevision = Math.addExact(existing.user.controlRevision, 1)
        requireOneRow(updateControl(ownerUid, false, existing.user.controlRevision, nextRevision))
        return applied(ownerUid)
    }

    /** A read alone cannot verify write access. This UPDATE preserves all values and revisions. */
    @Transaction
    open suspend fun verifyCollectionStorage(ownerUid: String): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        val current = loadSnapshot(ownerUid) ?: return PreferenceWriteResult.NotFound
        requireOneRow(updateControl(ownerUid, current.user.collectionRequested, current.user.controlRevision, current.user.controlRevision))
        return PreferenceWriteResult.Unchanged(current)
    }

    @Transaction
    open suspend fun setCollectionRequested(ownerUid: String, expectedControlRevision: Long, requested: Boolean): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        if (expectedControlRevision < 0) return invalid(PreferenceInputField.CONTROL_REVISION)
        val current = loadSnapshot(ownerUid) ?: return PreferenceWriteResult.NotFound
        if (current.user.controlRevision != expectedControlRevision) return PreferenceWriteResult.Conflict(current.user.controlRevision)
        if (requested && current.selectedPackages.isEmpty()) return invalid(PreferenceInputField.SELECTED_PACKAGES)
        if (current.user.collectionRequested == requested) return PreferenceWriteResult.Unchanged(current)
        val nextRevision = Math.addExact(current.user.controlRevision, 1)
        requireOneRow(updateControl(ownerUid, requested, current.user.controlRevision, nextRevision))
        return applied(ownerUid)
    }

    @Transaction
    open suspend fun setSelectedPackages(ownerUid: String, expectedControlRevision: Long, packages: Set<String>): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        if (expectedControlRevision < 0) return invalid(PreferenceInputField.CONTROL_REVISION)
        val selected = packages.toSet()
        if (selected.any { it.isBlank() }) return invalid(PreferenceInputField.PACKAGE_NAME)
        val current = loadSnapshot(ownerUid) ?: return PreferenceWriteResult.NotFound
        if (current.user.controlRevision != expectedControlRevision) return PreferenceWriteResult.Conflict(current.user.controlRevision)
        val collectionRequested = current.user.collectionRequested && selected.isNotEmpty()
        if (current.selectedPackages == selected && current.user.collectionRequested == collectionRequested) {
            return PreferenceWriteResult.Unchanged(current)
        }
        // Check overflow before any child writes. Every later failure must escape the transaction.
        val nextRevision = Math.addExact(current.user.controlRevision, 1)
        val existingPackages = current.applications.map { it.packageName }.toSet()
        for (app in current.applications) {
            val enabled = app.packageName in selected
            if (app.collectionEnabled != enabled) requireOneRow(updateSelection(ownerUid, app.packageName, enabled))
        }
        for (packageName in selected - existingPackages) insertApp(AppPreferencesEntity(ownerUid, packageName, collectionEnabled = true))
        requireOneRow(updateControl(ownerUid, collectionRequested, current.user.controlRevision, nextRevision))
        return applied(ownerUid)
    }

    @Transaction
    open suspend fun setAppImportance(ownerUid: String, packageName: String, importance: AppImportance): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        if (packageName.isBlank()) return invalid(PreferenceInputField.PACKAGE_NAME)
        val current = loadSnapshot(ownerUid) ?: return PreferenceWriteResult.NotFound
        val previous = current.appImportance[packageName] ?: AppImportance.NORMAL
        if (previous == importance) return PreferenceWriteResult.Unchanged(current)
        val nextRevision = Math.addExact(current.user.rulesRevision, 1)
        when {
            importance == AppImportance.NORMAL -> requireOneRow(deleteImportance(ownerUid, packageName))
            previous == AppImportance.NORMAL -> insertImportance(AppImportanceEntity(ownerUid, packageName, importance))
            else -> requireOneRow(updateImportance(ownerUid, packageName, importance))
        }
        requireOneRow(updateRulesRevision(ownerUid, current.user.rulesRevision, nextRevision))
        return applied(ownerUid)
    }

    @Transaction
    open suspend fun setScoring(ownerUid: String, settings: ScoringSettings): PreferenceWriteResult {
        if (ownerUid.isBlank()) return invalid(PreferenceInputField.OWNER_UID)
        if (!settings.isValid) return invalid(PreferenceInputField.SCORING)
        val current = loadSnapshot(ownerUid) ?: return PreferenceWriteResult.NotFound
        if (current.storedScoring == settings) return PreferenceWriteResult.Unchanged(current)
        // An explicit DEFAULT may replace the NULL bundle without changing effective rules.
        val nextRevision = if (current.effectiveScoring == settings) current.user.rulesRevision
            else Math.addExact(current.user.rulesRevision, 1)
        requireOneRow(updateScoring(ownerUid, settings.keywordPoints, settings.appPoints, settings.categoryPoints, current.user.rulesRevision, nextRevision))
        return applied(ownerUid)
    }

    private suspend fun loadSnapshot(ownerUid: String): PreferenceSnapshot? {
        val user = selectUser(ownerUid) ?: return null
        if (user.controlRevision < 0 || user.rulesRevision < 0) throw PreferencesDataException()
        val storedScoring = decodeScoring(user)
        val apps = selectApps(ownerUid)
        val importanceRows = selectImportance(ownerUid)
        if (apps.any { it.packageName.isBlank() }
            || importanceRows.any { it.packageName.isBlank() || it.importance == AppImportance.NORMAL }) {
            throw PreferencesDataException()
        }
        return PreferenceSnapshot(user, apps, importanceRows.associate { it.packageName to it.importance }, storedScoring)
    }

    private fun decodeScoring(user: UserPreferencesEntity): ScoringSettings? {
        val keyword = user.keywordPoints
        val app = user.appPoints
        val category = user.categoryPoints
        if (keyword == null && app == null && category == null) return null
        if (keyword == null || app == null || category == null) throw PreferencesDataException()
        return ScoringSettings(keyword, app, category).also { if (!it.isValid) throw PreferencesDataException() }
    }

    private suspend fun applied(ownerUid: String): PreferenceWriteResult.Applied =
        PreferenceWriteResult.Applied(loadSnapshot(ownerUid) ?: throw PreferencesDataException())

    private fun invalid(field: PreferenceInputField) = PreferenceWriteResult.InvalidInput(field)

    private fun requireOneRow(count: Int) {
        if (count != 1) throw PreferencesDataException()
    }

    @Query("SELECT * FROM user_preferences WHERE owner_uid = :ownerUid")
    protected abstract suspend fun selectUser(ownerUid: String): UserPreferencesEntity?

    @Query("SELECT * FROM app_preferences WHERE owner_uid = :ownerUid ORDER BY package_name ASC")
    protected abstract suspend fun selectApps(ownerUid: String): List<AppPreferencesEntity>

    @Query("SELECT * FROM app_importance WHERE owner_uid = :ownerUid ORDER BY package_name ASC")
    protected abstract suspend fun selectImportance(ownerUid: String): List<AppImportanceEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertUser(user: UserPreferencesEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertApp(app: AppPreferencesEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertImportance(app: AppImportanceEntity)

    @Query("UPDATE user_preferences SET collection_requested = :requested, control_revision = :nextRevision WHERE owner_uid = :ownerUid AND control_revision = :previousRevision")
    protected abstract suspend fun updateControl(ownerUid: String, requested: Boolean, previousRevision: Long, nextRevision: Long): Int

    @Query("UPDATE app_preferences SET collection_enabled = :enabled WHERE owner_uid = :ownerUid AND package_name = :packageName")
    protected abstract suspend fun updateSelection(ownerUid: String, packageName: String, enabled: Boolean): Int

    @Query("UPDATE app_importance SET importance = :importance WHERE owner_uid = :ownerUid AND package_name = :packageName")
    protected abstract suspend fun updateImportance(ownerUid: String, packageName: String, importance: AppImportance): Int

    @Query("DELETE FROM app_importance WHERE owner_uid = :ownerUid AND package_name = :packageName")
    protected abstract suspend fun deleteImportance(ownerUid: String, packageName: String): Int

    @Query("UPDATE user_preferences SET rules_revision = :nextRevision WHERE owner_uid = :ownerUid AND rules_revision = :previousRevision")
    protected abstract suspend fun updateRulesRevision(ownerUid: String, previousRevision: Long, nextRevision: Long): Int

    @Query("UPDATE user_preferences SET keyword_points = :keywordPoints, app_points = :appPoints, category_points = :categoryPoints, rules_revision = :nextRevision WHERE owner_uid = :ownerUid AND rules_revision = :previousRevision")
    protected abstract suspend fun updateScoring(ownerUid: String, keywordPoints: Int, appPoints: Int, categoryPoints: Int, previousRevision: Long, nextRevision: Long): Int
}
