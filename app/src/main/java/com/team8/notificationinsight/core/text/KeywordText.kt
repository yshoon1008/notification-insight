package com.team8.notificationinsight.core.text

import com.team8.notificationinsight.core.model.KeywordText

/*
 * 키워드 문구 공통 함수(T-03, 명세 1.1 7.1, 인터페이스 설계 4.3, CHECK-09).
 * 키워드 등록·수정·중복 검사(진승재)와 분석기(김현우)가 같은 함수를 쓴다. 따로 만들지 않는다.
 */

/**
 * 표시 문구는 앞뒤 공백만 지우고 대소문자를 그대로 둔다(KEY-06).
 * 비교 문구는 그 표시 문구에서 영문 A~Z만 a~z로 바꾼다. 내부 공백·다른 문자는 그대로라 "팀 프로젝트"와 "팀프로젝트"는 다르다.
 * 결과의 phrase가 비어 있으면 저장 쪽에서 INVALID_INPUT으로 거부한다([isStorable]).
 */
fun prepareKeywordText(input: String): KeywordText {
    val phrase = input.trim()
    return KeywordText(phrase = phrase, normalizedPhrase = normalizeForMatch(phrase))
}

/** 빈 문구는 저장하지 않는다(KEY-06). */
val KeywordText.isStorable: Boolean get() = normalizedPhrase.isNotEmpty()

/**
 * 제목·본문 각각에 단순 포함인지 본다(명세 1.1 7.1). 두 필드를 이어 붙이지 않으므로
 * 제목 끝과 본문 시작에 걸친 일치는 인정하지 않는다. 빈 문구는 어디에도 일치하지 않는다.
 * 영문 대소문자만 무시하고, %·_ 같은 문자도 그대로 비교한다.
 */
fun matchesKeyword(title: String?, body: String?, normalizedPhrase: String): Boolean {
    if (normalizedPhrase.isEmpty()) return false
    return listOf(title, body).any { field -> field != null && normalizeForMatch(field).contains(normalizedPhrase) }
}

/** 기기 언어 설정에 따라 결과가 달라지지 않도록 lowercase() 대신 ASCII 영문만 직접 바꾼다. */
internal fun normalizeForMatch(text: String): String =
    buildString(text.length) {
        text.forEach { c -> append(if (c in 'A'..'Z') c + ('a' - 'A') else c) }
    }
