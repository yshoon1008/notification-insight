package com.team8.notificationinsight.core.contract

import com.team8.notificationinsight.core.model.*
import kotlinx.coroutines.flow.StateFlow

interface SessionController {
    val state: StateFlow<SessionState>
    fun signIn(input: EmailPasswordInput): CommandTicket<UserContext>
    fun signUp(input: SignUpInput): CommandTicket<UserContext>
    fun retrySessionCheck(): CommandTicket<Unit>
    fun signOut(context: UserContext): CommandTicket<SignOutReceipt>
}

interface CollectionController {
    val state: StateFlow<CollectionSnapshot>
    fun requestStart(context: UserContext): CommandTicket<CollectionSnapshot>
    /** Valid context: close admission synchronously, even if persistence cannot be queued. */
    fun requestStop(context: UserContext): CommandTicket<CollectionSnapshot>
    fun retryInitialization(context: UserContext): CommandTicket<CollectionSnapshot>
    fun retryStorage(context: UserContext, blockId: String): CommandTicket<CollectionSnapshot>
    fun retryStopPersistence(context: UserContext, failedRequestId: String): CommandTicket<CollectionSnapshot>
    fun refreshEnvironment(context: UserContext): CommandTicket<CollectionSnapshot>
    fun setSelectedApps(context: UserContext, packages: Set<String>): CommandTicket<CollectionSnapshot>
}

interface AnalysisController {
    val failure: StateFlow<AnalysisIssue?>
    fun retryAnalysis(context: UserContext, recordId: String): CommandTicket<AnalysisAttemptRef>
}
