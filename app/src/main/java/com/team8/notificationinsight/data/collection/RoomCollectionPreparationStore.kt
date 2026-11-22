package com.team8.notificationinsight.data.collection

import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppError
import com.team8.notificationinsight.core.model.CollectionSettings
import com.team8.notificationinsight.data.local.converter.DbEnumConversionException
import com.team8.notificationinsight.data.local.dao.PreferencesDao
import com.team8.notificationinsight.data.local.dao.PreferencesDataException
import com.team8.notificationinsight.data.local.dao.PreferenceWriteResult
import kotlinx.coroutines.CancellationException

internal class RoomCollectionPreparationStore(private val preferences: PreferencesDao) : CollectionPreparationStore {
    override suspend fun readForRestore(ownerUid: String): CollectionSettings {
        try {
            when (preferences.ensureUser(ownerUid)) {
                is PreferenceWriteResult.Applied, is PreferenceWriteResult.Unchanged -> Unit
                else -> throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
            }
            val snapshot = preferences.readSnapshot(ownerUid)
                ?: throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
            if (snapshot.user.ownerUid != ownerUid || snapshot.user.controlRevision < 0 || snapshot.selectedPackages.any { it.isBlank() })
                throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
            return CollectionSettings(snapshot.selectedPackages.toSet(), snapshot.user.collectionRequested, snapshot.user.controlRevision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: CollectionPreparationException) {
            throw failure
        } catch (_: PreferencesDataException) {
            throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
        } catch (_: DbEnumConversionException) {
            throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
        } catch (_: Exception) {
            throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
        }
    }

    override suspend fun initializeOff(ownerUid: String): CollectionSettings {
        try {
            val snapshot = when (val result = preferences.initializeCollectionOff(ownerUid)) {
                is PreferenceWriteResult.Applied -> result.snapshot
                is PreferenceWriteResult.Unchanged -> result.snapshot
                else -> throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
            }
            if (snapshot.user.ownerUid != ownerUid || snapshot.user.collectionRequested) {
                throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
            }
            return CollectionSettings(snapshot.selectedPackages.toSet(), false, snapshot.user.controlRevision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: CollectionPreparationException) {
            throw failure
        } catch (_: PreferencesDataException) {
            throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
        } catch (_: DbEnumConversionException) {
            throw CollectionPreparationException(AppError(AppCode.DATA_INVALID, false))
        } catch (_: Exception) {
            // Error mapping is outside the Room transaction; no raw SQL or stored values escape.
            throw CollectionPreparationException(AppError(AppCode.INITIALIZATION_FAILED, true))
        }
    }
}
