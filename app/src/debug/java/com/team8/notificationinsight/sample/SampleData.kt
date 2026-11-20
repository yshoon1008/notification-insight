package com.team8.notificationinsight.sample

import com.team8.notificationinsight.core.model.*
import java.time.Instant

/** Invented fixtures, fixed at 2026-11-05. Never pass this context to a real collector. */
object SampleData {
    val context = UserContext("sample-user", "sample-context")
    val calendar = CalendarContext("2026-11-05", "Asia/Seoul", 1)
    val observedAt = Instant.parse("2026-11-05T00:00:00Z").toEpochMilli()
    val readAt = observedAt + 60_000
    val keyword = KeywordRule(KeywordRef(context.ownerUid, "sample-keyword"), "과제", "과제", KeywordDirection.INCREASE, true)
    /** 앱 중요도 화면용 합성 앱 목록. 패키지 이름은 실제 앱과 겹치지 않게 sample.로 시작한다. */
    val apps = listOf(
        AppDescriptor("sample.school", "샘플 학교"),
        AppDescriptor("sample.chat", "샘플 대화"),
        AppDescriptor("sample.shop", "샘플 쇼핑"),
        AppDescriptor("sample.monitor", "샘플 상태"),
    )
    /** 처음 보여 줄 앱 중요도. sample.retired는 앱 목록에서 사라졌지만 설정이 남은 예시다. */
    val appImportance = mapOf(
        context.ownerUid to mapOf("sample.shop" to AppImportance.LOW, "sample.retired" to AppImportance.HIGH),
    )
    val rules = RuleCatalog(
        listOf(keyword),
        listOf(AppRule("sample.school", "샘플 학교", AppImportance.NORMAL)),
        rulesRevision = 1,
    )

    private fun record(
        id: String, pkg: String, label: String, title: String,
        importance: AutoImportance?, score: Int = 30, ongoing: Boolean = false,
        manual: UserImportance? = null, removalReason: Int? = null,
    ): NotificationRecord {
        val reasons = AnalysisReasons(
            baseScore = 30,
            scoring = ScoringSettings.DEFAULT,
            appContribution = if (score == 50) 20 else 0,
            increaseContribution = if (score == 70) 40 else 0,
            decreaseContribution = 0,
            category = null,
            categoryContribution = 0,
            matchedKeywords = if (score == 70) listOf(MatchedKeyword("sample-keyword", "과제", KeywordDirection.INCREASE)) else emptyList(),
            exceptionReasons = emptySet(),
        )
        return NotificationRecord(
            RecordRef(context.ownerUid, id),
            NotificationContent(pkg, label, title, null, observedAt, observedAt, 1, false, ongoing),
            AnalysisProgress(
                if (ongoing) AnalysisStatus.EXCLUDED else if (importance == null) AnalysisStatus.FAILED else AnalysisStatus.COMPLETED,
                1, if (!ongoing && importance == null) AppCode.ANALYSIS_FAILED else null,
            ),
            importance?.let { AutomaticAnalysis(score, it, 1, 1, 1, "1.0", if (score == 50) AppImportance.HIGH else AppImportance.NORMAL, reasons) },
            manual,
            removalReason?.let { RemovalObservation(it, observedAt + 30_000) },
        )
    }

    val records: List<NotificationRecord> = listOf(
        record("sample-1", "sample.school", "샘플 학교", "과제 제출 안내 · 합성 자료", AutoImportance.IMPORTANT, 70, removalReason = 1),
        record("sample-2", "sample.chat", "샘플 대화", "모임 소식 · 합성 자료", AutoImportance.NORMAL, removalReason = 2),
        record("sample-3", "sample.school", "샘플 학교", "새 소식 · 합성 자료", AutoImportance.REVIEW, 50, removalReason = 8),
        record("sample-4", "sample.monitor", "샘플 상태", "지속 알림 · 수동 중요 예시", null, ongoing = true, manual = UserImportance.IMPORTANT),
        record("sample-5", "sample.shop", "샘플 쇼핑", "분석 실패 예시 · 합성 자료", null),
    )
}
