package com.team8.notificationinsight.ui.collection

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordsSettingsViewModelTest {
    private val user = UserContext("synthetic-ui", "synthetic-context")
    private class Sessions(user: UserContext) : SessionController {
        override val state = MutableStateFlow<SessionState>(SessionState.Active(user, SessionEntryReason.SIGN_IN))
        override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> = error("No authentication")
        override fun signUp(input: SignUpInput): CommandTicket<UserContext> = error("No authentication")
        override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> = error("No authentication")
        override fun retrySessionCheck() = completedTicket(CommandResult.Applied(Unit))
    }
    private class Collector(user: UserContext) : CollectionController {
        override val state = MutableStateFlow(CollectionSnapshot(context = user, initialization = InitializationState.READY))
        var next: () -> CommandTicket<CollectionSnapshot> = { error("No command expected") }
        var selected: Set<String>? = null
        override fun requestStart(context: UserContext) = next()
        override fun requestStop(context: UserContext) = next()
        override fun retryInitialization(context: UserContext) = next()
        override fun retryStorage(context: UserContext, blockId: String) = next()
        override fun retryStopPersistence(context: UserContext, failedRequestId: String) = next()
        override fun refreshEnvironment(context: UserContext) = next()
        override fun setSelectedApps(context: UserContext, packages: Set<String>): CommandTicket<CollectionSnapshot> { selected = packages; return next() }
    }
    private class Records : NotificationRepository {
        override fun observeRecords(context: UserContext, query: RecordQuery): Flow<LoadState<RecordListSnapshot>> = emptyFlow()
        override fun observeRecord(context: UserContext, recordId: String): Flow<LoadState<NotificationRecord?>> = emptyFlow()
        override fun setUserImportance(context: UserContext, recordId: String, importance: UserImportance?): CommandTicket<Unit> = error("No record write")
        override fun deleteRecord(context: UserContext, recordId: String): CommandTicket<DeleteReceipt> = error("No record write")
        override fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt> = error("No record write")
        override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> = error("No analysis")
    }
    private inner class Fixture {
        val sessions = Sessions(user)
        val collector = Collector(user)
        val models = ViewModelStore()
        lateinit var model: CollectionRecordsViewModel
        init { main {
            model = CollectionRecordsViewModel(sessions, collector, Records(), object : AppCatalogPort {
                override suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>> = error("No app query")
            }, object : NotificationAccessPort {
                override fun readAccessState(): AccessSnapshot = error("No platform query")
                override fun openAccessSettings(): CommandResult<Unit> = error("No screen input")
            }, object : CalendarRefreshSource {
                override fun observe() = flowOf(CalendarContext("2026-11-23", "UTC", 1))
                override fun refreshNow() = Unit
            }, object : AnalysisController {
                override val failure = MutableStateFlow<AnalysisIssue?>(null)
                override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> = error("No analysis")
            })
            models.put("records", model)
        } }
        fun finish(command: CommandCompletion<CollectionSnapshot>, result: CommandResult<CollectionSnapshot>) {
            main { command.complete(result) }; InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        }
    }
    private fun main(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    private fun fixture(block: (Fixture) -> Unit) {
        val f = Fixture()
        try { block(f) } finally { main { f.models.clear() } }
    }

    @Test fun filterAndSearchPreserveTheCallerPeriodTypeAndApp() = fixture { f ->
        val request = RecordQuery("caller", PeriodFilter.LAST_7_DAYS, TypeScope.BASIC, "test.app", FinalFilter.ALL, "phrase")
        main {
            f.model.openList(user, request)
            val before = f.model.recordQuery.value
            f.model.selectFinalFilter(user, FinalFilter.IMPORTANT)
            val filtered = f.model.recordQuery.value
            assertNotEquals(before.queryId, filtered.queryId)
            assertEquals(before.copy(queryId = filtered.queryId, finalFilter = FinalFilter.IMPORTANT), filtered)
            f.model.search(user, "new phrase")
            assertEquals(filtered.copy(queryId = f.model.recordQuery.value.queryId, searchText = "new phrase"), f.model.recordQuery.value)
            val unchanged = f.model.recordQuery.value
            f.model.selectFinalFilter(user, FinalFilter.IMPORTANT)
            assertEquals(unchanged, f.model.recordQuery.value)
        }
    }

    @Test fun anotherAuthenticationContextCannotChangeTheOldQuery() = fixture { f ->
        main {
            val before = f.model.recordQuery.value
            f.sessions.state.value = SessionState.Active(user.copy(contextId = "new-context"), SessionEntryReason.SIGN_IN)
            f.model.selectFinalFilter(user, FinalFilter.IMPORTANT)
            assertEquals(before, f.model.recordQuery.value)
        }
    }

    @Test fun successfulControlRequestsReturnOnlyAfterAppliedCompletion() = fixture { f ->
        val command = CommandCompletion<CollectionSnapshot>()
        main { f.collector.next = { command.ticket }; f.model.start(user) }
        val id = f.model.action.value.id
        assertTrue(f.model.action.value.busy)
        assertNull(f.model.action.value.setupCompletedFor)
        f.finish(command, CommandResult.Applied(f.collector.state.value.copy(effectiveDesired = true)))
        assertFalse(f.model.action.value.busy)
        assertEquals(id, f.model.action.value.id)
        assertEquals(user, f.model.action.value.setupCompletedFor)
        assertNull(f.model.action.value.selectionSavedFor)
    }

    @Test fun failedRejectedOrSupersededControlNeverRequestsSuccessfulReturn() {
        for (result in listOf(CommandResult.Failed(AppError(AppCode.WRITE_FAILED, true)),
            CommandResult.Rejected(Rejection(AppCode.NOT_INITIALIZED)), CommandResult.Superseded)) fixture { f ->
            val command = CommandCompletion<CollectionSnapshot>()
            main { f.collector.next = { command.ticket }; f.model.stop(user) }
            f.finish(command, result)
            assertNull(f.model.action.value.setupCompletedFor)
            assertFalse(f.model.action.value.busy)
        }
    }

    @Test fun selectedAppsSuccessReturnsFromTheEditorWithoutLeavingCollectionSetup() = fixture { f ->
        val command = CommandCompletion<CollectionSnapshot>()
        val selected = mutableSetOf("test.app")
        main { f.collector.next = { command.ticket }; f.model.saveApps(user, selected); selected.clear() }
        assertEquals(setOf("test.app"), f.collector.selected)
        f.finish(command, CommandResult.Applied(f.collector.state.value))
        assertEquals(user, f.model.action.value.selectionSavedFor)
        assertNull(f.model.action.value.setupCompletedFor)
    }

    @Test fun preparationRetryDoesNotAutomaticallyLeaveTheSetupScreen() = fixture { f ->
        val command = CommandCompletion<CollectionSnapshot>()
        main { f.collector.next = { command.ticket }; f.model.retryInitialization(user) }
        f.finish(command, CommandResult.Applied(f.collector.state.value))
        assertNull(f.model.action.value.setupCompletedFor)
    }

    @Test fun anOlderStartCompletionCannotOverwriteTheLatestStopFeedback() = fixture { f ->
        val start = CommandCompletion<CollectionSnapshot>(); val stop = CommandCompletion<CollectionSnapshot>()
        main {
            f.collector.next = { start.ticket }; f.model.start(user)
            f.collector.next = { stop.ticket }; f.model.stop(user)
        }
        f.finish(stop, CommandResult.Applied(f.collector.state.value))
        val latest = f.model.action.value
        f.finish(start, CommandResult.Applied(f.collector.state.value.copy(effectiveDesired = true)))
        assertEquals(latest, f.model.action.value)
        assertEquals(user, latest.setupCompletedFor)
    }
}
