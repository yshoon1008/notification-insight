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
    val rules = RuleCatalog(
        listOf(keyword),
        listOf(AppRule("sample.school", "샘플 학교", AppImportance.NORMAL)),
        rulesRevision = 1,
    )

    private fun record(
        id: String, pkg: String, label: String, title: String,
        importance: AutoImportance?, score: Int? = 30, ongoing: Boolean = false,
        manual: UserImportance? = null, removalReason: Int? = null,
        removalElapsedMillis: DurationMillis? = null, advertisement: Boolean = false,
        category: String? = null,
    ): NotificationRecord {
        val reasons = AnalysisReasons(
            baseScore = 30,
            scoring = ScoringSettings.DEFAULT,
            appContribution = if (score == 50) 20 else 0,
            increaseContribution = if (score == 70) 40 else 0,
            decreaseContribution = 0,
            category = category,
            categoryContribution = 0,
            matchedKeywords = if (score == 70) listOf(MatchedKeyword("sample-keyword", "과제", KeywordDirection.INCREASE)) else emptyList(),
            exceptionReasons = if (advertisement) setOf(AnalysisExceptionReason.AD_LABEL) else emptySet(),
        )
        return NotificationRecord(
            RecordRef(context.ownerUid, id),
            NotificationContent(pkg, label, title, null, observedAt, observedAt, 1, false, ongoing, category),
            AnalysisProgress(
                if (ongoing) AnalysisStatus.EXCLUDED else if (importance == null) AnalysisStatus.FAILED else AnalysisStatus.COMPLETED,
                1, if (!ongoing && importance == null) AppCode.ANALYSIS_FAILED else null,
            ),
            importance?.let { AutomaticAnalysis(score, it, 1, 1, 1, "1.1", if (score == 50) AppImportance.HIGH else AppImportance.NORMAL, reasons) },
            manual,
            removalReason?.let { RemovalObservation(it, observedAt + (removalElapsedMillis ?: 30_000), removalElapsedMillis) },
            ProcessingObservation(
                when (removalReason) {
                    null -> ProcessingKind.UNOBSERVED_UNKNOWN
                    1 -> when {
                        removalElapsedMillis == null -> ProcessingKind.CLICK_TIME_UNKNOWN
                        removalElapsedMillis <= 180_000 -> ProcessingKind.CLICK_IMMEDIATE
                        else -> ProcessingKind.CLICK_LATER
                    }
                    2, 3 -> when {
                        removalElapsedMillis == null -> ProcessingKind.DISMISS_TIME_UNKNOWN
                        removalElapsedMillis <= 180_000 -> ProcessingKind.DISMISS_IMMEDIATE
                        else -> ProcessingKind.DISMISS_LATER
                    }
                    else -> ProcessingKind.OTHER_REMOVED
                }, removalElapsedMillis, readAt,
            ),
        )
    }

    val records: List<NotificationRecord> = listOf(
        record("sample-1", "sample.school", "샘플 학교", "과제 제출 안내 · 합성 자료", AutoImportance.IMPORTANT, 70, removalReason = 1, removalElapsedMillis = 30_000, category = "sample.synthetic"),
        record("sample-2", "sample.chat", "샘플 대화", "(광고) 행사 안내 · 합성 자료", AutoImportance.NORMAL, score = null, removalReason = 2, advertisement = true),
        record("sample-3", "sample.school", "샘플 학교", "새 소식 · 합성 자료", AutoImportance.REVIEW, 50, removalReason = 8),
        record("sample-4", "sample.monitor", "샘플 상태", "지속 알림 · 수동 중요 예시", null, ongoing = true, manual = UserImportance.IMPORTANT),
        record("sample-5", "sample.shop", "샘플 쇼핑", "분석 실패 예시 · 합성 자료", null),
    )
}
