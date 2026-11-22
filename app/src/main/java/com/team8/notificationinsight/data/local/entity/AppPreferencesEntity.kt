package com.team8.notificationinsight.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey

@Entity(
    tableName = "app_preferences",
    primaryKeys = ["owner_uid", "package_name"],
    foreignKeys = [ForeignKey(
        entity = UserPreferencesEntity::class,
        parentColumns = ["owner_uid"],
        childColumns = ["owner_uid"],
        onDelete = ForeignKey.RESTRICT,
        onUpdate = ForeignKey.NO_ACTION,
    )],
)
internal data class AppPreferencesEntity(
    @ColumnInfo(name = "owner_uid")
    val ownerUid: String,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    @ColumnInfo(name = "collection_enabled", defaultValue = "0")
    val collectionEnabled: Boolean = false,
    @ColumnInfo(name = "app_label_cache", defaultValue = "NULL")
    val appLabelCache: String? = null,
)
