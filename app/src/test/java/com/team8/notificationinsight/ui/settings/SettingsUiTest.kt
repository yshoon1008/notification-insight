package com.team8.notificationinsight.ui.settings

import com.team8.notificationinsight.core.contract.CommandResult
import com.team8.notificationinsight.core.model.*
import org.junit.Assert.*
import org.junit.Test

/** 판정 기준·앱 중요도 화면의 순수 상태 계산. */
class SettingsUiTest {
    private val default = ScoringSettings.DEFAULT

    // ---- 판정 기준 ----

    @Test fun stepsMoveByFivePointsAndStopAtTheRangeEnds() {
        assertEquals(45, default.stepped(ScoringItem.KEYWORD, up = true).keywordPoints)
        assertEquals(35, default.stepped(ScoringItem.KEYWORD, up = false).keywordPoints)
        val maxed = ScoringSettings(50, 50, 20)
        ScoringItem.entries.forEach { assertFalse(it.name, maxed.canStep(it, up = true)) }
        val zero = ScoringSettings(0, 0, 0)
        ScoringItem.entries.forEach { assertFalse(it.name, zero.canStep(it, up = false)) }
        assertEquals(20, ScoringSettings(40, 20, 15).stepped(ScoringItem.CATEGORY, up = true).categoryPoints)
    }

    @Test fun aFailedReadShowsNoValuesInsteadOfDefaults() {
        val state = ScoringUiState().withLoad(LoadState.Error(AppError(AppCode.READ_FAILED, true)))
        assertEquals(SettingsPhase.ERROR, state.phase)
        assertNull(state.draft)
        assertFalse(state.canSave)
    }

    @Test fun editsSurviveAReEmissionOfTheSavedValue() {
        val edited = ScoringUiState().withLoad(LoadState.Content(default)).withStep(ScoringItem.APP, up = true)
        assertTrue(edited.canSave)
        val reloaded = edited.withLoad(LoadState.Content(default))
        assertEquals(25, reloaded.draft!!.appPoints)
        assertTrue(reloaded.hasChanges)
    }

    @Test fun anUneditedDraftFollowsANewSavedValue() {
        val state = ScoringUiState().withLoad(LoadState.Content(default)).withLoad(LoadState.Content(ScoringSettings(25, 20, 5)))
        assertEquals(25, state.draft!!.keywordPoints)
        assertFalse(state.hasChanges)
    }

    @Test fun defaultsAreADraftUntilSaved() {
        val custom = ScoringSettings(25, 30, 0)
        val state = ScoringUiState().withLoad(LoadState.Content(custom)).withDefaultDraft()
        assertEquals(default, state.draft)
        assertEquals(custom, state.saved)
        assertTrue(state.canSave)
        assertFalse(state.canResetToDefault)
    }

    @Test fun saveResultsKeepOrReplaceTheDraft() {
        val editing = ScoringUiState().withLoad(LoadState.Content(default)).withStep(ScoringItem.KEYWORD, up = false).copy(saving = true)
        val failed = editing.withSaveResult(CommandResult.Failed(AppError(AppCode.WRITE_FAILED, true)))
        assertEquals(SaveNotice.SAVE_FAILED, failed.notice)
        assertEquals(35, failed.draft!!.keywordPoints)
        assertEquals(default, failed.saved)
        val saved = editing.withSaveResult(CommandResult.Applied(editing.draft!!))
        assertEquals(SaveNotice.SAVED, saved.notice)
        assertFalse(saved.hasChanges)
    }

    // ---- 앱 중요도 ----

    private val apps = listOf(AppDescriptor("b.chat", "대화"), AppDescriptor("a.school", "학교"), AppDescriptor("c.noname", null))

    @Test fun rowsAreFilledWithNormalOnlyAfterStoredValuesLoad() {
        assertEquals(SettingsPhase.LOADING, AppImportanceSources(catalog = CatalogState.Loaded(apps)).toUiState().phase)
        val failed = AppImportanceSources(rules = LoadState.Error(AppError(AppCode.READ_FAILED, true)), catalog = CatalogState.Loaded(apps))
        assertEquals(SettingsPhase.ERROR, failed.toUiState().phase)
        assertTrue(failed.toUiState().rows.isEmpty())
        val loaded = AppImportanceSources(
            rules = LoadState.Content(listOf(AppRule("a.school", null, AppImportance.HIGH))),
            catalog = CatalogState.Loaded(apps),
        ).toUiState()
        assertEquals(listOf("c.noname", "대화", "학교"), loaded.rows.map { it.label })
        assertEquals(AppImportance.HIGH, loaded.rows.single { it.packageName == "a.school" }.importance)
        assertEquals(AppImportance.NORMAL, loaded.rows.single { it.packageName == "b.chat" }.importance)
    }

