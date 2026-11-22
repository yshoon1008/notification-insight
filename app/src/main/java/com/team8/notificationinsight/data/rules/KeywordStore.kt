package com.team8.notificationinsight.data.rules

import com.team8.notificationinsight.core.model.KeywordRule
import kotlinx.coroutines.flow.Flow

/** 한 UID의 키워드 전체와 그때의 규칙 버전(user_preferences.rules_revision). */
data class StoredKeywords(val keywords: List<KeywordRule>, val rulesRevision: Long)

/*
 * 키워드 저장 경계(명세 KEY-01~09, DB 설계 4.3 keyword_rules). SettingsStores.kt와 같은 방식이다.
 * 저장소([LocalRuleRepository])가 검증·중복 검사·쓰기 순서를 맡고, 구현은 저장·조회만 한다.
 * Room 구현은 keyword_rules DAO로 붙인다. PK (owner_uid, keyword_id), UNIQUE (owner_uid, normalized_phrase).
 *
 * 공통 규칙
 * - 모든 읽기·쓰기는 ownerUid 하나로 한정한다(AUTH-04).
 * - 쓰기와 rules_revision 증가는 같은 트랜잭션이다(DB 설계 343행). 앱 중요도 쓰기도 같은 버전을 올린다.
 * - 읽기 실패는 Flow 예외로 끝낸다. 빈 목록으로 바꿔 보내지 않는다(KEY-01).
 * - 쓰기 실패는 예외로 알린다. 일부만 쓰지 않는다(KEY-08).
 */
interface KeywordStore {
    /** 정렬: normalizedPhrase, keywordId 오름차순(DB 설계 4.3). 값이 바뀌면 다시 보낸다. */
    fun observe(ownerUid: String): Flow<StoredKeywords>

    suspend fun insert(rule: KeywordRule)

    /** 대상이 없으면 false. 새로 만들지 않는다(KEY-09). */
    suspend fun update(rule: KeywordRule): Boolean

    /** 대상이 없으면 false. */
    suspend fun delete(ownerUid: String, keywordId: String): Boolean
}
