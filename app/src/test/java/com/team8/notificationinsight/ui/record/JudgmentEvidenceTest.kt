package com.team8.notificationinsight.ui.record

import com.team8.notificationinsight.analysis.NotificationCategories
import com.team8.notificationinsight.analysis.RuleBasedImportanceAnalyzer
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.text.prepareKeywordText
import org.junit.Assert.*
import org.junit.Test

/**
 * 명세 1.1 8.4 판정 근거 표시. 근거는 실제 분석기 결과로 만든다(8.3 예시, 기본값 40·20·5, 올림 "과제"·내림 "할인").
 * 알림 문구는 모두 합성 자료다.
 */
class JudgmentEvidenceTest {
    private val analyzer = RuleBasedImportanceAnalyzer()
    private val keywords = listOf(keyword("k1", "과제", KeywordDirection.INCREASE), keyword("k2", "할인", KeywordDirection.DECREASE))

    @Test fun onlyAppliedItemsAreListedWithTheTotal() {
        // 8.4 예시: 키워드 '과제' +40, 중요하게 지정한 앱 +20 → 합계 90점
        val body = automatic(analyzed(AppImportance.HIGH, null, body = "과제 제출 안내"))
        assertEquals(AutoImportance.IMPORTANT, body.importance)
        assertEquals(listOf(EvidenceItem("키워드 '과제' 일치", 40), EvidenceItem("e-클래스 · 중요하게 지정한 앱", 20)), body.items)
        assertEquals(90, body.total)
        assertNull(body.filterReason)
        assertFalse(body.isReference)
    }

    @Test fun zeroPointItemsAreHiddenAndAnEmptyListSaysSo() {
        val body = automatic(analyzed(AppImportance.NORMAL, null, body = "모임 장소 안내"))
        assertTrue(body.items.isEmpty())
        assertEquals(30, body.total)
        assertEquals(AutoImportance.NORMAL, body.importance)
    }

    @Test fun categoryAndLowAppShowWithMinusSigns() {
        val body = automatic(analyzed(AppImportance.LOW, NotificationCategories.MESSAGE, body = "과제 제출"))
        assertEquals(
            listOf(EvidenceItem("키워드 '과제' 일치", 40), EvidenceItem("e-클래스 · 덜 중요하게 지정한 앱", -20), EvidenceItem("알림 분류 '메시지'", 5)),
            body.items,
        )
        assertEquals(55, body.total)
        assertEquals("−20", signedPoints(-20))
        assertEquals("+5", signedPoints(5))
    }

    @Test fun aClampedTotalIsMarked() {
        // 8.3: 보통 앱 + 프로모션 + 할인 → 30 − 40 − 5 = −15 → 0점
        val body = automatic(analyzed(AppImportance.NORMAL, NotificationCategories.PROMO, body = "주말 할인"))
        assertEquals(0, body.total)
        assertTrue(body.wasClamped)
        assertEquals(listOf(EvidenceItem("키워드 '할인' 일치", -40), EvidenceItem("알림 분류 '프로모션'", -5)), body.items)
    }

    @Test fun adLabelShowsOnlyTheReasonWithoutATotal() {
        val body = automatic(analyzed(AppImportance.NORMAL, null, title = "(광고) 과제 도우미", body = "과제"))
        assertEquals("(광고) 알림이에요", body.filterReason)
        assertNull(body.total)
        assertTrue(body.items.isEmpty())
    }

    @Test fun conflictAndNoTextShowAReasonAndAReferenceTotal() {
        val conflict = automatic(analyzed(AppImportance.NORMAL, null, body = "과제 교재 할인"))
        assertEquals("올리는 키워드와 내리는 키워드가 함께 있어요", conflict.filterReason)
        assertEquals(30, conflict.total)
        assertTrue(conflict.isReference)
        assertEquals(AutoImportance.REVIEW, conflict.importance)

        val empty = automatic(analyzed(AppImportance.NORMAL, null, title = null, body = null))
        assertEquals("제목과 본문에 분석할 내용이 없어요", empty.filterReason)
        assertEquals(30, empty.total)
    }

    @Test fun sameDirectionKeywordsShareOneLine() {
        val more = keywords + keyword("k3", "마감", KeywordDirection.INCREASE)
        val body = automatic(analyzed(AppImportance.NORMAL, null, body = "과제 마감", keywords = more))
        assertEquals(listOf(EvidenceItem("키워드 '과제'·'마감' 일치", 40)), body.items)
    }

