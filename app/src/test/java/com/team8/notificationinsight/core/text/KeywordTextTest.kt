package com.team8.notificationinsight.core.text

import org.junit.Assert.*
import org.junit.Test

/** 명세 1.1 7.1 사례 표와 인터페이스 설계 4.3 예시. 모두 합성 문구다. */
class KeywordTextTest {
    @Test fun surroundingSpacesAreTrimmedForDisplayAndMatching() {
        val text = prepareKeywordText("  과제 \t")
        assertEquals("과제", text.phrase)
        assertEquals("과제", text.normalizedPhrase)
    }

    @Test fun displayKeepsCaseWhileExamAndExamCompareAsDuplicates() {
        val upper = prepareKeywordText("Exam")
        val lower = prepareKeywordText("exam")
        assertEquals("Exam", upper.phrase)
        assertEquals("exam", upper.normalizedPhrase)
        assertEquals(upper.normalizedPhrase, lower.normalizedPhrase)
    }

    @Test fun innerSpacesAreKeptSoTeamProjectVariantsDiffer() {
        assertNotEquals(prepareKeywordText("팀 프로젝트").normalizedPhrase, prepareKeywordText("팀프로젝트").normalizedPhrase)
        assertEquals("팀  프로젝트", prepareKeywordText("팀  프로젝트").normalizedPhrase)
    }

    @Test fun onlyAsciiLettersAreLowercased() {
        // 전각 영문·악센트 문자·숫자·기호는 그대로 둔다.
        assertEquals("ＥＸＡＭ É 100% a_b", prepareKeywordText("ＥＸＡＭ É 100% A_B").normalizedPhrase)
    }

    @Test fun blankInputIsNotStorable() {
        assertFalse(prepareKeywordText("").isStorable)
        assertFalse(prepareKeywordText("   ").isStorable)
        assertTrue(prepareKeywordText(" 마감 ").isStorable)
    }

    @Test fun matchesTitleOrBodyIgnoringAsciiCase() {
        val exam = prepareKeywordText("Exam").normalizedPhrase
        assertTrue(matchesKeyword("Final EXAM schedule", null, exam))
        assertTrue(matchesKeyword(null, "midterm exam room", exam))
        assertFalse(matchesKeyword("Final", "schedule", exam))
    }

    @Test fun aMatchAcrossTheTitleEndAndBodyStartDoesNotCount() {
        assertFalse(matchesKeyword("이번 주 과", "제 안내", prepareKeywordText("과제").normalizedPhrase))
    }

    @Test fun missingFieldsAndEmptyPhrasesNeverMatch() {
        assertFalse(matchesKeyword(null, null, "과제"))
        assertFalse(matchesKeyword("과제", "과제", ""))
    }

    @Test fun wildcardLikeCharactersAreLiteral() {
        assertTrue(matchesKeyword("할인 50% 쿠폰", null, prepareKeywordText("50%").normalizedPhrase))
        assertFalse(matchesKeyword("할인 50 쿠폰", null, prepareKeywordText("50%").normalizedPhrase))
        assertFalse(matchesKeyword("ab", null, prepareKeywordText("a_").normalizedPhrase))
    }
}
