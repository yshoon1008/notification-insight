package com.team8.notificationinsight.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(tableName = "user_preferences", primaryKeys = ["owner_uid"])
internal data class UserPreferencesEntity(
    @ColumnInfo(name = "owner_uid")
    val ownerUid: String,
    @ColumnInfo(name = "collection_requested", defaultValue = "0")
    val collectionRequested: Boolean = false,
    @ColumnInfo(name = "control_revision", defaultValue = "0")
    val controlRevision: Long = 0,
    @ColumnInfo(name = "rules_revision", defaultValue = "0")
    val rulesRevision: Long = 0,
    @ColumnInfo(name = "keyword_points", defaultValue = "NULL")
    val keywordPoints: Int? = null,
    @ColumnInfo(name = "app_points", defaultValue = "NULL")
    val appPoints: Int? = null,
    @ColumnInfo(name = "category_points", defaultValue = "NULL")
    val categoryPoints: Int? = null,
)
