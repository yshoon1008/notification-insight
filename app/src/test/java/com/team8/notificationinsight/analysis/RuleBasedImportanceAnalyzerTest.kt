package com.team8.notificationinsight.analysis

import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.model.AnalysisExceptionReason.*
import com.team8.notificationinsight.core.model.AppImportance.HIGH
import com.team8.notificationinsight.core.model.AppImportance.LOW
import com.team8.notificationinsight.core.model.AutoImportance.IMPORTANT
import com.team8.notificationinsight.core.model.AutoImportance.REVIEW
import com.team8.notificationinsight.core.text.prepareKeywordText
import org.junit.Assert.*
import org.junit.Test

/**
 * 명세 1.1 8.3 예시를 그대로 옮겼다. 기본값(키워드 40, 앱 20, 분류 5), 올리는 문구 "과제", 내리는 문구 "할인".
 * 모든 알림 문구는 합성 자료다.
 */
class RuleBasedImportanceAnalyzerTest {
    private val analyzer = RuleBasedImportanceAnalyzer()
    private val assignment = keyword("k-assignment", "과제", KeywordDirection.INCREASE)
    private val discount = keyword("k-discount", "할인", KeywordDirection.DECREASE)

    // ---- 8.3 예시 표 11줄 ----

    @Test fun example01_normalApp_noCategory_noMatch_is30Normal() =
        expect(analyze(AppImportance.NORMAL, null, body = "모임 장소 안내"), 30, AutoImportance.NORMAL)

    @Test fun example02_normalApp_message_noMatch_is35Normal() =
        expect(analyze(AppImportance.NORMAL, NotificationCategories.MESSAGE, body = "모임 장소 안내"), 35, AutoImportance.NORMAL)

    @Test fun example03_highApp_noCategory_noMatch_is50Review() =
        expect(analyze(HIGH, null, body = "모임 장소 안내"), 50, REVIEW)

    @Test fun example04_highApp_message_noMatch_is55Review() =
        expect(analyze(HIGH, NotificationCategories.MESSAGE, body = "모임 장소 안내"), 55, REVIEW)

    @Test fun example05_normalApp_assignmentMatch_is70Important() =
        expect(analyze(AppImportance.NORMAL, null, body = "과제 제출 마감 안내"), 70, IMPORTANT)

    @Test fun example06_lowApp_assignmentMatch_is50Review() =
        expect(analyze(LOW, null, body = "과제 제출 마감 안내"), 50, REVIEW)

    @Test fun example07_normalApp_promo_discountMatch_isClampedTo0Normal() {
        val out = analyze(AppImportance.NORMAL, NotificationCategories.PROMO, body = "주말 할인 쿠폰")
        expect(out, 0, AutoImportance.NORMAL)
        assertEquals(-40, out.reasons.decreaseContribution)
        assertEquals(-5, out.reasons.categoryContribution)
    }

    @Test fun example08_adLabelTitle_isNormalWithoutScoreEvenWithAssignmentMatch() {
        val out = analyze(AppImportance.NORMAL, null, title = "(광고) 과제 도우미 앱", body = "과제를 빠르게")
        assertNull(out.score)
        assertEquals(AutoImportance.NORMAL, out.autoImportance)
        assertEquals(setOf(AD_LABEL), out.reasons.exceptionReasons)
        assertTrue(out.reasons.matchedKeywords.isEmpty())
        assertEquals(0, out.reasons.increaseContribution)
    }

    @Test fun example09_assignmentAndDiscountTogether_isReviewWithReference30() {
        val out = analyze(AppImportance.NORMAL, null, body = "과제 교재 할인")
        expect(out, 30, REVIEW)
        assertEquals(setOf(CONFLICTING_KEYWORDS), out.reasons.exceptionReasons)
        assertEquals(listOf("과제", "할인"), out.reasons.matchedKeywords.map { it.phrase })
    }

    @Test fun example10_titleOnlyAssignment_bodyMissing_is70Important() {
        val out = analyze(AppImportance.NORMAL, null, title = "과제 공지", body = null)
        expect(out, 70, IMPORTANT)
        assertTrue(out.reasons.exceptionReasons.isEmpty())
    }

    @Test fun example11_titleAndBodyMissing_isReviewWithReference30() {
        val out = analyze(AppImportance.NORMAL, null, title = null, body = null)
        expect(out, 30, REVIEW)
        assertEquals(setOf(NO_USABLE_TEXT), out.reasons.exceptionReasons)
    }

