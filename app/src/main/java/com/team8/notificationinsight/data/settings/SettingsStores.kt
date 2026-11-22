package com.team8.notificationinsight.data.settings

import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.ScoringSettings
import kotlinx.coroutines.flow.Flow

/*
 * 판정 기준·앱 중요도의 저장 경계(명세 1.1 7.2·7.3, 12.2 "앱 중요도"·"판정 기준").
 * 저장소(Repository)와 화면은 이 인터페이스만 본다. 실제 구현은 Room이 들어온 뒤 DAO로 붙인다(양승훈 님 T-04).
 * Room 어댑터는 실제 저장 경로를 제공한다. debug 샘플 구현은 실제 수집 경로에 연결하지 않는다.
 *
 * 공통 규칙
 * - 모든 읽기·쓰기는 ownerUid 하나로 한정한다. 다른 UID의 값을 섞지 않는다(AUTH-04).
 * - 읽기 실패는 Flow에서 예외로 끝낸다. 빈 값(null·빈 맵)으로 바꿔 보내지 않는다. 저장소가 오류로 바꿔 화면에 알린다.
 * - 쓰기 실패는 예외로 알린다. 일부만 쓰지 않는다.
 * - 값이 바뀌면 observe가 새 값을 다시 보낸다(Room의 관측 쿼리처럼).
 */

/** 판정 기준 세 점수. Room에서는 사용자 설정 테이블의 열 세 개(keyword/app/category points)면 충분하다. */
interface ScoringSettingsStore {
    /** 저장한 적 없으면 null. 저장소가 null을 기본값으로 바꾼다. 읽기 실패는 예외. */
    fun observe(ownerUid: String): Flow<ScoringSettings?>

    /** 세 값을 한 번에 쓴다. 검증은 저장소가 먼저 끝낸 뒤 부른다. */
    suspend fun write(ownerUid: String, settings: ScoringSettings)
}

/**
 * 앱 중요도. 키는 (ownerUid, packageName)이다. 표시명이 같아도 패키지가 다르면 다른 앱이다(APP-02).
 * 수집 앱 선택과 따로 저장한다. 선택을 해제해도 지우지 않는다(APP-04).
 */
interface AppImportanceStore {
    /** 저장된 앱만 담는다. 없는 앱은 보통이다. 읽기 실패는 예외. */
    fun observe(ownerUid: String): Flow<Map<String, AppImportance>>

    /** NORMAL을 쓰면 구현은 행을 지워도 되고 NORMAL로 남겨도 된다. 읽을 때 결과가 같으면 된다. */
    suspend fun write(ownerUid: String, packageName: String, importance: AppImportance)
}
