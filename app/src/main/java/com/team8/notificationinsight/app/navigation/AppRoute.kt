package com.team8.notificationinsight.app.navigation

/** Logical screen contracts. Full auth gating and return-context navigation belong to T-17. */
enum class AppRoute(val path: String, val label: String, val owner: String) {
    ENTRY("entry", "진입", "양승훈"),
    LOGIN("login", "로그인", "진승재"),
    SIGNUP("signup", "회원가입", "진승재"),
    COLLECTION_SETUP("collection_setup", "수집 준비", "양승훈"),
    APP_SELECTION("app_selection", "수집 앱 선택", "양승훈"),
    HOME("home", "홈", "김현우"),
    RECORDS("records", "기록", "양승훈"),
    RECORD_DETAIL("record_detail", "알림 상세", "진승재"),
    ARCHIVE("archive", "보관함", "진승재"),
    STATISTICS("statistics", "통계", "김현우"),
    SETTINGS("settings", "설정", "양승훈"),
    KEYWORDS("keywords", "키워드", "진승재"),
    APP_IMPORTANCE("app_importance", "앱 중요도", "김현우"),
    SCORING_CRITERIA("scoring_criteria", "판정 기준", "김현우"),
}
