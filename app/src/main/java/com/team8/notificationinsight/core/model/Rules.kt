package com.team8.notificationinsight.core.model

data class KeywordText(val phrase: String, val normalizedPhrase: String)
data class KeywordRule(
    val ref: KeywordRef,
    val phrase: String,
    val normalizedPhrase: String,
    val direction: KeywordDirection,
    val enabled: Boolean,
)
data class KeywordDraft(
    val phrase: String,
    val direction: KeywordDirection = KeywordDirection.INCREASE,
    val enabled: Boolean = true,
)
data class KeywordPatch(
    val phrase: String? = null,
    val direction: KeywordDirection? = null,
    val enabled: Boolean? = null,
)
data class AppRule(val packageName: String, val label: String?, val importance: AppImportance)
data class RuleCatalog(val keywords: List<KeywordRule>, val appRules: List<AppRule>, val rulesRevision: Long)