    // ---- 8.3 아래 문단: 키워드 점수 25 ----

    @Test fun keywordPoints25_turnsANewAssignmentMatchInto55Review() {
        val out = analyze(AppImportance.NORMAL, null, body = "과제 제출 마감 안내", scoring = ScoringSettings(25, 20, 5))
        expect(out, 55, REVIEW)
        assertEquals(ScoringSettings(25, 20, 5), out.reasons.scoring)
        // 이미 판정된 알림의 근거는 당시 설정값(40)을 담고 있어 그대로 70·중요로 남는다(ANL-12).
        val earlier = analyze(AppImportance.NORMAL, null, body = "과제 제출 마감 안내")
        assertEquals(ScoringSettings.DEFAULT, earlier.reasons.scoring)
        assertEquals(70, earlier.score)
    }

    // ---- 판정 순서·경계 ----

    @Test fun adLabelInBodyAfterSpacesAlsoDecidesNormal() {
        val out = analyze(HIGH, NotificationCategories.MESSAGE, title = "새 소식", body = "  (광고)과제 특가")
        assertNull(out.score)
        assertEquals(setOf(AD_LABEL), out.reasons.exceptionReasons)
    }

    @Test fun adLabelNotAtTheStartIsOrdinaryText() {
        val out = analyze(AppImportance.NORMAL, null, body = "과제 안내 (광고) 아님")
        expect(out, 70, IMPORTANT)
    }

    @Test fun blankFieldsCountAsNoUsableText() {
        val out = analyze(HIGH, null, title = "   ", body = "")
        expect(out, 50, REVIEW)
        assertEquals(setOf(NO_USABLE_TEXT), out.reasons.exceptionReasons)
    }

    @Test fun conflictBeatsAHighScore() {
        val out = analyze(HIGH, NotificationCategories.EVENT, body = "과제 할인", scoring = ScoringSettings(40, 50, 20))
        expect(out, 100, REVIEW)
    }

    @Test fun boundaries60And40AreFixed() {
        assertEquals(IMPORTANT, RuleBasedImportanceAnalyzer.importanceOf(60))
        assertEquals(REVIEW, RuleBasedImportanceAnalyzer.importanceOf(59))
        assertEquals(REVIEW, RuleBasedImportanceAnalyzer.importanceOf(40))
        assertEquals(AutoImportance.NORMAL, RuleBasedImportanceAnalyzer.importanceOf(39))
    }

    @Test fun totalIsClampedTo100() {
        val out = analyze(HIGH, NotificationCategories.REMINDER, body = "과제", scoring = ScoringSettings(50, 50, 20))
        expect(out, 100, IMPORTANT)
        assertEquals(30 + 50 + 50 + 20, with(out.reasons) { baseScore + appContribution + increaseContribution + categoryContribution })
    }

    @Test fun sameDirectionKeywordsAndRepeatsCountOnce() {
        val deadline = keyword("k-deadline", "마감", KeywordDirection.INCREASE)
        val out = analyze(AppImportance.NORMAL, null, title = "과제 마감", body = "과제 과제 마감", keywords = listOf(assignment, deadline, discount))
        expect(out, 70, IMPORTANT)
        assertEquals(listOf("과제", "마감"), out.reasons.matchedKeywords.map { it.phrase })
    }

    @Test fun keywordMatchingIgnoresAsciiCaseButNotTheFieldJoin() {
        val exam = keyword("k-exam", "Exam", KeywordDirection.INCREASE)
        assertEquals(70, analyze(AppImportance.NORMAL, null, body = "final EXAM room", keywords = listOf(exam)).score)
        assertEquals(30, analyze(AppImportance.NORMAL, null, title = "final Ex", body = "am room", keywords = listOf(exam)).score)
    }

    @Test fun disabledKeywordsAreIgnored() {
        val out = analyze(AppImportance.NORMAL, null, body = "과제", keywords = listOf(assignment.copy(enabled = false)))
        expect(out, 30, AutoImportance.NORMAL)
    }

    @Test fun zeroPointsRemoveTheItemFromTheReasons() {
        val out = analyze(HIGH, NotificationCategories.MESSAGE, body = "과제 할인", scoring = ScoringSettings(0, 0, 0))
        expect(out, 30, AutoImportance.NORMAL)
        with(out.reasons) {
            assertEquals(0, appContribution)
            assertEquals(0, categoryContribution)
            assertTrue(matchedKeywords.isEmpty())
            assertTrue(exceptionReasons.isEmpty())
        }
    }

