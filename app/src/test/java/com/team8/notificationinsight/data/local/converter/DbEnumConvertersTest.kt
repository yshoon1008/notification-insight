package com.team8.notificationinsight.data.local.converter

import com.team8.notificationinsight.core.model.AnalysisStatus
import com.team8.notificationinsight.core.model.AppCode
import com.team8.notificationinsight.core.model.AppImportance
import com.team8.notificationinsight.core.model.AutoImportance
import com.team8.notificationinsight.core.model.KeywordDirection
import com.team8.notificationinsight.core.model.ReactionState
import com.team8.notificationinsight.core.model.UserImportance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DbEnumConvertersTest {
    private val converters = DbEnumConverters()

    @Test fun projectedReactionUsesFixedTextIdentifiers() = assertRoundTrip(
        mapOf(
            ReactionState.CLICK to "CLICK", ReactionState.DISMISSED to "DISMISSED",
            ReactionState.OTHER to "OTHER", ReactionState.UNOBSERVED to "UNOBSERVED",
        ),
        converters::reactionStateToText,
        converters::textToReactionState,
    )

    @Test fun appImportanceUsesFixedTextIdentifiers() = assertRoundTrip(
        mapOf(AppImportance.LOW to "LOW", AppImportance.NORMAL to "NORMAL", AppImportance.HIGH to "HIGH"),
        converters::appImportanceToText,
        converters::textToAppImportance,
    )

    @Test fun keywordDirectionUsesFixedTextIdentifiers() = assertRoundTrip(
        mapOf(KeywordDirection.INCREASE to "INCREASE", KeywordDirection.DECREASE to "DECREASE"),
        converters::keywordDirectionToText,
        converters::textToKeywordDirection,
    )

    @Test fun automaticImportanceUsesFixedTextIdentifiers() = assertRoundTrip(
        mapOf(AutoImportance.IMPORTANT to "IMPORTANT", AutoImportance.NORMAL to "NORMAL", AutoImportance.REVIEW to "REVIEW"),
        converters::autoImportanceToText,
        converters::textToAutoImportance,
    )

    @Test fun manualImportanceUsesFixedTextIdentifiers() = assertRoundTrip(
        mapOf(UserImportance.IMPORTANT to "IMPORTANT", UserImportance.NORMAL to "NORMAL"),
        converters::userImportanceToText,
        converters::textToUserImportance,
    )

    @Test fun analysisStatusUsesFixedTextIdentifiers() = assertRoundTrip(
        mapOf(
            AnalysisStatus.WAITING to "WAITING",
            AnalysisStatus.RUNNING to "RUNNING",
            AnalysisStatus.COMPLETED to "COMPLETED",
            AnalysisStatus.FAILED to "FAILED",
            AnalysisStatus.EXCLUDED to "EXCLUDED",
        ),
        converters::analysisStatusToText,
        converters::textToAnalysisStatus,
    )

    @Test fun decisionRuleKeepsScoredAndAdvertisementDistinct() = assertRoundTrip(
        mapOf(DbAnalysisDecisionRule.SCORED to "SCORED", DbAnalysisDecisionRule.AD_LABEL to "AD_LABEL"),
        converters::decisionRuleToText,
        converters::textToDecisionRule,
    )

    @Test fun controlledErrorCodesRoundTripWithoutExceptionMessages() {
        AppCode.entries.filter { it != AppCode.IMPLEMENTATION_UNAVAILABLE }.forEach { code ->
            assertEquals(code.name, converters.appCodeToText(code))
            assertEquals(code, converters.textToAppCode(code.name))
        }
    }

    @Test fun nullIsPreservedInBothDirections() {
        listOf(
            converters.reactionStateToText(null), converters.textToReactionState(null),
            converters.appImportanceToText(null), converters.textToAppImportance(null),
            converters.keywordDirectionToText(null), converters.textToKeywordDirection(null),
            converters.autoImportanceToText(null), converters.textToAutoImportance(null),
            converters.userImportanceToText(null), converters.textToUserImportance(null),
            converters.analysisStatusToText(null), converters.textToAnalysisStatus(null),
            converters.decisionRuleToText(null), converters.textToDecisionRule(null),
            converters.appCodeToText(null), converters.textToAppCode(null),
        ).forEach { assertNull(it) }
    }

    @Test fun malformedIdentifiersAreDataErrorsWithoutRawValuesInMessages() {
        val decoders: List<(String?) -> Any?> = listOf(
            converters::textToReactionState,
            converters::textToAppImportance,
            converters::textToKeywordDirection,
            converters::textToAutoImportance,
            converters::textToUserImportance,
            converters::textToAnalysisStatus,
            converters::textToDecisionRule,
            converters::textToAppCode,
        )
        listOf("", "0", "1", "-1", "normal", "NORMAL ", " WAITING", "AD_LABEL\n", "private-invalid-text").forEach { raw ->
            decoders.forEach { decode ->
                val error = assertThrows(DbEnumConversionException::class.java) { decode(raw) }
                assertEquals(AppCode.DATA_INVALID, error.code)
                if (raw.isNotEmpty()) assertFalse(error.message.orEmpty().contains(raw))
            }
        }
    }

    @Test fun identifiersFromOtherEnumTypesAreRejected() {
        assertThrows(DbEnumConversionException::class.java) { converters.textToReactionState("NORMAL") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToAppImportance("IMPORTANT") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToKeywordDirection("NORMAL") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToAutoImportance("HIGH") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToUserImportance("REVIEW") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToAnalysisStatus("NORMAL") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToDecisionRule("COMPLETED") }
        assertThrows(DbEnumConversionException::class.java) { converters.textToAppCode("FAILED") }
    }

    @Test fun scaffoldOnlyErrorCodeCannotBePersistedOrDecoded() {
        assertThrows(DbEnumConversionException::class.java) { converters.appCodeToText(AppCode.IMPLEMENTATION_UNAVAILABLE) }
        assertThrows(DbEnumConversionException::class.java) { converters.textToAppCode("IMPLEMENTATION_UNAVAILABLE") }
    }

    private fun <T> assertRoundTrip(cases: Map<T, String>, encode: (T?) -> String?, decode: (String?) -> T?) {
        cases.forEach { (value, identifier) ->
            assertEquals(identifier, encode(value))
            assertEquals(value, decode(identifier))
        }
    }
}