    @Test fun oldRecordsKeepTheirOwnPoints() {
        // 키워드 점수 25로 판정된 기록은 25로, 기본값으로 판정된 기록은 40으로 보인다(ANL-12).
        val lowered = automatic(analyzed(AppImportance.NORMAL, null, body = "과제", scoring = ScoringSettings(25, 20, 5)))
        assertEquals(listOf(EvidenceItem("키워드 '과제' 일치", 25)), lowered.items)
        assertEquals(55, lowered.total)
        assertEquals(AutoImportance.REVIEW, lowered.importance)
    }

    @Test fun manualChoiceGoesOnTopAndAutomaticEvidenceStays() {
        val evidence = analyzed(AppImportance.NORMAL, null, body = "과제").copy(userImportance = UserImportance.NORMAL).judgmentEvidence()
        assertEquals(UserImportance.NORMAL, evidence.manual)
        assertEquals(AutoImportance.IMPORTANT, (evidence.body as EvidenceBody.Automatic).importance)
    }

    @Test fun withoutAValidResultTheStatusIsShown() {
        val base = analyzed(AppImportance.NORMAL, null, body = "과제")
        fun status(r: NotificationRecord) = r.judgmentEvidence().body as EvidenceBody.Status
        assertEquals("분석을 기다리고 있어요", status(base.copy(automaticAnalysis = null, progress = AnalysisProgress(AnalysisStatus.WAITING, 2))).message)
        assertEquals("분석하고 있어요", status(base.copy(automaticAnalysis = null, progress = AnalysisProgress(AnalysisStatus.RUNNING, 2))).message)
        assertTrue(status(base.copy(automaticAnalysis = null, progress = AnalysisProgress(AnalysisStatus.FAILED, 2))).canRetry)
        val changed = base.copy(content = base.content.copy(contentVersion = 2))
        assertEquals("알림 내용이 바뀌어 다시 판정해야 해요", status(changed).message)
        val excluded = base.copy(content = base.content.copy(isOngoing = true), userImportance = UserImportance.IMPORTANT)
        assertEquals("그룹 요약·지속 알림은 자동 판정에서 빼요", status(excluded).message)
        assertEquals(UserImportance.IMPORTANT, excluded.judgmentEvidence().manual)
    }

    @Test fun processingLinesFollowTheSpecExamples() {
        assertEquals("바로 누름 · 2분 뒤", processingLine("바로 누름", ProcessingKind.CLICK_IMMEDIATE, 120_000))
        assertEquals("오래 남아 있음 · 3시간째", processingLine("오래 남아 있음", ProcessingKind.LONG_REMAINING, 3 * 3_600_000L))
        assertEquals("처리 전 · 45초째", processingLine("처리 전", ProcessingKind.PENDING, 45_000))
        assertEquals("나중에 지움 · 1시간 5분 뒤", processingLine("나중에 지움", ProcessingKind.DISMISS_LATER, 65 * 60_000L))
        assertEquals("누름 · 시간 모름", processingLine("누름 · 시간 모름", ProcessingKind.CLICK_TIME_UNKNOWN, null))
        assertEquals("바로 지움", processingLine("바로 지움", ProcessingKind.DISMISS_IMMEDIATE, null))
        assertEquals("2일 3시간", durationText((2 * 24 + 3) * 3_600_000L))
        assertEquals("1일", durationText(24 * 3_600_000L))
    }

    // ---- 도우미 ----

    private fun automatic(record: NotificationRecord) = record.judgmentEvidence().body as EvidenceBody.Automatic

    private fun analyzed(
        app: AppImportance,
        category: String?,
        title: String? = null,
        body: String? = null,
        keywords: List<KeywordRule> = this.keywords,
        scoring: ScoringSettings = ScoringSettings.DEFAULT,
    ): NotificationRecord {
        val content = NotificationContent("sample.school", "e-클래스", title, body, 1_000, 1_000, 1, false, false, category)
        val ref = RecordRef("synthetic-owner", "r1")
        val output = analyzer.analyze(AnalysisInput(AnalysisAttemptRef(ref, 1, 1), content, app, keywords, scoring, 1,
            RuleBasedImportanceAnalyzer.ALGORITHM_VERSION))
        return NotificationRecord(
            ref, content, AnalysisProgress(AnalysisStatus.COMPLETED, 1),
            AutomaticAnalysis(output.score, output.autoImportance, 1, 1, 1, output.algorithmVersion, app, output.reasons),
            userImportance = null, removal = null,
            processing = ProcessingObservation(ProcessingKind.UNOBSERVED_UNKNOWN, null, 1_000),
        )
    }

    private fun keyword(id: String, phrase: String, direction: KeywordDirection): KeywordRule {
        val text = prepareKeywordText(phrase)
        return KeywordRule(KeywordRef("synthetic-owner", id), text.phrase, text.normalizedPhrase, direction, true)
    }
}
