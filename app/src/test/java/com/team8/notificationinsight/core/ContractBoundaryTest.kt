package com.team8.notificationinsight.core

import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ContractBoundaryTest {
    @Test fun cancellingAWaiterDoesNotCancelTheAcceptedCommand() = runBlocking {
        val completion = CommandCompletion<Int>("request-1")
        val firstWaiter = launch(start = CoroutineStart.UNDISPATCHED) { completion.ticket.awaitResult() }
        firstWaiter.cancelAndJoin()
        assertTrue(completion.complete(CommandResult.Applied(7)))
        assertEquals(CommandResult.Applied(7), completion.ticket.awaitResult())
    }

    @Test fun aTicketHasOneStableResultForAllWaiters() = runBlocking {
        val completion = CommandCompletion<Int>("request-2")
        assertTrue(completion.complete(CommandResult.Applied(2)))
        assertFalse(completion.complete(CommandResult.Failed(AppError(AppCode.WRITE_FAILED, true))))
        assertEquals("request-2", completion.ticket.requestId)
        assertEquals(completion.ticket.awaitResult(), completion.ticket.awaitResult())
    }

    @Test fun admissionFailuresAndSupersededResultsAreAwaitable() = runBlocking {
        val failed = completedTicket<Unit>(CommandResult.Failed(AppError(AppCode.COMMAND_QUEUE_UNAVAILABLE, true)))
        val rejected = completedTicket<Unit>(CommandResult.Rejected(Rejection(AppCode.BUSY)))
        val superseded = completedTicket<Unit>(CommandResult.Superseded)
        assertTrue(failed.awaitResult() is CommandResult.Failed)
        assertTrue(rejected.awaitResult() is CommandResult.Rejected)
        assertEquals(CommandResult.Superseded, superseded.awaitResult())
    }

    @Test fun credentialsAndNotificationTextAreRedactedFromObjectDescriptions() {
        assertFalse(EmailPasswordInput("private@example.test", "secret-123").toString().contains("secret-123"))
        assertFalse(SignUpInput("private@example.test", "secret-123", "secret-123").toString().contains("secret-123"))
        assertFalse(NotificationContent("sample", null, "private-title", "private-body", 1, 1, 1, false, false).toString().contains("private-title"))
    }

    @Test fun storedOnDoesNotTurnANewSnapshotOn() {
        val snapshot = readySnapshot().copy(settings = LoadState.Content(CollectionSettings(setOf("sample"), true, 4)))
        assertFalse(snapshot.effectiveDesired)
        assertEquals(CollectionPrimaryState.STOPPED, snapshot.primaryState)
        assertNull(snapshot.activeSessionId)
    }

    @Test fun explicitStopTakesPriorityOverStorageErrorAfterPreparation() {
        val error = StorageBlock("block-1", AppError(AppCode.WRITE_FAILED, true))
        val snapshot = readySnapshot().copy(storageBlock = error)
        assertEquals(CollectionPrimaryState.STOPPED, snapshot.primaryState)
        assertEquals(CollectionPrimaryState.STORAGE_BLOCKED, snapshot.copy(effectiveDesired = true).primaryState)
        assertEquals(CollectionPrimaryState.PREPARATION_FAILED, snapshot.copy(initialization = InitializationState.FAILED).primaryState)
    }

    @Test fun onlyTheThreeSpecifiedReasonsAreClickOrUserDismissal() {
        assertEquals(ReactionState.CLICK, RemovalObservation(1, 1).reactionState)
        assertEquals(ReactionState.DISMISSED, RemovalObservation(2, 1).reactionState)
        assertEquals(ReactionState.DISMISSED, RemovalObservation(3, 1).reactionState)
        listOf(8, 10, 11, 999, -1).forEach { assertEquals(ReactionState.OTHER, RemovalObservation(it, 1).reactionState) }
    }

    @Test fun staleAutomaticResultsCannotOverrideManualImportance() {
        val content = NotificationContent("sample", null, "fixture", null, 1, 1, 2, false, false)
        val old = AutomaticAnalysis(70, AutoImportance.IMPORTANT, 1, 1, 1, "1.0", AppImportance.NORMAL,
            AnalysisReasons(2, 30, ScoringSettings.DEFAULT, 0, 40, 0, null, 0, emptyList(), emptySet()))
        val record = NotificationRecord(RecordRef("a", "r"), content, AnalysisProgress(AnalysisStatus.COMPLETED, 2), old, null, null)
        assertNull(record.validAutomaticAnalysis)
        assertNull(record.finalImportance)
        assertEquals(AutoImportance.NORMAL, record.copy(userImportance = UserImportance.NORMAL).finalImportance)
        val excluded = record.copy(content = content.copy(isOngoing = true), userImportance = UserImportance.IMPORTANT)
        assertFalse(excluded.content.isBasic)
        assertEquals(AutoImportance.IMPORTANT, excluded.finalImportance)
        assertNull(excluded.validAutomaticAnalysis)
    }

    @Test fun scoringSettingsAcceptOnlyFivePointStepsInsideTheSpecRanges() {
        assertEquals(ScoringSettings(keywordPoints = 40, appPoints = 20, categoryPoints = 5), ScoringSettings.DEFAULT)
        assertTrue(ScoringSettings.DEFAULT.isValid)
        assertTrue(ScoringSettings(0, 0, 0).isValid)
        assertTrue(ScoringSettings(50, 50, 20).isValid)
        assertFalse(ScoringSettings(55, 20, 5).isValid)
        assertFalse(ScoringSettings(40, 55, 5).isValid)
        assertFalse(ScoringSettings(40, 20, 25).isValid)
        assertFalse(ScoringSettings(42, 20, 5).isValid)
        assertFalse(ScoringSettings(-5, 20, 5).isValid)
    }

    private fun readySnapshot() = CollectionSnapshot(
        context = UserContext("owner", "context"),
        initialization = InitializationState.READY,
        settings = LoadState.Content(CollectionSettings(setOf("sample"), false, 0)),
        permissionGranted = true,
        listenerConnected = true,
    )
}
