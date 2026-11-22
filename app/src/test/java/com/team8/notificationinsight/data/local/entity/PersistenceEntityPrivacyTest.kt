package com.team8.notificationinsight.data.local.entity

import com.team8.notificationinsight.core.model.AnalysisStatus
import org.junit.Assert.assertFalse
import org.junit.Test

class PersistenceEntityPrivacyTest {
    @Test fun notificationDescriptionDoesNotExposeRawContentOrIdentifiers() {
        val record = NotificationRecordEntity(
            ownerUid = "private-owner",
            recordId = "private-record",
            systemNotificationKey = "private-system-key",
            packageName = "private-package",
            firstObservedAt = 1,
            lastContentUpdatedAt = 1,
            analysisStatus = AnalysisStatus.COMPLETED,
            appLabel = "private-label",
            title = "private-title",
            body = "private-body",
            notificationCategory = "private-category",
            analysisReasonJson = "{\"source\":\"private-reason\"}",
        )

        assertFalse(record.toString().contains("private-"))
    }

    @Test fun keywordDescriptionDoesNotExposePhrasesOrIdentifiers() {
        val rule = KeywordRuleEntity(
            ownerUid = "private-owner",
            keywordId = "private-keyword",
            phrase = "private-Phrase",
            normalizedPhrase = "private-phrase",
        )

        assertFalse(rule.toString().contains("private-"))
    }
}
