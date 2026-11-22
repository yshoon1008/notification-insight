package com.team8.notificationinsight.data.local.dao

import androidx.room.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.text.prepareKeywordText
import com.team8.notificationinsight.data.local.entity.KeywordRuleEntity
import com.team8.notificationinsight.data.local.entity.UserPreferencesEntity
import com.team8.notificationinsight.data.rules.RuleStoreException
import com.team8.notificationinsight.data.rules.StoredKeywords
import kotlinx.coroutines.flow.Flow

@Dao
internal abstract class RulesDao {
    @Query("SELECT rules_revision FROM user_preferences WHERE owner_uid = :uid")
    abstract fun observeRevision(uid: String): Flow<Long?>

    @Query("SELECT * FROM keyword_rules WHERE owner_uid = :uid ORDER BY normalized_phrase ASC, keyword_id ASC")
    abstract suspend fun keywords(uid: String): List<KeywordRuleEntity>

    @Query("SELECT * FROM user_preferences WHERE owner_uid = :uid")
    protected abstract suspend fun user(uid: String): UserPreferencesEntity?

    @Query("SELECT * FROM keyword_rules WHERE owner_uid = :uid AND keyword_id = :id")
    protected abstract suspend fun keyword(uid: String, id: String): KeywordRuleEntity?

    @Transaction
    open suspend fun read(uid: String): StoredKeywords {
        val parent = parent(uid)
        return StoredKeywords(keywords(uid).map(::model), parent.rulesRevision)
    }

    @Transaction
    open suspend fun insert(rule: KeywordRule) {
        val parent = parent(rule.ref.ownerUid)
        val row = entity(rule)
        if (keyword(row.ownerUid, row.keywordId) != null) invalid()
        duplicate(row)
        insertRow(row)
        bump(parent)
    }

    @Transaction
    open suspend fun update(rule: KeywordRule): Boolean {
        val parent = parent(rule.ref.ownerUid)
        val old = keyword(rule.ref.ownerUid, rule.ref.keywordId) ?: return false
        val next = entity(rule)
        if (next == old) return true
        duplicate(next)
        if (updateRow(next.ownerUid, next.keywordId, next.phrase, next.normalizedPhrase, next.direction, next.enabled) != 1) invalid()
        bump(parent)
        return true
    }

    @Transaction
    open suspend fun delete(uid: String, id: String): Boolean {
        val parent = parent(uid)
        if (deleteRow(uid, id) == 0) return false
        bump(parent)
        return true
    }

    private suspend fun parent(uid: String): UserPreferencesEntity {
        if (uid.isBlank()) invalid()
        val row = user(uid) ?: throw RuleStoreException(AppError(AppCode.NOT_INITIALIZED, true))
        if (row.rulesRevision < 0) invalid()
        return row
    }
    private suspend fun duplicate(row: KeywordRuleEntity) {
        if (keywords(row.ownerUid).any { it.keywordId != row.keywordId && it.normalizedPhrase == row.normalizedPhrase })
            throw RuleStoreException(AppError(AppCode.DUPLICATE_KEYWORD, false))
    }
    private suspend fun bump(row: UserPreferencesEntity) {
        if (revision(row.ownerUid, row.rulesRevision, Math.addExact(row.rulesRevision, 1)) != 1) invalid()
    }
    private fun entity(rule: KeywordRule): KeywordRuleEntity {
        val text = prepareKeywordText(rule.phrase)
        if (rule.ref.ownerUid.isBlank() || rule.ref.keywordId.isBlank() || text.phrase.isEmpty() || text.phrase != rule.phrase || text.normalizedPhrase != rule.normalizedPhrase) invalid()
        return KeywordRuleEntity(rule.ref.ownerUid, rule.ref.keywordId, rule.phrase, rule.normalizedPhrase, rule.direction, rule.enabled)
    }
    private fun model(row: KeywordRuleEntity): KeywordRule {
        val rule = KeywordRule(KeywordRef(row.ownerUid, row.keywordId), row.phrase, row.normalizedPhrase, row.direction, row.enabled)
        entity(rule)
        return rule
    }
    private fun invalid(): Nothing = throw RuleStoreException(AppError(AppCode.DATA_INVALID, false))
    @Insert(onConflict = OnConflictStrategy.ABORT) protected abstract suspend fun insertRow(row: KeywordRuleEntity)
    @Query("UPDATE keyword_rules SET phrase=:phrase, normalized_phrase=:normalized, direction=:direction, enabled=:enabled WHERE owner_uid=:uid AND keyword_id=:id")
    protected abstract suspend fun updateRow(uid: String, id: String, phrase: String, normalized: String, direction: KeywordDirection, enabled: Boolean): Int
    @Query("DELETE FROM keyword_rules WHERE owner_uid=:uid AND keyword_id=:id")
    protected abstract suspend fun deleteRow(uid: String, id: String): Int
    @Query("UPDATE user_preferences SET rules_revision=:next WHERE owner_uid=:uid AND rules_revision=:old")
    protected abstract suspend fun revision(uid: String, old: Long, next: Long): Int
}
