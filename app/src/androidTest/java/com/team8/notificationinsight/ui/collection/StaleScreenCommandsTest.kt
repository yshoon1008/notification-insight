package com.team8.notificationinsight.ui.collection

import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.team8.notificationinsight.core.contract.*
import com.team8.notificationinsight.core.model.*
import com.team8.notificationinsight.core.time.CalendarRefreshSource
import com.team8.notificationinsight.ui.auth.AuthMode
import com.team8.notificationinsight.ui.auth.AuthViewModel
import kotlinx.coroutines.flow.*
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** No SDK authentication, notification posting, UI interaction or database writes. */
@RunWith(AndroidJUnit4::class)
class StaleScreenCommandsTest {
    @Test fun oldScreenCallbacksCannotControlOrSignOutTheReplacementAccount() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val store = ViewModelStore()
        try { instrumentation.runOnMainSync {
            val old = UserContext("synthetic-a", "context-a")
            val current = UserContext("synthetic-b", "context-b")
            var commands = 0
            var signOuts = 0
            var settingsOpened = 0
            val sessions = object : SessionController {
                override val state = MutableStateFlow<SessionState>(SessionState.Active(current, SessionEntryReason.ACCOUNT_SWITCH))
                override fun signIn(input: EmailPasswordInput): CommandTicket<UserContext> = error("No authentication")
                override fun signUp(input: SignUpInput): CommandTicket<UserContext> = error("No authentication")
                override fun retrySessionCheck() = completedTicket(CommandResult.Applied(Unit))
                override fun signOut(context: UserContext): CommandTicket<SignOutReceipt> { signOuts++; return completedTicket(CommandResult.Superseded) }
            }
            val collection = object : CollectionController {
                override val state = MutableStateFlow(CollectionSnapshot(context = current))
                private fun touched(): CommandTicket<CollectionSnapshot> { commands++; return completedTicket(CommandResult.Applied(state.value)) }
                override fun requestStart(context: UserContext) = touched()
                override fun requestStop(context: UserContext) = touched()
                override fun retryInitialization(context: UserContext) = touched()
                override fun retryStorage(context: UserContext, blockId: String) = touched()
                override fun retryStopPersistence(context: UserContext, failedRequestId: String) = touched()
                override fun refreshEnvironment(context: UserContext) = touched()
                override fun setSelectedApps(context: UserContext, packages: Set<String>) = touched()
            }
            val reads = object : NotificationRepository {
                override fun observeRecords(context: UserContext, query: RecordQuery): Flow<LoadState<RecordListSnapshot>> = emptyFlow()
                override fun observeRecord(context: UserContext, recordId: String): Flow<LoadState<NotificationRecord?>> = emptyFlow()
                override fun setUserImportance(context: UserContext, recordId: String, importance: UserImportance?): CommandTicket<Unit> { commands++; return completedTicket(CommandResult.Superseded) }
                override fun deleteRecord(context: UserContext, recordId: String): CommandTicket<DeleteReceipt> { commands++; return completedTicket(CommandResult.Superseded) }
                override fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt> { commands++; return completedTicket(CommandResult.Superseded) }
                override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> { commands++; return completedTicket(CommandResult.Superseded) }
            }
            val access = object : NotificationAccessPort {
                override fun readAccessState(): AccessSnapshot = error("No platform calls")
                override fun openAccessSettings(): CommandResult<Unit> { settingsOpened++; return CommandResult.Applied(Unit) }
            }
            val catalog = object : AppCatalogPort {
                override suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>> = error("No package queries")
            }
            val calendar = object : CalendarRefreshSource {
                override fun observe() = flowOf(CalendarContext("2026-11-21", "UTC", 1))
                override fun refreshNow() = Unit
            }
            val analysis = object : AnalysisController {
                override val failure = MutableStateFlow<AnalysisIssue?>(null)
                override fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef> { commands++; return completedTicket(CommandResult.Superseded) }
            }
            val records = CollectionRecordsViewModel(sessions, collection, reads, catalog, access, calendar, analysis)
            val auth = AuthViewModel(sessions, AuthMode.SIGN_IN)
            store.put("records", records); store.put("auth", auth)
            records.start(old); records.stop(old); records.saveApps(old, setOf("synthetic.app"))
            records.retryInitialization(old); records.openSettings(old); auth.signOut(old)
            records.deleteAll(old)
            assertEquals(0, commands)
            assertEquals(0, signOuts)
            assertEquals(0, settingsOpened)
        } } finally { instrumentation.runOnMainSync { store.clear() } }
    }
}