    @Test fun storedAppsMissingFromTheCatalogStayListed() {
        val state = AppImportanceSources(
            rules = LoadState.Content(listOf(AppRule("gone.app", null, AppImportance.LOW))),
            catalog = CatalogState.Loaded(apps),
        ).toUiState()
        val last = state.rows.last()
        assertEquals("gone.app", last.packageName)
        assertFalse(last.installed)
        assertEquals(AppImportance.LOW, last.importance)
    }

    @Test fun aCatalogFailureStillShowsStoredValues() {
        val state = AppImportanceSources(
            rules = LoadState.Content(listOf(AppRule("a.school", null, AppImportance.HIGH))),
            catalog = CatalogState.Failed,
        ).toUiState()
        assertEquals(SettingsPhase.CONTENT, state.phase)
        assertTrue(state.catalogFailed)
        assertEquals(listOf("a.school"), state.rows.map { it.packageName })
    }

    @Test fun aRequestShowsTheNewValueAndAFailureRevertsIt() {
        val base = AppImportanceSources(rules = LoadState.Content(emptyList()), catalog = CatalogState.Loaded(apps))
        val requested = base.withRequest("a.school", AppImportance.HIGH)
        val row = requested.toUiState().rows.single { it.packageName == "a.school" }
        assertEquals(AppImportance.HIGH, row.importance)
        assertTrue(row.saving)
        val failed = requested.withResult("a.school", "학교", succeeded = false).toUiState()
        assertEquals(AppImportance.NORMAL, failed.rows.single { it.packageName == "a.school" }.importance)
        assertEquals("학교", failed.failedLabel)
    }

    @Test fun aSuccessKeepsTheNewValueUntilTheStoreCatchesUp() {
        val base = AppImportanceSources(rules = LoadState.Content(emptyList()), catalog = CatalogState.Loaded(apps))
        val done = base.withRequest("a.school", AppImportance.LOW).withResult("a.school", "학교", succeeded = true)
        assertEquals(AppImportance.LOW, done.toUiState().rows.single { it.packageName == "a.school" }.importance)
        val caughtUp = done.withRules(LoadState.Content(listOf(AppRule("a.school", null, AppImportance.LOW))))
        assertTrue(caughtUp.overrides.isEmpty())
        assertEquals(AppImportance.LOW, caughtUp.toUiState().rows.single { it.packageName == "a.school" }.importance)
    }

    @Test fun anEditedDraftSurvivesAReadFailureAndRetryWithNewStoredValues() {
        val edited = ScoringUiState().withLoad(LoadState.Content(default)).withStep(ScoringItem.KEYWORD, up = false)
        val failed = edited.withLoad(LoadState.Error(AppError(AppCode.READ_FAILED, true)))
        assertEquals(SettingsPhase.ERROR, failed.phase)
        assertEquals(35, failed.draft!!.keywordPoints)
        assertNull(failed.saved)
        assertFalse(failed.canSave)
        assertFalse(failed.canResetToDefault)
        assertEquals(failed, failed.withStep(ScoringItem.APP, true))
        assertEquals(failed, failed.withDefaultDraft())

        val retried = failed.withLoad(LoadState.Content(ScoringSettings(20, 20, 5)))
        assertEquals(35, retried.draft!!.keywordPoints)
        assertEquals(20, retried.saved!!.keywordPoints)
        assertTrue(retried.canSave)
    }

    @Test fun supersededSaveDoesNotClaimSuccessOrDiscardTheDraft() {
        val editing = ScoringUiState().withLoad(LoadState.Content(default))
            .withStep(ScoringItem.APP, true).copy(saving = true)
        val superseded = editing.withSaveResult(CommandResult.Superseded)
        assertFalse(superseded.saving)
        assertNull(superseded.notice)
        assertEquals(25, superseded.draft!!.appPoints)
        assertEquals(default, superseded.saved)
    }

    @Test fun aStoreEmissionBeforeAFailedTicketRemainsTheSourceOfTruth() {
        val requested = AppImportanceSources(rules = LoadState.Content(emptyList()), catalog = CatalogState.Loaded(apps))
            .withRequest("a.school", AppImportance.HIGH)
            .withRules(LoadState.Content(listOf(AppRule("a.school", null, AppImportance.HIGH))))
        val failed = requested.withResult("a.school", "학교", succeeded = false).toUiState()
        assertEquals(AppImportance.HIGH, failed.rows.single { it.packageName == "a.school" }.importance)
        assertEquals("학교", failed.failedLabel)
        assertFalse(failed.rows.single { it.packageName == "a.school" }.saving)
    }
}
