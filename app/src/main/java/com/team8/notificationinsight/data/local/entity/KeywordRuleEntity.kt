package com.team8.notificationinsight.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import com.team8.notificationinsight.core.model.KeywordDirection

@Entity(
    tableName = "keyword_rules",
    primaryKeys = ["owner_uid", "keyword_id"],
    foreignKeys = [ForeignKey(
        entity = UserPreferencesEntity::class,
        parentColumns = ["owner_uid"],
        childColumns = ["owner_uid"],
        onDelete = ForeignKey.RESTRICT,
        onUpdate = ForeignKey.NO_ACTION,
    )],
    indices = [Index(value = ["owner_uid", "normalized_phrase"], unique = true)],
)
internal data class KeywordRuleEntity(
    @ColumnInfo(name = "owner_uid")
    val ownerUid: String,
    @ColumnInfo(name = "keyword_id")
    val keywordId: String,
    @ColumnInfo(name = "phrase")
    val phrase: String,
    @ColumnInfo(name = "normalized_phrase")
    val normalizedPhrase: String,
    @ColumnInfo(name = "direction", defaultValue = "'INCREASE'")
    val direction: KeywordDirection = KeywordDirection.INCREASE,
    @ColumnInfo(name = "enabled", defaultValue = "1")
    val enabled: Boolean = true,
) {
    override fun toString(): String = "KeywordRuleEntity(direction=$direction, enabled=$enabled, phrase=REDACTED)"
}
