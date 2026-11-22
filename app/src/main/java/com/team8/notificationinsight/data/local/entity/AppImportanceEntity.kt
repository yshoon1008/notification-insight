package com.team8.notificationinsight.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import com.team8.notificationinsight.core.model.AppImportance

@Entity(
    tableName = "app_importance",
    primaryKeys = ["owner_uid", "package_name"],
    foreignKeys = [ForeignKey(
        entity = UserPreferencesEntity::class,
        parentColumns = ["owner_uid"],
        childColumns = ["owner_uid"],
        onDelete = ForeignKey.RESTRICT,
        onUpdate = ForeignKey.NO_ACTION,
    )],
)
internal data class AppImportanceEntity(
    @ColumnInfo(name = "owner_uid")
    val ownerUid: String,
    @ColumnInfo(name = "package_name")
    val packageName: String,
    // The write boundary stores only LOW/HIGH; NORMAL deletes this row.
    @ColumnInfo(name = "importance")
    val importance: AppImportance,
)
