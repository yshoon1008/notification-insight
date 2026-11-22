package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.CollectionSettings
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.dao.PreferenceSnapshot
import com.team8.notificationinsight.data.local.dao.PreferenceWriteResult
import com.team8.notificationinsight.data.local.dao.PreferencesDao
import com.team8.notificationinsight.data.local.dao.PreferencesDataException
import kotlinx.coroutines.CancellationException

internal class RoomCollectionControlStore(private val preferences: PreferencesDao) : CollectionControlStore {
    override suspend fun readSettings(ownerUid: String): CollectionSettings = mapped(AppCode.READ_FAILED) {
        val snapshot = preferences.readSnapshot(ownerUid) ?: invalid()
        settings(ownerUid, snapshot)
    }

    override suspend fun writeRequested(ownerUid: String, expectedRevision: Long, requested: Boolean): ControlStoreResult =
        mapped(AppCode.WRITE_FAILED) {
            when (val result = preferences.setCollectionRequested(ownerUid, expectedRevision, requested)) {
                is PreferenceWriteResult.Applied -> ControlStoreResult.Saved(settings(ownerUid, result.snapshot))
                is PreferenceWriteResult.Unchanged -> ControlStoreResult.Saved(settings(ownerUid, result.snapshot))
                is PreferenceWriteResult.Conflict -> ControlStoreResult.Conflict
                PreferenceWriteResult.NotFound, is PreferenceWriteResult.InvalidInput -> invalid()
            }
        }

    override suspend fun writeSelected(ownerUid: String, expectedRevision: Long, packages: Set<String>): ControlStoreResult =
        mapped(AppCode.WRITE_FAILED) {
            when (val result = preferences.setSelectedPackages(ownerUid, expectedRevision, packages)) {
                is PreferenceWriteResult.Applied -> ControlStoreResult.Saved(settings(ownerUid, result.snapshot))
                is PreferenceWriteResult.Unchanged -> ControlStoreResult.Saved(settings(ownerUid, result.snapshot))
                is PreferenceWriteResult.Conflict -> ControlStoreResult.Conflict
                PreferenceWriteResult.NotFound, is PreferenceWriteResult.InvalidInput -> invalid()
            }
        }

    private fun settings(ownerUid: String, snapshot: PreferenceSnapshot): CollectionSettings {
        if (snapshot.user.ownerUid != ownerUid || snapshot.user.controlRevision < 0 || snapshot.selectedPackages.any { it.isBlank() }) invalid()
        return CollectionSettings(snapshot.selectedPackages.toSet(), snapshot.user.collectionRequested, snapshot.user.controlRevision)
    }

    override suspend fun verifyStorage(ownerUid: String): CollectionSettings = mapped(AppCode.WRITE_FAILED) {
        when (val result = preferences.verifyCollectionStorage(ownerUid)) {
            is PreferenceWriteResult.Unchanged -> settings(ownerUid, result.snapshot)
            else -> invalid()
        }
    }

    private fun invalid(): Nothing = throw CollectionControlException(AppError(AppCode.DATA_INVALID, false))

    // Catch only after the DAO transaction has returned/rolled back. Cancellation remains cancellation.
    private suspend fun <T> mapped(code: AppCode, operation: suspend () -> T): T = try {
        operation()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: CollectionControlException) {
        throw failure
    } catch (_: PreferencesDataException) {
        invalid()
    } catch (_: DbEnumConversionException) {
        invalid()
    } catch (_: Exception) {
        throw CollectionControlException(AppError(code, true))
    }
}