    @Test fun otherCategoriesScoreZero() {
        listOf("email", "social", "transport", "unknown-value", null).forEach {
            assertEquals(it.toString(), 0, analyze(AppImportance.NORMAL, it, body = "모임").reasons.categoryContribution)
        }
        assertEquals(5, analyze(AppImportance.NORMAL, NotificationCategories.MISSED_CALL, body = "모임").reasons.categoryContribution)
        assertEquals(-5, analyze(AppImportance.NORMAL, NotificationCategories.RECOMMENDATION, body = "모임").reasons.categoryContribution)
    }

    @Test fun reasonsKeepTheSettingsAndCategoryActuallyUsed() {
        val out = analyze(HIGH, NotificationCategories.MESSAGE, body = "과제", scoring = ScoringSettings(35, 15, 10))
        with(out.reasons) {
            assertEquals(ScoringSettings(35, 15, 10), scoring)
            assertEquals(30, baseScore)
            assertEquals(15, appContribution)
            assertEquals(35, increaseContribution)
            assertEquals(0, decreaseContribution)
            assertEquals(NotificationCategories.MESSAGE, category)
            assertEquals(10, categoryContribution)
        }
        assertEquals(90, out.score)
    }

    @Test fun sameInputGivesTheSameResult() {
        val input = input(HIGH, NotificationCategories.MESSAGE, "과제 할인 마감", "본문",
            listOf(discount, assignment, keyword("k-deadline", "마감", KeywordDirection.INCREASE)), ScoringSettings.DEFAULT)
        val shuffled = input.copy(activeKeywords = input.activeKeywords.reversed())
        val first = analyzer.analyze(input)
        assertEquals(first, analyzer.analyze(input))
        assertEquals(first, analyzer.analyze(shuffled))
    }

    @Test fun excludedTypesAndUnvalidatedInputsAreRejected() {
        val base = input(AppImportance.NORMAL, null, "과제", null, listOf(assignment), ScoringSettings.DEFAULT)
        assertThrows(IllegalArgumentException::class.java) {
            analyzer.analyze(base.copy(content = base.content.copy(isOngoing = true)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            analyzer.analyze(base.copy(content = base.content.copy(isGroupSummary = true)))
        }
        assertThrows(IllegalArgumentException::class.java) { analyzer.analyze(base.copy(scoring = ScoringSettings(45, 20, 3))) }
        assertThrows(IllegalArgumentException::class.java) { analyzer.analyze(base.copy(algorithmVersion = "1.0")) }
    }

    // ---- 도우미 ----

    private fun expect(out: AnalysisOutput, score: Int, importance: AutoImportance) {
        assertEquals(score, out.score)
        assertEquals(importance, out.autoImportance)
        assertEquals(RuleBasedImportanceAnalyzer.ALGORITHM_VERSION, out.algorithmVersion)
    }

    private fun analyze(
        app: AppImportance,
        category: String?,
        title: String? = null,
        body: String? = null,
        keywords: List<KeywordRule> = listOf(assignment, discount),
        scoring: ScoringSettings = ScoringSettings.DEFAULT,
    ): AnalysisOutput = analyzer.analyze(input(app, category, title, body, keywords, scoring))

    private fun input(
        app: AppImportance,
        category: String?,
        title: String?,
        body: String?,
        keywords: List<KeywordRule>,
        scoring: ScoringSettings,
    ) = AnalysisInput(
        attempt = AnalysisAttemptRef(RecordRef(OWNER, "record-1"), contentVersion = 1, generation = 1),
        content = NotificationContent("sample.app", "샘플 앱", title, body, 1_000, 1_000, 1, false, false, category),
        appImportance = app,
        activeKeywords = keywords,
        scoring = scoring,
        rulesRevision = 1,
        algorithmVersion = RuleBasedImportanceAnalyzer.ALGORITHM_VERSION,
    )

    private fun keyword(id: String, phrase: String, direction: KeywordDirection): KeywordRule {
        val text = prepareKeywordText(phrase)
        return KeywordRule(KeywordRef(OWNER, id), text.phrase, text.normalizedPhrase, direction, enabled = true)
    }

    private companion object { const val OWNER = "synthetic-owner" }
}
