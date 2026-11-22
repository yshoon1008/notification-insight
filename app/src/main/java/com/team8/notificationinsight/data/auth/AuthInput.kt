package com.team8.notificationinsight.data.auth

import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.Rejection

/** Firebase 이메일·비밀번호 인증의 최소 길이. 화면 안내 문구와 같은 값이다(화면 흐름 5.1). */
const val MIN_PASSWORD_LENGTH = 6

// shortcut: '@' 앞뒤와 점만 보는 느슨한 형식 검사, 실제 판정은 Firebase가 한다. 오탐이 보고되면 Patterns.EMAIL_ADDRESS로 바꾼다.
private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

/** 로그인 입력 검사. 문제가 없으면 null. 첫 번째 문제 필드 하나만 돌려준다. */
fun validateSignIn(email: String, password: String): Rejection? = when {
    !EMAIL.matches(email.trim()) -> Rejection(AppCode.INVALID_INPUT, "email")
    password.isEmpty() -> Rejection(AppCode.INVALID_INPUT, "password")
    else -> null
}

/** 가입 입력 검사: 형식·비밀번호 길이·확인값 일치(화면 흐름 5.2). */
fun validateSignUp(email: String, password: String, confirmation: String): Rejection? = when {
    !EMAIL.matches(email.trim()) -> Rejection(AppCode.INVALID_INPUT, "email")
    password.length < MIN_PASSWORD_LENGTH -> Rejection(AppCode.INVALID_INPUT, "password")
    password != confirmation -> Rejection(AppCode.INVALID_INPUT, "confirmation")
    else -> null
}
